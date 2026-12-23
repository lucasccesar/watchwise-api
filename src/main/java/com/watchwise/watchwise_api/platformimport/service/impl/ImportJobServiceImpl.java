package com.watchwise.watchwise_api.platformimport.service.impl;

import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.exception.ConflictException;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.common.transaction.NewTransactionExecutor;
import jakarta.persistence.LockTimeoutException;
import com.watchwise.watchwise_api.platformimport.dto.ImportCommitDTO;
import com.watchwise.watchwise_api.platformimport.dto.ImportJobDTO;
import com.watchwise.watchwise_api.platformimport.dto.ImportPreviewDTO;
import com.watchwise.watchwise_api.platformimport.dto.ImportPreviewItemDTO;
import com.watchwise.watchwise_api.platformimport.dto.ImportResolutionDTO;
import com.watchwise.watchwise_api.platformimport.dto.ImportReviewPageDTO;
import com.watchwise.watchwise_api.platformimport.dto.ImportSelectionDTO;
import com.watchwise.watchwise_api.platformimport.entity.ImportJob;
import com.watchwise.watchwise_api.platformimport.mapper.ImportJobMapper;
import com.watchwise.watchwise_api.platformimport.model.ImportInputKind;
import com.watchwise.watchwise_api.platformimport.model.ImportArtifactReference;
import com.watchwise.watchwise_api.platformimport.model.ImportInventory;
import com.watchwise.watchwise_api.platformimport.model.ImportJobState;
import com.watchwise.watchwise_api.platformimport.model.ImportModeKey;
import com.watchwise.watchwise_api.platformimport.model.ImportPlanVersion;
import com.watchwise.watchwise_api.platformimport.model.ImportPlatform;
import com.watchwise.watchwise_api.platformimport.model.ImportSelection;
import com.watchwise.watchwise_api.platformimport.model.ImportSourceFormat;
import com.watchwise.watchwise_api.platformimport.model.StoredImportFile;
import com.watchwise.watchwise_api.platformimport.repository.ImportJobRepository;
import com.watchwise.watchwise_api.platformimport.service.ImportJobService;
import com.watchwise.watchwise_api.platformimport.service.ImportLimits;
import com.watchwise.watchwise_api.platformimport.service.ImportModeRegistry;
import com.watchwise.watchwise_api.platformimport.service.ImportPreviewService;
import com.watchwise.watchwise_api.platformimport.service.ImportUploadQuotaService;
import com.watchwise.watchwise_api.platformimport.storage.ImportFileStore;
import com.watchwise.watchwise_api.platformimport.storage.ImportArtifactReader;
import com.watchwise.watchwise_api.platformimport.storage.ImportStorageUnavailableException;
import com.watchwise.watchwise_api.platformimport.storage.ImportStorageKeyCollisionException;
import org.springframework.data.domain.Page;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.DateTimeException;
import java.util.Locale;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;

@Service
public class ImportJobServiceImpl implements ImportJobService {
    private final ImportJobRepository importJobRepository;
    private final ImportModeRegistry importModeRegistry;
    private final ImportPreviewService importPreviewService;
    private final ImportUploadQuotaService uploadQuotaService;
    private final ImportFileStore importFileStore;
    private final ImportArtifactReader importArtifactReader;
    private final ImportJobMapper importJobMapper;
    private final ImportLimits importLimits;
    private final Clock clock;
    private final ObjectMapper objectMapper;
    private final ImportPublicationControl publicationControl;
    private final NewTransactionExecutor transactions;

    public ImportJobServiceImpl(ImportJobRepository importJobRepository, ImportModeRegistry importModeRegistry,
                                ImportPreviewService importPreviewService,
                                ImportUploadQuotaService uploadQuotaService, ImportFileStore importFileStore,
                                ImportArtifactReader importArtifactReader,
                                ImportJobMapper importJobMapper, ImportLimits importLimits, Clock clock,
                                ObjectMapper objectMapper, ImportPublicationControl publicationControl,
                                NewTransactionExecutor transactions) {
        this.importJobRepository = importJobRepository;
        this.importModeRegistry = importModeRegistry;
        this.importPreviewService = importPreviewService;
        this.uploadQuotaService = uploadQuotaService;
        this.importFileStore = importFileStore;
        this.importArtifactReader = importArtifactReader;
        this.importJobMapper = importJobMapper;
        this.importLimits = importLimits;
        this.clock = clock;
        this.objectMapper = objectMapper;
        this.publicationControl = publicationControl;
        this.transactions = transactions;
    }

