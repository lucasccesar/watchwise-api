package com.watchwise.watchwise_api.platformimport.dto;

import com.watchwise.watchwise_api.common.http.CacheFingerprint;
import com.watchwise.watchwise_api.platformimport.model.ImportInputKind;
import com.watchwise.watchwise_api.platformimport.model.ImportJobState;
import com.watchwise.watchwise_api.platformimport.model.ImportPlatform;
import com.watchwise.watchwise_api.platformimport.model.ImportSourceFormat;
import com.watchwise.watchwise_api.platformimport.model.ImportInventory;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.UUID;

public record ImportJobDTO(
        UUID id,
        ImportInputKind inputKind,
        ImportSourceFormat sourceFormat,
        ImportPlatform platform,
        ImportJobState state,
        long version,
        long previewVersion,
        String previewDigest,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime expiresAt,
        ImportInventory inventory,
        boolean resolutionProgressAvailable,
        ImportProgressDTO progress,
        ImportResolutionProgressDTO resolutionProgress
) implements CacheFingerprint {
    @Override
    public Object cacheFingerprint() {
        return Arrays.asList(id, state, version, previewVersion, updatedAt,
                resolutionProgressAvailable, progress, resolutionProgress);
    }
}
