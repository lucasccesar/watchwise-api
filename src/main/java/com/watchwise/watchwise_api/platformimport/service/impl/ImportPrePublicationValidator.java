package com.watchwise.watchwise_api.platformimport.service.impl;

import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.platformimport.entity.ImportItem;
import com.watchwise.watchwise_api.platformimport.model.ConfirmedWatchScopeSnapshot;
import com.watchwise.watchwise_api.platformimport.model.ImportDecision;
import com.watchwise.watchwise_api.platformimport.model.ImportRecordKind;
import com.watchwise.watchwise_api.platformimport.model.ImportTarget;
import com.watchwise.watchwise_api.platformimport.repository.ImportItemRepository;
import com.watchwise.watchwise_api.platformimport.service.ImportExecutionContext;
import com.watchwise.watchwise_api.platformimport.service.ImportLedger;
import com.watchwise.watchwise_api.platformimport.service.impl.ImportUnitTransaction.PublicationIssue;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ImportPrePublicationValidator {
    private static final int BATCH_SIZE = 200;
    private static final Duration LEASE_REFRESH_INTERVAL = Duration.ofSeconds(30);
    private static final UUID FIRST_ID = new UUID(0, 0);

    private final ImportItemRepository items;
    private final WatchEventImportApplier diary;
    private final CollectionImportApplier collections;
    private final WatchedSummaryImportApplier scopes;
    private final ImportLedger ledger;
    private final ImportUnitTransaction transactions;
    private final ObjectMapper mapper;
    private final Clock clock;

    public List<PublicationIssue> validate(ImportExecutionContext context) {
        List<PublicationIssue> issues = new ArrayList<>();
        long afterOrdinal = -1;
        UUID afterId = FIRST_ID;
        Instant refreshAt = clock.instant().plus(LEASE_REFRESH_INTERVAL);
        while (true) {
            Instant now = clock.instant();
            if (!now.isBefore(refreshAt)) {
                if (!transactions.refreshPublicationLease(context)) throw new StalePublicationException();
                refreshAt = now.plus(LEASE_REFRESH_INTERVAL);
            }
            List<ImportItem> page = items.findPublicationCandidatesAfter(context.jobId(), context.ownerId(),
                    context.planGeneration(), afterOrdinal, afterId, PageRequest.of(0, BATCH_SIZE));
            if (page.isEmpty()) break;

            List<ImportItem> events = page.stream().filter(item -> item.getNormalizedKind() == ImportRecordKind.DIARY_EVENT
                    && !item.isReviewPending() && item.getDecision() != ImportDecision.SKIP_ITEM).toList();
            Map<UUID, String> passIssues = events.isEmpty() ? Map.of()
                    : diary.validatePublicationPasses(context.ownerId(), events);
            for (ImportItem item : page) {
                PublicationIssue issue = validateItem(context, item, passIssues);
                if (issue != null) issues.add(issue);
            }

            if (page.size() < BATCH_SIZE) break;
            ImportItem last = page.getLast();
            afterOrdinal = last.getOrdinal();
            afterId = last.getId();
        }
        return List.copyOf(issues);
    }

    private PublicationIssue validateItem(ImportExecutionContext context, ImportItem item, Map<UUID, String> passIssues) {
        if (item.getDecision() == ImportDecision.SKIP_ITEM) return null;
        if (item.isReviewPending()) {
            return new PublicationIssue(item.getId(), item.getOutcome(), item.getIssue(), item.getDecision());
        }
        String passIssue = passIssues.get(item.getId());
        if (passIssue != null) {
            return new PublicationIssue(item.getId(), "MATCHED", passIssue, item.getDecision());
        }
        try {
            if (item.getNormalizedKind() == ImportRecordKind.LIST_METADATA) {
                collections.validateDeclaredListCount(context, item);
            }
            if (item.getDecision() == ImportDecision.CONFIRM_WATCH_SCOPE
                    || "deferred_opinion_replay".equals(item.getObjectKind())) {
                scopes.validatePublicationScope(context.ownerId(), item);
            }
            if (item.getNormalizedKind() == ImportRecordKind.SERIES_EXPANSION) {
                validateExpansion(context, item);
            }
        } catch (ListItemCountMismatchException mismatch) {
            if (!ledger.isConsumed(context.ownerId(), collections.sourceKey(context, item))) {
                return normalizationIssue(item, mismatch.getMessage());
            }
        } catch (WatchedSummaryImportApplier.WatchScopeConfirmationException issue) {
            return normalizationIssue(item, issue.getMessage());
        }
        return null;
    }

    private void validateExpansion(ImportExecutionContext context, ImportItem item) {
        try {
            JsonNode payload = mapper.readTree(item.getPayloadJson());
            JsonNode expansion = payload.path(LetterboxdSeriesExpansionApplier.EXPANSION_FIELD);
            if (!expansion.isObject()) {
                expansion = payload.path("source").path(LetterboxdSeriesExpansionApplier.EXPANSION_FIELD);
            }
            if (!expansion.isObject()) {
                throw new WatchedSummaryImportApplier.WatchScopeConfirmationException(
                        "SERIES_EXPANSION_PREPARATION_MISSING: Refresh the import preview before publication.");
            }
            ImportTarget resolved = mapper.readValue(item.getResolvedTargetJson(), ImportTarget.class);
            if (resolved instanceof ImportTarget.ContentTarget content && content.content().type() == ContentType.SERIES) {
                JsonNode prepared = expansion.path("preparedScope");
                if (!prepared.isObject()) {
                    throw new WatchedSummaryImportApplier.WatchScopeConfirmationException(
                            "SERIES_EXPANSION_SCOPE_MISSING: The prepared series calendar is missing.");
                }
                var snapshot = mapper.treeToValue(prepared, ConfirmedWatchScopeSnapshot.class);
                if (!expansion.path("scopeHash").asText().equals(snapshot.scheduleVersion())
                        || !scopes.isPreparedScopeCurrent(context.ownerId(), content.content(), snapshot)) {
                    throw new WatchedSummaryImportApplier.WatchScopeConfirmationException(
                            "WATCH_SCOPE_SCHEDULE_CHANGED: The prepared series calendar changed.");
                }
            }
        } catch (JacksonException | IllegalArgumentException invalid) {
            throw new WatchedSummaryImportApplier.WatchScopeConfirmationException(
                    "SERIES_EXPANSION_SCOPE_INVALID: The prepared series calendar is invalid.");
        }
    }

    private PublicationIssue normalizationIssue(ImportItem item, String issue) {
        ImportDecision decision = item.getDecision() == ImportDecision.RESOLVE_TARGET ? null : item.getDecision();
        return new PublicationIssue(item.getId(), "NORMALIZATION_ISSUE", issue, decision);
    }

    public static final class StalePublicationException extends RuntimeException { }
}