    @Override
    public ImportJobDTO create(UUID ownerId, MultipartFile file, ImportInputKind inputKind,
                               ImportSourceFormat sourceFormat, ImportPlatform platform,
                               String sourceAccountId, String timeZone) {
        if (ownerId == null) throw new BadRequestException("Authenticated import owner is required");
        validateMode(inputKind, sourceFormat, platform);
        importModeRegistry.require(new ImportModeKey(inputKind, sourceFormat));
        validateFile(file, sourceFormat, inputKind);
        if (inputKind == ImportInputKind.PICKS_TEMPLATE) validateTemplateUpload(file, inputKind, sourceFormat);
        validateSourceAccountId(sourceAccountId);
        validateTimeZone(timeZone);

        String storageKey = UUID.randomUUID().toString();
        ImportJob reservation = uploadQuotaService.reserve(ownerId, inputKind, sourceFormat, platform,
                sourceAccountId, timeZone, storageKey, file.getSize());
        StoredImportFile storedFile = null;
        try (InputStream input = file.getInputStream()) {
            storedFile = importFileStore.store(input, effectiveUploadLimit(inputKind), storageKey);
            if (storedFile.bytes() != file.getSize()) {
                throw new IOException("Stored import size differs from the uploaded size");
            }
            uploadQuotaService.markStored(ownerId, reservation.getId(), storedFile);
        } catch (IOException | RuntimeException failure) {
            if (failure instanceof ImportStorageKeyCollisionException) {
                try {
                    uploadQuotaService.markStorageCollision(ownerId, reservation.getId());
                } catch (RuntimeException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
                throw new ImportStorageUnavailableException(failure);
            }
            try {
                uploadQuotaService.markFailed(ownerId, reservation.getId());
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            if (storedFile != null) {
                try {
                    uploadQuotaService.enqueueCleanup(storageKey);
                } catch (RuntimeException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            if (failure instanceof RuntimeException runtimeException) throw runtimeException;
            throw new IllegalStateException("Private import storage failed", failure);
        }
        return get(ownerId, reservation.getId());
    }

    @Override
    @Transactional(readOnly = true)
    public ImportJobDTO get(UUID ownerId, UUID jobId) {
        ImportJob job = findOwned(ownerId, jobId);
        ImportPlanVersion version = ImportPlanVersion.from(
                job.getId(), job.getPreviewVersion(), job.getSelectionJson());
        return mapDto(job, version.digest());
    }

    @Override
    public ImportJobDTO select(UUID ownerId, UUID jobId, ImportSelectionDTO selection) {
        if (selection == null) throw new BadRequestException("Import selection is required");
        ImportSelection model = selection.toModel();
        importPreviewService.select(ownerId, jobId, model, selection.previewVersion());
        return get(ownerId, jobId);
    }

    @Override
    public ImportJobDTO resolve(UUID ownerId, UUID jobId, ImportResolutionDTO resolution) {
        if (resolution == null) throw new BadRequestException("Import resolution is required");
        importPreviewService.resolve(ownerId, jobId, resolution.operations(), resolution.previewVersion(),
                resolution.expectedReviewRevisions());
        return get(ownerId, jobId);
    }

    @Override
    @Transactional(readOnly = true)
    public ImportPreviewDTO preview(UUID ownerId, UUID jobId, int page, int size) {
        return previewPage(ownerId, jobId, page, size);
    }

    @Override
    public ImportReviewPageDTO reviewItems(UUID ownerId, UUID jobId, String cursor, int limit) {
        return importPreviewService.reviewItems(ownerId, jobId, cursor, limit);
    }

    @Override
    @Transactional
    public ImportJobDTO commit(UUID ownerId, UUID jobId, ImportCommitDTO commit) {
        if (commit == null) throw new BadRequestException("Import commit is required");
        ImportJob job = importJobRepository.findOwnedByIdForUpdate(jobId, ownerId)
                .orElseThrow(() -> new NotFoundException("Import job not found"));
        ImportPlanVersion currentVersion = ImportPlanVersion.from(
                job.getId(), job.getPreviewVersion(), job.getSelectionJson());
        if (commit.previewVersion() != job.getPreviewVersion()
                || !currentVersion.digest().equalsIgnoreCase(commit.digest())) {
            throw new ConflictException("Import preview has changed");
        }
        if (job.getState() == ImportJobState.IMPORTING
                || job.getState() == ImportJobState.COMPLETED
                || job.getState() == ImportJobState.COMPLETED_WITH_WARNINGS) {
            return mapDto(job, currentVersion.digest());
        }
        if (job.getState() != ImportJobState.READY) {
            throw new ConflictException("Import preview is not ready to commit");
        }
        if (job.getReviewRequiredCount() > 0) {
            throw new ConflictException("Import still has items awaiting review");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (job.getExpiresAt() != null && !job.getExpiresAt().isAfter(now)) {
            throw new ConflictException("Import job has expired");
        }
        job.setState(ImportJobState.IMPORTING);
        job.setWorkPhase("APPLY");
        job.setWorkPending(true);
        job.setNextRunAt(now);
        job.setUpdatedAt(now);
        try {
            importJobRepository.flush();
        } catch (DataIntegrityViolationException exception) {
            if (isActiveWriterConflict(exception)) {
                throw new ConflictException("Another import is already applying for this user");
            }
            throw exception;
        }
        if (job.getPlatform() != null
                && (job.getProgressAppliedItems() == null || job.getProgressAppliedItems() == 0)) {
            publicationControl.resetForPublication(job.getId());
        }
        return mapDto(job, currentVersion.digest());
    }

    @Override
    public ImportJobDTO cancel(UUID ownerId, UUID jobId) {
        publicationControl.requestCancellation(jobId, ownerId);
        ImportJobDTO result;
        try {
            result = transactions.runInNewTransaction(() -> cancelLocked(importJobRepository
                    .findOwnedByIdForUpdateNoWait(jobId, ownerId)
                    .orElseThrow(() -> new NotFoundException("Import job not found"))));
        } catch (PessimisticLockingFailureException | LockTimeoutException contention) {
            ImportJob current = findOwned(ownerId, jobId);
            if (current.getState() == ImportJobState.IMPORTING && publicationControl.exists(jobId)) {
                if (publicationControl.requestCancellation(jobId, ownerId)
                        || publicationControl.isCancellationRequested(jobId)) {
                    return toDto(current);
                }
                throw new ConflictException("Import publication is finishing");
            }
            result = transactions.runInNewTransaction(() -> cancelLocked(importJobRepository
                    .findOwnedByIdForUpdate(jobId, ownerId)
                    .orElseThrow(() -> new NotFoundException("Import job not found"))));
        }
        if (result.state() != ImportJobState.CANCELLED) {
            throw new ConflictException("Import job cannot be cancelled in its current state");
        }
        return result;
    }

    private ImportJobDTO cancelLocked(ImportJob job) {
        switch (job.getState()) {
            case FAILED -> {
                publicationControl.clearCancellation(job.getId());
                return toDto(job);
            }
            case CANCELLED, COMPLETED, COMPLETED_WITH_WARNINGS, EXPIRED -> {
                return toDto(job);
            }
            default -> { }
        }
        job.setState(ImportJobState.CANCELLED);
        job.setWorkPending(false);
        job.setNextRunAt(null);
        job.setLeaseToken(null);
        job.setLeaseUntil(null);
        job.setWorkPhase(null);
        job.setUpdatedAt(LocalDateTime.now(clock));
        return toDto(job);
    }

    @Override
    public ImportJobDTO retry(UUID ownerId, UUID jobId) {
        ImportJob job = findOwned(ownerId, jobId);
        if (job.getState() != ImportJobState.FAILED) {
            throw new ConflictException("Only failed import jobs can be retried");
        }
        if (job.getWorkPhase() == null || job.getWorkPhase().isBlank()) {
            throw new ConflictException("The import source file is no longer available");
        }
        if (job.getUploadSizeBytes() < 1) {
            throw new ConflictException("The import source file is no longer available");
        }
        importModeRegistry.require(new ImportModeKey(job.getInputKind(), job.getSourceFormat()));
        ImportArtifactReference artifact;
        try {
            artifact = new ImportArtifactReference(job.getStorageKey(), job.getUploadSizeBytes(), job.getZipDigest());
        } catch (RuntimeException exception) {
            throw new com.watchwise.watchwise_api.platformimport.storage.ImportArtifactIntegrityException(
                    com.watchwise.watchwise_api.platformimport.storage.ImportArtifactIntegrityException.Reason.CORRUPT,
                    exception);
        }
        try (var ignored = importArtifactReader.open(artifact)) { }
        uploadQuotaService.reactivate(ownerId, jobId);
        return get(ownerId, jobId);
    }

    @Override
    @Transactional(readOnly = true)
    public ImportPreviewDTO result(UUID ownerId, UUID jobId, int page, int size) {
        return previewPage(ownerId, jobId, page, size);
    }

    private ImportPreviewDTO previewPage(UUID ownerId, UUID jobId, int page, int size) {
        ImportJobDTO job = get(ownerId, jobId);
        Page<ImportPreviewItemDTO> items = importPreviewService.preview(ownerId, jobId, page, size);
        return new ImportPreviewDTO(job.id(), job.state(), job.previewVersion(), job.previewDigest(),
                items.getContent(), items.getNumber() + 1, items.getSize(), items.getTotalElements(), items.getTotalPages());
    }

    private ImportJobDTO toDto(ImportJob job) {
        ImportPlanVersion version = ImportPlanVersion.from(
                job.getId(), job.getPreviewVersion(), job.getSelectionJson());
        return mapDto(job, version.digest());
    }

    private ImportJobDTO mapDto(ImportJob job, String digest) {
        ImportJobDTO dto = importJobMapper.toDto(job, digest);
        var progress = dto.progress();
        if (job.getState() == ImportJobState.IMPORTING && progress != null) {
            Long staged = publicationControl.stagedItems(job.getId());
            if (staged != null) {
                progress = new com.watchwise.watchwise_api.platformimport.dto.ImportProgressDTO(progress.totalItems(),
                        progress.processedItems(), progress.appliedItems(), progress.skippedItems(),
                        Math.min(staged, progress.totalItems()));
            }
        }
        ImportInventory inventory = null;
        if (job.getState() == ImportJobState.AWAITING_SELECTION && job.getCheckpoint() != null) {
            try {
                inventory = objectMapper.readValue(job.getCheckpoint(), ImportInventory.class);
            } catch (JacksonException exception) {
                throw new IllegalStateException("Stored import inventory is invalid", exception);
            }
        }
        return new ImportJobDTO(dto.id(), dto.inputKind(), dto.sourceFormat(), dto.platform(), dto.state(),
                dto.version(), dto.previewVersion(), dto.previewDigest(), dto.createdAt(), dto.updatedAt(),
                dto.expiresAt(), inventory, dto.resolutionProgressAvailable(), progress, dto.resolutionProgress());
    }

    private ImportJob findOwned(UUID ownerId, UUID jobId) {
        if (ownerId == null || jobId == null) throw new BadRequestException("Import owner and job are required");
        return importJobRepository.findOwnedById(jobId, ownerId)
                .orElseThrow(() -> new NotFoundException("Import job not found"));
    }

    private boolean isActiveWriterConflict(DataIntegrityViolationException exception) {
        Throwable cause = exception.getCause();
        if (cause instanceof ConstraintViolationException violation) {
            return "uq_import_jobs_one_writer_per_user".equals(violation.getConstraintName());
        }
        return false;
    }

    private void validateMode(ImportInputKind inputKind, ImportSourceFormat sourceFormat, ImportPlatform platform) {
        if (inputKind == null || sourceFormat == null) throw new BadRequestException("Import kind and source format are required");
        boolean compatible = switch (inputKind) {
            case PLATFORM_ARCHIVE -> (sourceFormat == ImportSourceFormat.TRAKT_ZIP && platform == ImportPlatform.TRAKT)
                    || (sourceFormat == ImportSourceFormat.LETTERBOXD_ZIP && platform == ImportPlatform.LETTERBOXD);
            case SINGLE_LIST, SINGLE_WATCHLIST -> (sourceFormat == ImportSourceFormat.TRAKT_JSON && platform == ImportPlatform.TRAKT)
                    || (sourceFormat == ImportSourceFormat.LETTERBOXD_CSV && platform == ImportPlatform.LETTERBOXD);
            case PICKS_TEMPLATE -> sourceFormat == ImportSourceFormat.WATCHWISE_TEMPLATE_JSON && platform == null;
        };
        if (!compatible) throw new BadRequestException("Import kind, source format and platform are incompatible");
    }

    private void validateFile(MultipartFile file, ImportSourceFormat sourceFormat, ImportInputKind inputKind) {
        if (file == null || file.isEmpty()) throw new BadRequestException("An import file is required");
        long effectiveLimit = effectiveUploadLimit(inputKind);
        if (file.getSize() > effectiveLimit) {
            throw new MaxUploadSizeExceededException(effectiveLimit);
        }
        String name = StringUtils.getFilename(file.getOriginalFilename());
        String extension = name == null || name.lastIndexOf('.') < 0
                ? "" : name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String expectedExtension = switch (sourceFormat) {
            case TRAKT_ZIP, LETTERBOXD_ZIP -> "zip";
            case TRAKT_JSON, WATCHWISE_TEMPLATE_JSON -> "json";
            case LETTERBOXD_CSV -> "csv";
        };
        if (!expectedExtension.equals(extension)) throw new BadRequestException("File extension does not match the selected import format");
        validateMediaType(file.getContentType(), sourceFormat);
    }

    private void validateTemplateUpload(MultipartFile file, ImportInputKind inputKind,
                                       ImportSourceFormat sourceFormat) {
        try (InputStream input = file.getInputStream()) {
            importModeRegistry.validateUpload(new ImportModeKey(inputKind, sourceFormat), input);
        } catch (IOException exception) {
            throw new BadRequestException("Picks template JSON could not be read");
        }
    }

    private long effectiveUploadLimit(ImportInputKind inputKind) {
        return inputKind == ImportInputKind.PICKS_TEMPLATE
                ? Math.min(importLimits.maxUploadBytes(), importLimits.maxTemplateUploadBytes())
                : importLimits.maxUploadBytes();
    }

    private void validateMediaType(String contentType, ImportSourceFormat sourceFormat) {
        if (!StringUtils.hasText(contentType) || "application/octet-stream".equalsIgnoreCase(contentType.trim())) return;
        String mediaType = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        boolean compatible = switch (sourceFormat) {
            case TRAKT_ZIP, LETTERBOXD_ZIP -> mediaType.equals("application/zip")
                    || mediaType.equals("application/x-zip-compressed");
            case TRAKT_JSON, WATCHWISE_TEMPLATE_JSON -> mediaType.equals("application/json")
                    || mediaType.equals("text/json");
            case LETTERBOXD_CSV -> mediaType.equals("text/csv") || mediaType.equals("application/csv")
                    || mediaType.equals("application/vnd.ms-excel");
        };
        if (!compatible) throw new BadRequestException("Content type does not match the selected import format");
    }

    private void validateSourceAccountId(String sourceAccountId) {
        if (sourceAccountId != null && (sourceAccountId.trim().length() > 220
                || sourceAccountId.chars().anyMatch(Character::isISOControl))) {
            throw new BadRequestException("Import source account identifier is invalid");
        }
    }

    private void validateTimeZone(String timeZone) {
        try {
            if (StringUtils.hasText(timeZone)) ZoneId.of(timeZone.trim());
        } catch (DateTimeException exception) {
            throw new BadRequestException("Import time zone is invalid");
        }
    }
}
