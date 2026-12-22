package com.watchwise.watchwise_api.platformimport.dto;

public record ImportProgressDTO(
        long totalItems,
        long processedItems,
        long appliedItems,
        long skippedItems,
        Long stagedItems
) {
    public ImportProgressDTO(long totalItems, long processedItems, long appliedItems, long skippedItems) {
        this(totalItems, processedItems, appliedItems, skippedItems, null);
    }

    public ImportProgressDTO {
        if (totalItems < 0 || appliedItems < 0 || skippedItems < 0
                || appliedItems > totalItems || skippedItems > totalItems
                || appliedItems > totalItems - skippedItems
                || processedItems != appliedItems + skippedItems
                || (stagedItems != null && (stagedItems < 0 || stagedItems > totalItems))) {
            throw new IllegalArgumentException("Import progress counts are inconsistent");
        }
    }
}
