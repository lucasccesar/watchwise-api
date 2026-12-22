package com.watchwise.watchwise_api.platformimport.service.impl;

import com.watchwise.watchwise_api.platformimport.entity.ImportItem;
import com.watchwise.watchwise_api.platformimport.entity.ImportJob;
import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.exception.ConflictException;
import com.watchwise.watchwise_api.platformimport.model.ImportDecision;
import com.watchwise.watchwise_api.platformimport.model.ImportJobState;
import com.watchwise.watchwise_api.platformimport.model.ImportSourceKey;
import com.watchwise.watchwise_api.platformimport.model.ImportTarget;
import com.watchwise.watchwise_api.platformimport.model.ImportInventory;
import com.watchwise.watchwise_api.platformimport.model.NormalizedImportRecord;
import com.watchwise.watchwise_api.platformimport.model.ImportRecordKind;
import com.watchwise.watchwise_api.platformimport.model.ResolutionProgressPhase;
import com.watchwise.watchwise_api.platformimport.model.SourceApplicationDecision;
import com.watchwise.watchwise_api.platformimport.repository.ImportContentRuntimeRepository;
import com.watchwise.watchwise_api.platformimport.repository.ImportItemRepository;
import com.watchwise.watchwise_api.platformimport.repository.ImportJobRepository;
import com.watchwise.watchwise_api.platformimport.service.ImportExecutionContext;
import com.watchwise.watchwise_api.platformimport.service.ImportApplyProgress;
import com.watchwise.watchwise_api.platformimport.service.ImportLedger;
import com.watchwise.watchwise_api.platformimport.service.ImportUnitApplier;
import com.watchwise.watchwise_api.platformimport.service.ImportUnitTerminalListener;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class ImportUnitTransaction {
    private static final Duration LEASE_DURATION = Duration.ofMinutes(2);
    private static final int CANCELLATION_CHECK_INTERVAL = 20;
    private static final int NORMALIZE_BATCH_SIZE = 200;
    private static final int COMPACTION_BATCH_SIZE = 200;

    private final ImportJobRepository jobRepository;
    private final ImportItemRepository itemRepository;
    private final UserRepository userRepository;
    private final ImportLedger ledger;
    private final ImportEventDeduplicator eventDeduplicator;
    private final List<ImportUnitApplier> appliers;
    private final List<ImportUnitTerminalListener> terminalListeners;
    private final DeferredOpinionReplayStager deferredOpinionReplayStager;
    private final WatchedSummaryImportApplier watchedSummaryImportApplier;
    private final ImportReviewQueue reviewQueue;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ImportPublicationControl publicationControl;
    private final EntityManager entityManager;
    private final ImportContentRuntimeRepository contentRuntimes;

    public ImportUnitTransaction(ImportJobRepository jobRepository, ImportItemRepository itemRepository,
                                 UserRepository userRepository, ImportLedger ledger,
                                 ImportEventDeduplicator eventDeduplicator,
                                 List<ImportUnitApplier> appliers,
                                 List<ImportUnitTerminalListener> terminalListeners,
                                 DeferredOpinionReplayStager deferredOpinionReplayStager,
                                 WatchedSummaryImportApplier watchedSummaryImportApplier,
                                 ImportReviewQueue reviewQueue, ObjectMapper objectMapper, Clock clock,
                                 ImportPublicationControl publicationControl, EntityManager entityManager,
                                 ImportContentRuntimeRepository contentRuntimes) {
        this.jobRepository = jobRepository;
        this.itemRepository = itemRepository;
        this.userRepository = userRepository;
        this.ledger = ledger;
        this.eventDeduplicator = eventDeduplicator;
        this.appliers = List.copyOf(appliers);
        this.terminalListeners = List.copyOf(terminalListeners);
        this.deferredOpinionReplayStager = deferredOpinionReplayStager;
        this.watchedSummaryImportApplier = watchedSummaryImportApplier;
        this.reviewQueue = reviewQueue;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.publicationControl = publicationControl;
        this.entityManager = entityManager;
        this.contentRuntimes = contentRuntimes;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean initializeApplyProgress(ImportExecutionContext context) {
        ImportJob job = lockRunnableJob(context, ImportJobState.IMPORTING);
        if (job == null || !"APPLY".equals(job.getWorkPhase())) return false;
        if (initializeApplyProgressIfMissing(job, context)) renew(job);
        return true;
    }

    private boolean initializeApplyProgressIfMissing(ImportJob job, ImportExecutionContext context) {
        if (job.getProgressTotalItems() != null) return false;
        ImportItemRepository.ApplyProgressCounts counts = itemRepository.countApplyProgress(
                context.jobId(), context.planGeneration());
        job.replaceApplyProgress(counts.getTotalItems(), counts.getAppliedItems(), counts.getSkippedItems());
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean initializeResolutionProgress(ImportExecutionContext context) {
        ImportJob job = lockRunnableJob(context, ImportJobState.RESOLVING);
        if (job == null || !"RESOLVE".equals(job.getWorkPhase())) return false;
        if (job.isResolutionProgressLegacy()) return true;
        if (java.util.Objects.equals(job.getResolutionProgressGeneration(), context.planGeneration())
                && job.getResolutionProgressTotal() != null) return true;

        ImportItemRepository.ResolutionProgressCounts counts = itemRepository.countResolutionProgress(
                context.jobId(), context.planGeneration());
        job.initializeResolutionProgress(context.planGeneration(), counts.getLastOrdinal(),
                counts.getTotalItems(), counts.getExaminedItems());
        renew(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean setResolutionProgressPhase(ImportExecutionContext context, ResolutionProgressPhase phase) {
        ImportJob job = lockRunnableJob(context, ImportJobState.RESOLVING);
        if (job == null || !"RESOLVE".equals(job.getWorkPhase())) return false;
        if (job.isResolutionProgressLegacy() && job.getResolutionProgressGeneration() == null) return true;
        job.setResolutionProgressPhase(phase);
        renew(job);
        return true;
    }

    @Transactional(readOnly = true)
    public Optional<Boolean> reviewQueueHasPendingItems(ImportExecutionContext context) {
        ImportJob job = jobRepository.findById(context.jobId()).orElse(null);
        if (job == null || !job.getUserId().equals(context.ownerId())
                || readPlanGeneration(job.getSelectionJson()) != context.planGeneration()) {
            return Optional.of(true);
        }
        if (job.isResolutionProgressLegacy()) return Optional.empty();
        return Optional.of(job.getReviewRequiredCount() > 0);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean apply(ImportExecutionContext context, UUID unitId) {
        ImportJob job = lockRunnableJob(context, ImportJobState.IMPORTING);
        if (job == null) return false;
        initializeApplyProgressIfMissing(job, context);
        ImportItem item = itemRepository.findById(unitId).orElse(null);
        if (item == null || !item.getJobId().equals(context.jobId())
                || item.getPlanGeneration() != context.planGeneration()) return false;
        ImportApplyProgress progress = new ImportApplyProgress();
        boolean checkpoint = applyUnit(job, context.withApplyProgress(progress), item);
        progress.applyTo(job);
        if (checkpoint) checkpointAfterUnit(job, item);
        return true;
    }

    private boolean applyUnit(ImportJob job, ImportExecutionContext applying, ImportItem item) {
        if ("APPLIED".equals(item.getOutcome()) || "SKIPPED".equals(item.getOutcome())) return false;

        ImportUnitApplier applier = applierFor(item);
        ImportSourceKey sourceKey = applier.sourceKey(applying, item);
        SourceApplicationDecision sourceDecision = eventDeduplicator.decide(applying.ownerId(), applying.jobId(),
                sourceKey, applier.payloadHash(applying, item));
        if (sourceDecision == SourceApplicationDecision.SKIP_CONSUMED) {
            applying.transitionOutcome(item, "SKIPPED");
            item.setIssue("SOURCE_ALREADY_CONSUMED");
            itemRepository.save(item);
            notifyTerminal(applying, item);
            return true;
        }
        if (sourceDecision == SourceApplicationDecision.WAIT_OTHER_JOB) throw new WaitForOtherJobException();
        if (sourceDecision == SourceApplicationDecision.MATCH_REQUIRED) {
            throw new IllegalStateException("Source deduplication cannot decide a content pass match");
        }

        if (item.getDecision() == ImportDecision.CONFIRM_WATCH_SCOPE
                && (item.getNormalizedKind() == ImportRecordKind.WATCHED_SUMMARY
                || item.getNormalizedKind() == ImportRecordKind.WATCHED_MARKER
                || "deferred_opinion_replay".equals(item.getObjectKind()))) {
            try {
                watchedSummaryImportApplier.applyConfirmedScope(applying, item.getId());
            } catch (WatchedSummaryImportApplier.WatchScopeConfirmationException exception) {
                pauseForNormalizationIssue(job, item, exception.getMessage());
                return false;
            }
        }

        boolean deferredOpinionSkip = item.getDecision() == ImportDecision.SKIP_ITEM
                && "deferred_opinion_replay".equals(item.getObjectKind());
        if (item.getDecision() == ImportDecision.SKIP_ITEM && !deferredOpinionSkip) {
            ledger.markSkipped(applying.ownerId(), sourceKey, null, null, "USER_SKIPPED");
            applying.transitionOutcome(item, "SKIPPED");
            item.setIssue(null);
        } else {
            try {
                applier.apply(applying, item.getId());
            } catch (WatchEventImportApplier.PassAssignmentRequiredException exception) {
                pauseForPassAssignment(job, item, exception.getMessage(), exception.decision());
                return false;
            } catch (LetterboxdSeriesExpansionPlanner.SeriesExpansionIssueException exception) {
                pauseForExpansionIssue(job, item, exception.getMessage());
                return false;
            } catch (ListItemCountMismatchException exception) {
                pauseForListIssue(job, item, exception.getMessage());
                return false;
            } catch (WatchedSummaryImportApplier.WatchScopeConfirmationException exception) {
                pauseForNormalizationIssue(job, item, exception.getMessage());
                return false;
            } catch (OpinionImportApplier.DeferredOpinionPendingException exception) {
                pauseForNormalizationIssue(job, item, exception.getMessage());
                return false;
            }
            if (deferredOpinionSkip) {
                applying.transitionOutcome(item, "SKIPPED");
                item.setIssue(null);
            }
            if (!applier.isComplete(applying, item.getId())) {
                if (!"EXPANDING".equals(item.getOutcome())) applying.transitionOutcome(item, "MATCHED");
                itemRepository.save(item);
                return true;
            }
            if (!ledger.isConsumed(applying.ownerId(), sourceKey)) {
                throw new IllegalStateException("Import unit did not commit its source ledger transition");
            }
            if (!"SKIPPED".equals(item.getOutcome())) {
                applying.transitionOutcome(item, "APPLIED");
                item.setIssue(null);
            }
        }

        itemRepository.save(item);
        notifyTerminal(applying, item);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean refreshPublicationLease(ImportExecutionContext context) {
        ImportJob job = lockRunnableJob(context, ImportJobState.IMPORTING, true);
        if (job == null || !"APPLY".equals(job.getWorkPhase())) return false;
        renew(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void publish(ImportExecutionContext context) {
        ImportJob job = lockRunnableJob(context, ImportJobState.IMPORTING);
        if (job == null || !"APPLY".equals(job.getWorkPhase())) return;
        initializeApplyProgressIfMissing(job, context);
        UUID jobId = context.jobId();
        publicationControl.beginPublication(jobId, context.ownerId());
        try {
            job = publishUnits(job, context);
            checkPublicationCancellation(jobId, true);
            while (itemRepository.compactAppliedPayloads(jobId, context.planGeneration(), COMPACTION_BATCH_SIZE) > 0) {
                checkPublicationCancellation(jobId, true);
            }
            completeApply(job, context);
            entityManager.flush();
            if (!publicationControl.fencePublication(jobId)) throw new PublicationCancelled();
        } finally {
            publicationControl.endPublication(jobId, context.ownerId());
        }
    }

    private ImportJob publishUnits(ImportJob job, ImportExecutionContext context) {
        UUID jobId = context.jobId();
        while (true) {
            checkPublicationCancellation(jobId, true);
            var pending = itemRepository.findApplyPending(
                    jobId, context.planGeneration(), PageRequest.of(0, NORMALIZE_BATCH_SIZE));
            if (pending.isEmpty()) return job;

            ImportApplyProgress progress = new ImportApplyProgress();
            ImportExecutionContext applying = context.withApplyProgress(progress);
            int processed = 0;
            ImportItem checkpoint = null;
            for (ImportItem item : pending) {
                checkPublicationCancellation(jobId, (processed + 1) % CANCELLATION_CHECK_INTERVAL == 0);
                if (applyUnit(job, applying, item)) checkpoint = item;
                if (job.getState() == ImportJobState.READY) throw publicationPause(context);
                if (++processed % CANCELLATION_CHECK_INTERVAL == 0) {
                    publicationControl.reportStagedItems(jobId, stagedItems(job, progress));
                }
            }
            progress.applyTo(job);
            if (checkpoint != null) job.setCheckpoint(Long.toString(checkpoint.getOrdinal()));
            renew(job);
            publicationControl.reportStagedItems(jobId, job.getProgressAppliedItems() + job.getProgressSkippedItems());
            entityManager.flush();
            entityManager.clear();
            job = jobRepository.findById(jobId).orElseThrow(() -> new ConflictException("Import job disappeared during publication"));
        }
    }

    private long stagedItems(ImportJob job, ImportApplyProgress progress) {
        return job.getProgressAppliedItems() + job.getProgressSkippedItems()
                + progress.appliedDelta() + progress.skippedDelta();
    }

    private void checkPublicationCancellation(UUID jobId, boolean readDurableSignal) {
        if (publicationControl.isCancellationRequestedFast(jobId)
                || (readDurableSignal && publicationControl.isCancellationRequested(jobId))) {
            throw new PublicationCancelled();
        }
    }

    private PublicationPaused publicationPause(ImportExecutionContext context) {
        itemRepository.flush();
        var issues = itemRepository.findByJobIdAndPlanGenerationAndReviewPendingTrueOrderByOrdinalAscIdAsc(
                        context.jobId(), context.planGeneration()).stream()
                .map(item -> new PublicationIssue(item.getId(), item.getOutcome(), item.getIssue(), item.getDecision()))
                .toList();
        if (issues.isEmpty()) throw new ConflictException("Import publication paused without a review item");
        return new PublicationPaused(issues);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void settlePublicationPause(ImportExecutionContext context, PublicationPaused pause) {
        settlePublicationPause(context, pause.issues());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void settlePublicationPause(ImportExecutionContext context, List<PublicationIssue> issues) {
        ImportJob job = lockPublicationOutcome(context);
        if (job == null) return;
        if (publicationControl.lockCancellationRequested(job.getId())) {
            cancelPublication(job);
            return;
        }
        publicationControl.clearCancellation(job.getId());
        ensureLateReviewProgress(job, context.planGeneration());
        for (int start = 0; start < issues.size(); start += NORMALIZE_BATCH_SIZE) {
            int end = Math.min(start + NORMALIZE_BATCH_SIZE, issues.size());
            applyPublicationIssues(job, context, issues.subList(start, end));
        }
        job.setState(ImportJobState.READY);
        job.setWorkPending(false);
        job.setNextRunAt(null);
        releaseLease(job);
    }

    private void applyPublicationIssues(ImportJob job, ImportExecutionContext context, List<PublicationIssue> issues) {
        List<UUID> ids = issues.stream().map(PublicationIssue::itemId).toList();
        var items = itemRepository.findAllByJobIdAndPlanGenerationAndIdIn(
                context.jobId(), context.planGeneration(), ids);
        if (items.size() != ids.size()) throw new IllegalStateException("Import review items changed before the pause was settled");
        var issuesById = issues.stream().collect(java.util.stream.Collectors.toMap(
                PublicationIssue::itemId, issue -> issue));
        for (ImportItem item : items) {
            var issue = issuesById.get(item.getId());
            item.setOutcome(issue.outcome());
            item.setIssue(issue.issue());
            item.setDecision(issue.decision());
        }
        reviewQueue.synchronize(job, items, true);
        itemRepository.saveAll(items);
        itemRepository.flush();
        items.forEach(entityManager::detach);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void settlePublicationCancellation(ImportExecutionContext context) {
        ImportJob job = lockPublicationOutcome(context);
        if (job != null) cancelPublication(job);
    }

    private void cancelPublication(ImportJob job) {
        publicationControl.clearCancellation(job.getId());
        job.setState(ImportJobState.CANCELLED);
        job.setWorkPhase(null);
        job.setWorkPending(false);
        job.setNextRunAt(null);
        releaseLease(job);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void settlePublicationFailure(ImportExecutionContext context, Duration retryDelay) {
        ImportJob job = lockPublicationOutcome(context);
        if (job == null) return;
        if (publicationControl.lockCancellationRequested(job.getId())) {
            cancelPublication(job);
            return;
        }
        if (retryDelay == null) publicationControl.clearCancellation(job.getId());
        job.setState(retryDelay == null ? ImportJobState.FAILED : ImportJobState.IMPORTING);
        job.setWorkPending(retryDelay != null);
        job.setNextRunAt(retryDelay == null ? null : now().plus(retryDelay));
        releaseLease(job);
    }

    private ImportJob lockPublicationOutcome(ImportExecutionContext context) {
        ImportJob job = jobRepository.findByIdForUpdate(context.jobId()).orElse(null);
        if (job == null || job.getState() != ImportJobState.IMPORTING
                || !job.getUserId().equals(context.ownerId()) || !context.leaseToken().equals(job.getLeaseToken())
                || job.getPreviewVersion() != context.previewVersion()
                || readPlanGeneration(job.getSelectionJson()) != context.planGeneration()) return null;
        return job;
    }

    public static final class PublicationCancelled extends RuntimeException { }

    public static final class PublicationPaused extends RuntimeException {
        private final List<PublicationIssue> issues;

        private PublicationPaused(List<PublicationIssue> issues) {
            this.issues = List.copyOf(issues);
        }

        private List<PublicationIssue> issues() {
            return issues;
        }
    }

    public record PublicationIssue(UUID itemId, String outcome, String issue, ImportDecision decision) { }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean saveNormalized(ImportExecutionContext context, List<NormalizedImportRecord> records,
                                  String parserVersion) {
        if (records == null || records.isEmpty()) return true;
        if (records.size() > 200) {
            throw new IllegalArgumentException("Normalized import batches are limited to 200 records");
        }
        if (parserVersion == null || parserVersion.isBlank()) {
            throw new IllegalArgumentException("Import parser version is required");
        }
        ImportJob job = lockRunnableJob(context, ImportJobState.ANALYZING);
        if (job == null || !"NORMALIZE".equals(job.getWorkPhase())) return false;
        List<ImportItem> items = records.stream().map(record -> normalizedItem(context, record, parserVersion)).toList();
        reviewQueue.synchronize(job, items, true);
        itemRepository.saveAll(items);
        job.setCheckpoint("NORMALIZE:" + records.getLast().ordinal());
        renew(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int stageDeferredOpinionReplays(ImportExecutionContext context,
                                           List<NormalizedImportRecord> records) {
        if (records == null || records.isEmpty()) return 0;
        if (records.size() > NORMALIZE_BATCH_SIZE) {
            throw new IllegalArgumentException("Deferred replay batches are limited to 200 records");
        }
        ImportJob job = lockRunnableJob(context, ImportJobState.RESOLVING);
        if (job == null || !"RESOLVE".equals(job.getWorkPhase())) return -1;
        List<UUID> ids = records.stream().map(record -> DeferredOpinionReplayStager.stableItemId(
                context.jobId(), context.planGeneration(), record.itemId())).toList();
        java.util.Set<UUID> existingIds = itemRepository.findAllByJobIdAndPlanGenerationAndIdIn(
                        context.jobId(), context.planGeneration(), ids).stream()
                .map(ImportItem::getId).collect(java.util.stream.Collectors.toSet());
        long ordinal = itemRepository.findMaxOrdinal(context.jobId(), context.planGeneration()) + 1;
        List<ImportItem> additions = new java.util.ArrayList<>();
        for (NormalizedImportRecord record : records) {
            UUID id = DeferredOpinionReplayStager.stableItemId(
                    context.jobId(), context.planGeneration(), record.itemId());
            if (existingIds.contains(id)) continue;
            additions.add(deferredOpinionReplayStager.toImportItem(
                    context.jobId(), context.planGeneration(), record, ordinal++));
        }
        if (!additions.isEmpty()) {
            reviewQueue.synchronize(job, additions, true);
            itemRepository.saveAll(additions);
        }
        renew(job);
        return additions.size();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean finishInspection(ImportExecutionContext context, ImportInventory inventory) {
        ImportJob job = lockRunnableJob(context, ImportJobState.ANALYZING);
        if (job == null || !"INSPECT".equals(job.getWorkPhase())) return false;
        job.setCheckpoint(writeJson(inventory));
        job.setState(ImportJobState.AWAITING_SELECTION);
        job.setWorkPhase(null);
        job.setWorkPending(false);
        job.setNextRunAt(null);
        releaseLease(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean finishNormalization(ImportExecutionContext context) {
        ImportJob job = lockRunnableJob(context, ImportJobState.ANALYZING);
        if (job == null || !"NORMALIZE".equals(job.getWorkPhase())) return false;
        job.setState(ImportJobState.RESOLVING);
        job.setWorkPhase("RESOLVE");
        job.setWorkPending(true);
        job.setNextRunAt(now().plusSeconds(1));
        releaseLease(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean saveResolution(ImportExecutionContext context, List<ResolutionUpdate> updates) {
        if (updates == null || updates.isEmpty()) return true;
        if (updates.size() > 200 || updates.stream().map(ResolutionUpdate::itemId).distinct().count() != updates.size()) {
            throw new IllegalArgumentException("Resolution updates must contain at most 200 unique items");
        }
        ImportJob job = lockRunnableJob(context, ImportJobState.RESOLVING);
        if (job == null || !"RESOLVE".equals(job.getWorkPhase())) return false;
        java.util.Map<UUID, ResolutionUpdate> updatesById = new java.util.LinkedHashMap<>();
        for (ResolutionUpdate update : updates) {
            updatesById.put(update.itemId(), update);
        }
        List<ImportItem> changedItems = itemRepository.findAllByJobIdAndPlanGenerationAndIdIn(
                context.jobId(), context.planGeneration(), updatesById.keySet());
        if (changedItems.size() != updates.size()) {
            throw new IllegalArgumentException("Resolution update item is outside its job generation");
        }
        long examinedDelta = 0;
        for (ImportItem item : changedItems) {
            ResolutionUpdate update = updatesById.get(item.getId());
            if (job.getResolutionProgressGeneration() != null
                    && item.getOrdinal() <= job.getResolutionProgressLastOrdinal()) {
                examinedDelta += resolutionExamined(update.outcome()) - resolutionExamined(item.getOutcome());
            }
            item.setOutcome(update.outcome());
            item.setResolvedTargetJson(update.resolvedTargetJson());
            item.setNormalizedContentKey(update.normalizedContentKey());
            item.setResolvedContentKey(update.resolvedContentKey());
            item.setIssue(update.issue());
        }
        if (examinedDelta != 0) job.adjustResolutionExamined(examinedDelta);
        reviewQueue.synchronize(job, changedItems, true);
        itemRepository.saveAll(changedItems);
        renew(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean saveWatchScopePreparations(ImportExecutionContext context,
                                              List<WatchScopePreparation> preparations) {
        if (preparations == null || preparations.isEmpty()) return true;
        if (preparations.size() > NORMALIZE_BATCH_SIZE
                || preparations.stream().map(WatchScopePreparation::itemId).distinct().count()
                != preparations.size()) {
            throw new IllegalArgumentException("Watch scope preparation batches require at most 200 unique items");
        }
        ImportJob job = lockRunnableJob(context, ImportJobState.RESOLVING);
        if (job == null || !"RESOLVE".equals(job.getWorkPhase())) return false;
        java.util.Map<UUID, WatchScopePreparation> byId = preparations.stream()
                .collect(java.util.stream.Collectors.toMap(WatchScopePreparation::itemId,
                        preparation -> preparation));
        List<ImportItem> items = itemRepository.findAllByJobIdAndPlanGenerationAndIdIn(
                context.jobId(), context.planGeneration(), byId.keySet());
        if (items.size() != preparations.size()) {
            throw new IllegalArgumentException("Watch scope preparation item is outside this import plan");
        }
        for (ImportItem item : items) {
            WatchScopePreparation preparation = byId.get(item.getId());
            item.setPayloadJson(preparation.payloadJson());
            item.setOutcome(preparation.outcome());
            item.setIssue(preparation.issue());
        }
        reviewQueue.synchronize(job, items, true);
        itemRepository.saveAll(items);
        renew(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean renewHistoryNormalizationLease(ImportExecutionContext context) {
        ImportJob job = lockRunnableJob(context, ImportJobState.RESOLVING);
        if (job == null || !"RESOLVE".equals(job.getWorkPhase())) return false;
        renew(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean saveHistoryNormalization(ImportExecutionContext context,
                                            List<HistoryNormalizationUpdate> updates) {
        if (updates == null || updates.isEmpty()) return true;
        if (updates.size() > 200 || updates.stream().map(HistoryNormalizationUpdate::itemId).distinct().count()
                != updates.size()) {
            throw new IllegalArgumentException("History normalization updates must contain at most 200 unique items");
        }
        ImportJob job = lockRunnableJob(context, ImportJobState.RESOLVING);
        if (job == null || !"RESOLVE".equals(job.getWorkPhase())) return false;

        java.util.Map<UUID, HistoryNormalizationUpdate> updatesById = new java.util.LinkedHashMap<>();
        for (HistoryNormalizationUpdate update : updates) updatesById.put(update.itemId(), update);
        List<ImportItem> changedItems = itemRepository.findAllByJobIdAndPlanGenerationAndIdIn(
                context.jobId(), context.planGeneration(), updatesById.keySet());
        if (changedItems.size() != updates.size()) {
            throw new IllegalArgumentException("History normalization item is outside its job generation");
        }
        for (ImportItem item : changedItems) {
            HistoryNormalizationUpdate update = updatesById.get(item.getId());
            item.setNormalizedKind(update.normalizedKind());
            item.setPayloadJson(update.payloadJson());
            item.setResolvedTargetJson(update.resolvedTargetJson());
            item.setResolvedContentKey(update.resolvedContentKey());
            item.setOutcome(update.outcome());
            item.setIssue(update.issue());
        }
        reviewQueue.synchronize(job, changedItems, true);
        itemRepository.saveAll(changedItems);
        renew(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean settleResolution(ImportExecutionContext context, ResolutionState state) {
        ImportJob job = lockRunnableJob(context, ImportJobState.RESOLVING);
        if (job == null || !"RESOLVE".equals(job.getWorkPhase())) return false;
        if (state == ResolutionState.RETRY) {
            if (job.getResolutionProgressPhase() != null) {
                job.setResolutionProgressPhase(ResolutionProgressPhase.RETRYING);
            }
            job.setWorkPending(true);
            job.setNextRunAt(now().plus(state.backoff()));
        } else if (state == ResolutionState.CONTINUE) {
            job.setWorkPending(true);
            job.setNextRunAt(now());
        } else if (state == ResolutionState.WAITING_FOR_USER) {
            if (job.getResolutionProgressPhase() != null) {
                job.setResolutionProgressPhase(ResolutionProgressPhase.WAITING_FOR_REVIEW);
            }
            job.setWorkPending(false);
            job.setNextRunAt(null);
        } else {
            if (job.getResolutionProgressPhase() != null) {
                job.setResolutionProgressPhase(ResolutionProgressPhase.DONE);
            }
            job.setState(ImportJobState.READY);
            job.setWorkPhase("APPLY");
            job.setWorkPending(false);
            job.setNextRunAt(null);
        }
        releaseLease(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean updateTemplateResolutionIssues(ImportExecutionContext context,
                                                  List<TemplateResolutionIssueUpdate> updates) {
        if (updates == null || updates.isEmpty()) return true;
        ImportJob job = lockRunnableJob(context, ImportJobState.RESOLVING);
        if (job == null || !"RESOLVE".equals(job.getWorkPhase())) return false;
        List<UUID> ids = updates.stream().map(TemplateResolutionIssueUpdate::itemId).distinct().toList();
        if (ids.size() != updates.size()) throw new IllegalArgumentException("Template issue updates repeat an item");
        List<ImportItem> changed = itemRepository.findAllByJobIdAndPlanGenerationAndIdIn(
                context.jobId(), context.planGeneration(), ids);
        if (changed.size() != updates.size()
                || changed.stream().anyMatch(item -> item.getNormalizedKind() != ImportRecordKind.TEMPLATE_OPTION)) {
            throw new IllegalArgumentException("Template issue updates contain an invalid item");
        }
        java.util.Map<UUID, TemplateResolutionIssueUpdate> byId = updates.stream()
                .collect(java.util.stream.Collectors.toMap(TemplateResolutionIssueUpdate::itemId, update -> update));
        for (ImportItem item : changed) {
            TemplateResolutionIssueUpdate update = byId.get(item.getId());
            item.setOutcome(update.outcome());
            item.setIssue(update.issue());
        }
        reviewQueue.synchronize(job, changed, true);
        itemRepository.saveAll(changed);
        renew(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean saveCollectionValidationUpdates(ImportExecutionContext context,
                                                   List<CollectionValidationIssueUpdate> updates) {
        if (updates == null || updates.isEmpty()) return true;
        if (updates.size() > NORMALIZE_BATCH_SIZE
                || updates.stream().map(CollectionValidationIssueUpdate::itemId).distinct().count() != updates.size()) {
            throw new IllegalArgumentException("Collection validation updates require at most 200 unique items");
        }
        ImportJob job = lockRunnableJob(context, ImportJobState.RESOLVING);
        if (job == null || !"RESOLVE".equals(job.getWorkPhase())) return false;
        java.util.Map<UUID, CollectionValidationIssueUpdate> byId = updates.stream()
                .collect(java.util.stream.Collectors.toMap(CollectionValidationIssueUpdate::itemId, update -> update));
        List<ImportItem> items = itemRepository.findAllByJobIdAndPlanGenerationAndIdIn(
                context.jobId(), context.planGeneration(), byId.keySet());
        if (items.size() != updates.size()) {
            throw new IllegalArgumentException("Collection validation item is outside the active plan");
        }
        for (ImportItem item : items) {
            CollectionValidationIssueUpdate update = byId.get(item.getId());
            if (update.payloadJson() != null) item.setPayloadJson(update.payloadJson());
            if (update.updateStatus()) {
                item.setOutcome(update.outcome());
                item.setIssue(update.issue());
            }
        }
        reviewQueue.synchronize(job, items, true);
        itemRepository.saveAll(items);
        renew(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean saveStandaloneListIdentityResolutions(ImportExecutionContext context,
                                                         List<StandaloneListIdentityUpdate> updates) {
        if (updates == null || updates.isEmpty()) return true;
        if (updates.size() > NORMALIZE_BATCH_SIZE
                || updates.stream().map(StandaloneListIdentityUpdate::itemId).distinct().count() != updates.size()) {
            throw new IllegalArgumentException("List identity updates require at most 200 unique items");
        }
        ImportJob job = lockRunnableJob(context, ImportJobState.RESOLVING);
        if (job == null || !"RESOLVE".equals(job.getWorkPhase())) return false;
        java.util.Map<UUID, StandaloneListIdentityUpdate> byId = updates.stream()
                .collect(java.util.stream.Collectors.toMap(StandaloneListIdentityUpdate::itemId, update -> update));
        List<ImportItem> items = itemRepository.findAllByJobIdAndPlanGenerationAndIdIn(
                context.jobId(), context.planGeneration(), byId.keySet());
        if (items.size() != updates.size()) {
            throw new IllegalArgumentException("List identity update is outside the active plan");
        }
        for (ImportItem item : items) {
            StandaloneListIdentityUpdate update = byId.get(item.getId());
            item.setPayloadJson(update.payloadJson());
            item.setOutcome(update.outcome());
            item.setIssue(update.issue());
        }
        reviewQueue.synchronize(job, items, true);
        itemRepository.saveAll(items);
        renew(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean savePreparedTemplatePlan(ImportExecutionContext context, UUID templateItemId,
                                            String payloadJson) {
        ImportJob job = lockRunnableJob(context, null);
        if (job == null || !(job.getState() == ImportJobState.RESOLVING && "RESOLVE".equals(job.getWorkPhase())
                || job.getState() == ImportJobState.IMPORTING && "APPLY".equals(job.getWorkPhase()))) return false;
        ImportItem item = itemRepository.findById(templateItemId).orElse(null);
        if (item == null || !context.jobId().equals(item.getJobId())
                || context.planGeneration() != item.getPlanGeneration()
                || item.getNormalizedKind() != ImportRecordKind.TEMPLATE) {
            return false;
        }
        item.setPayloadJson(payloadJson);
        itemRepository.save(item);
        renew(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean returnTemplateToResolution(ImportExecutionContext context, UUID templateItemId,
                                              UUID nomineeItemId, String issue) {
        if (issue == null || issue.isBlank()) throw new IllegalArgumentException("Template issue is required");
        ImportJob job = lockRunnableJob(context, ImportJobState.IMPORTING);
        if (job == null || !"APPLY".equals(job.getWorkPhase())) return false;
        ImportItem template = itemRepository.findById(templateItemId).orElse(null);
        ImportItem nominee = itemRepository.findById(nomineeItemId).orElse(null);
        if (template == null || nominee == null || !context.jobId().equals(template.getJobId())
                || !context.jobId().equals(nominee.getJobId())
                || context.planGeneration() != template.getPlanGeneration()
                || context.planGeneration() != nominee.getPlanGeneration()
                || template.getNormalizedKind() != ImportRecordKind.TEMPLATE
                || nominee.getNormalizedKind() != ImportRecordKind.TEMPLATE_OPTION) {
            throw new BadRequestException("Template issue item does not belong to this import");
        }
        ImportItem category = itemRepository.findFirstByJobIdAndPlanGenerationAndNormalizedKindAndSourceId(
                context.jobId(), context.planGeneration(), ImportRecordKind.TEMPLATE_CATEGORY,
                nominee.getParentSourceId()).orElse(null);
        if (category == null || !template.getSourceId().equals(category.getParentSourceId())) {
            throw new BadRequestException("Template issue nominee does not belong to its root");
        }
        ObjectNode payload = templatePayloadWithoutPreparedPlan(template.getPayloadJson());
        template.setPayloadJson(writeJson(payload));
        nominee.setOutcome("NORMALIZATION_ISSUE");
        nominee.setIssue(issue);
        reviewQueue.synchronize(job, List.of(nominee), true);
        itemRepository.saveAll(List.of(template, nominee));

        long nextVersion;
        try {
            nextVersion = Math.addExact(job.getPreviewVersion(), 1);
        } catch (ArithmeticException exception) {
            throw new ConflictException("Import preview version is exhausted");
        }
        job.clearApplyProgress();
        LocalDateTime now = now();
        job.setPreviewVersion(nextVersion);
        job.setExpiresAt(now.plusHours(24));
        job.setState(ImportJobState.RESOLVING);
        job.setWorkPhase("RESOLVE");
        if (job.getResolutionProgressGeneration() != null) {
            job.setResolutionProgressPhase(ResolutionProgressPhase.WAITING_FOR_REVIEW);
        }
        job.setWorkPending(false);
        job.setNextRunAt(null);
        job.setUpdatedAt(now);
        releaseLease(job);
        return true;
    }

    private ObjectNode templatePayloadWithoutPreparedPlan(String serialized) {
        JsonNode original;
        try {
            original = serialized == null || serialized.isBlank()
                    ? objectMapper.createObjectNode() : objectMapper.readTree(serialized);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Staged Picks template payload is invalid", exception);
        }
        ObjectNode overlay;
        if (original.isObject() && original.path("_watchwiseResolution").asInt(-1) == 1
                && original.path("source").isObject() && original.path("resolution").isObject()) {
            overlay = (ObjectNode) original.deepCopy();
        } else {
            overlay = objectMapper.createObjectNode();
            overlay.put("_watchwiseResolution", 1);
            overlay.set("source", original.deepCopy());
            ObjectNode resolution = overlay.putObject("resolution");
            resolution.set("fields", objectMapper.createObjectNode());
        }
        JsonNode resolution = overlay.path("resolution");
        if (resolution.isObject()) ((ObjectNode) resolution).remove("preparedTemplate");
        return overlay;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean finishApplyChunk(ImportExecutionContext context, boolean moreUnits) {
        ImportJob job = lockRunnableJob(context, ImportJobState.IMPORTING);
        if (job == null || !"APPLY".equals(job.getWorkPhase())) return false;
        if (moreUnits) {
            job.setWorkPending(true);
            job.setNextRunAt(now());
            releaseLease(job);
            return true;
        }
        itemRepository.compactAppliedPayloads(context.jobId(), context.planGeneration(), COMPACTION_BATCH_SIZE);
        if (itemRepository.existsAppliedPayloads(context.jobId(), context.planGeneration())) {
            job.setWorkPending(true);
            job.setNextRunAt(now());
            releaseLease(job);
            return true;
        }
        completeApply(job, context);
        return true;
    }

    private void completeApply(ImportJob job, ImportExecutionContext context) {
        contentRuntimes.enqueueMissingRuntimes(context.jobId(), context.ownerId(), now());
        job.setState(ImportJobState.COMPLETED);
        job.setWorkPending(false);
        job.setNextRunAt(null);
        job.setCheckpoint(job.getCheckpoint() == null ? "COMPLETED" : job.getCheckpoint());
        releaseLease(job);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean scheduleRetry(ImportExecutionContext context, Duration delay, boolean terminal) {
        ImportJob job = lockRunnableJob(context, null);
        if (job == null) return false;
        if (terminal) {
            job.setState(ImportJobState.FAILED);
            job.setWorkPending(false);
            job.setNextRunAt(null);
        } else {
            job.setWorkPending(true);
            job.setNextRunAt(now().plus(delay));
        }
        releaseLease(job);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean failDeterministically(ImportExecutionContext context) {
        ImportJob job = lockRunnableJob(context, null);
        if (job == null || (!"INSPECT".equals(job.getWorkPhase())
                && !"NORMALIZE".equals(job.getWorkPhase()))) return false;
        job.setState(ImportJobState.FAILED);
        job.setWorkPhase(null);
        job.setWorkPending(false);
        job.setNextRunAt(null);
        job.setUpdatedAt(now());
        releaseLease(job);
        return true;
    }

    private ImportJob lockRunnableJob(ImportExecutionContext context, ImportJobState expectedState) {
        return lockRunnableJob(context, expectedState, false);
    }

    private ImportJob lockRunnableJob(ImportExecutionContext context, ImportJobState expectedState,
                                      boolean mayRenewExpiredLease) {
        ImportJob job = jobRepository.findByIdForUpdate(context.jobId()).orElse(null);
        LocalDateTime now = now();
        if (job == null || !job.getUserId().equals(context.ownerId())
                || !userRepository.existsById(context.ownerId())
                || (expectedState != null && job.getState() != expectedState)
                || !job.isWorkPending()
                || !context.leaseToken().equals(job.getLeaseToken())
                || job.getLeaseUntil() == null || (!mayRenewExpiredLease && !job.getLeaseUntil().isAfter(now))
                || (job.getState() != ImportJobState.IMPORTING
                && job.getExpiresAt() != null && !job.getExpiresAt().isAfter(now))
                || job.getPreviewVersion() != context.previewVersion()
                || readPlanGeneration(job.getSelectionJson()) != context.planGeneration()) {
            return null;
        }
        return job;
    }

    private ImportItem normalizedItem(ImportExecutionContext context, NormalizedImportRecord record,
                                     String parserVersion) {
        UUID itemId = uuidForItem(context, record.itemId());
        ImportItem item = ImportItem.builder()
                .id(itemId)
                .jobId(context.jobId())
                .planGeneration(context.planGeneration())
                .normalizedKind(record.kind())
                .sourceNamespace(record.sourceKey().namespace())
                .objectKind(record.sourceKey().objectKind())
                .sourceId(record.sourceKey().sourceId())
                .sourceEventKey(record.sourceKey().sourceId())
                .parentSourceId(record.parentSourceId())
                .parserVersion(parserVersion)
                .payloadJson(writeJson(record.payload()))
                .resolvedTargetJson(record.target() == null ? null : writeJson(record.target()))
                .outcome(isTemplateStructure(record.kind())
                        ? "RESOLVED"
                        : record.kind() == ImportRecordKind.LIST_METADATA && record.target() == null
                                ? record.payload().path("issueCode").isTextual() ? "NORMALIZATION_ISSUE" : "RESOLVED"
                                : null)
                .issue(record.kind() == ImportRecordKind.LIST_METADATA
                        && record.payload().path("issueCode").isTextual()
                        ? record.payload().path("issueExplanation").isTextual()
                            ? record.payload().path("issueExplanation").asString()
                            : record.payload().path("issueCode").asString()
                        : null)
                .ordinal(record.ordinal())
                .build();
        return item;
    }

    private boolean isTemplateStructure(ImportRecordKind kind) {
        return kind == ImportRecordKind.TEMPLATE || kind == ImportRecordKind.TEMPLATE_CATEGORY;
    }

    private UUID uuidForItem(ImportExecutionContext context, String itemId) {
        String seed = context.jobId() + ":" + context.planGeneration() + ":" + itemId;
        return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
    }

    private ImportUnitApplier applierFor(ImportItem item) {
        List<ImportUnitApplier> matches = appliers.stream()
                .filter(applier -> applier.supports(item.getNormalizedKind())).toList();
        if (matches.size() != 1) {
            throw new IllegalStateException("Import unit must have exactly one applier");
        }
        return matches.getFirst();
    }

    private void notifyTerminal(ImportExecutionContext context, ImportItem item) {
        for (ImportUnitTerminalListener listener : terminalListeners) listener.onTerminal(context, item);
    }

    private void checkpointAfterUnit(ImportJob job, ImportItem item) {
        job.setCheckpoint(Long.toString(item.getOrdinal()));
        if (job.getState() == ImportJobState.IMPORTING && job.isWorkPending()) renew(job);
        else releaseLease(job);
    }

    private long resolutionExamined(String outcome) {
        return outcome == null || "UNAVAILABLE".equals(outcome) ? 0 : 1;
    }

    private void pauseForPassAssignment(ImportJob job, ImportItem item, String issue,
                                       SourceApplicationDecision decision) {
        if (decision != SourceApplicationDecision.MATCH_REQUIRED) {
            throw new IllegalArgumentException("Only a match-required decision can pause event application");
        }
        ensureLateReviewProgress(job, item.getPlanGeneration());
        item.setDecision(ImportDecision.ASSIGN_PASS);
        item.setOutcome("MATCHED");
        item.setIssue(issue);
        reviewQueue.synchronize(job, List.of(item), true);
        itemRepository.save(item);
        job.setState(ImportJobState.READY);
        job.setWorkPhase("APPLY");
        if (job.getResolutionProgressGeneration() != null) {
            job.setResolutionProgressPhase(ResolutionProgressPhase.WAITING_FOR_REVIEW);
        }
        job.setWorkPending(false);
        job.setNextRunAt(null);
        releaseLease(job);
    }

    private void pauseForExpansionIssue(ImportJob job, ImportItem item, String issue) {
        ensureLateReviewProgress(job, item.getPlanGeneration());
        item.setOutcome("NORMALIZATION_ISSUE");
        item.setIssue(issue);
        reviewQueue.synchronize(job, List.of(item), true);
        itemRepository.save(item);
        job.setState(ImportJobState.READY);
        if (job.getResolutionProgressGeneration() != null) {
            job.setResolutionProgressPhase(ResolutionProgressPhase.WAITING_FOR_REVIEW);
        }
        job.setWorkPhase("APPLY");
        job.setWorkPending(false);
        job.setNextRunAt(null);
        releaseLease(job);
    }

    private void pauseForListIssue(ImportJob job, ImportItem item, String issue) {
        pauseForNormalizationIssue(job, item, issue);
    }

    private void pauseForNormalizationIssue(ImportJob job, ImportItem item, String issue) {
        ensureLateReviewProgress(job, item.getPlanGeneration());
        item.setOutcome("NORMALIZATION_ISSUE");
        item.setIssue(issue);
        reviewQueue.synchronize(job, List.of(item), true);
        itemRepository.save(item);
        job.setState(ImportJobState.READY);
        if (job.getResolutionProgressGeneration() != null) {
            job.setResolutionProgressPhase(ResolutionProgressPhase.WAITING_FOR_REVIEW);
        }
        job.setWorkPending(false);
        job.setNextRunAt(null);
        releaseLease(job);
    }

    private long readPlanGeneration(String selectionJson) {
        if (selectionJson == null || selectionJson.isBlank()) return 0;
        try {
            JsonNode root = objectMapper.readTree(selectionJson);
            JsonNode generation = root.get("planGeneration");
            return generation == null ? 0 : generation.asLong(-1);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Stored import plan is invalid", exception);
        }
    }

    private void ensureLateReviewProgress(ImportJob job, long generation) {
        if (job.getResolutionProgressGeneration() == null) {
            job.initializeResolutionProgress(generation, -1, 0, 0);
        }
        job.setResolutionProgressPhase(ResolutionProgressPhase.WAITING_FOR_REVIEW);
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Import checkpoint could not be serialized", exception);
        }
    }

    private void renew(ImportJob job) {
        LocalDateTime now = now();
        job.setLeaseUntil(now.plus(LEASE_DURATION));
        job.setNextRunAt(now);
        job.setUpdatedAt(now);
    }

    private void releaseLease(ImportJob job) {
        job.setLeaseToken(null);
        job.setLeaseUntil(null);
        job.setUpdatedAt(now());
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    public enum ResolutionState {
        READY(Duration.ZERO), WAITING_FOR_USER(Duration.ZERO), CONTINUE(Duration.ZERO), RETRY(Duration.ofMinutes(1));

        private final Duration backoff;

        ResolutionState(Duration backoff) {
            this.backoff = backoff;
        }

        public Duration backoff() {
            return backoff;
        }
    }

    public record ResolutionUpdate(UUID itemId, String outcome, String resolvedTargetJson,
                                   String normalizedContentKey, String resolvedContentKey, String issue) { }

    public record HistoryNormalizationUpdate(UUID itemId, ImportRecordKind normalizedKind, String payloadJson,
                                             String resolvedTargetJson, String resolvedContentKey,
                                             String outcome, String issue) { }

    public record WatchScopePreparation(UUID itemId, String payloadJson, String outcome, String issue) { }

    public record TemplateResolutionIssueUpdate(UUID itemId, String outcome, String issue) { }

    public record CollectionValidationIssueUpdate(UUID itemId, String payloadJson,
                                                  String outcome, String issue, boolean updateStatus) { }

    public record StandaloneListIdentityUpdate(UUID itemId, String payloadJson, String outcome, String issue) { }

    public static final class WaitForOtherJobException extends RuntimeException { }
}
