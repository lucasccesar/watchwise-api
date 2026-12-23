package com.watchwise.watchwise_api.notification.dto;

import java.util.List;

public record NotificationPageViewDTO(
        List<NotificationViewDTO> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext,
        long totalNotifications,
        long unreadNotifications,
        String backdropPath,
        String nextCursor
) {
    public NotificationPageViewDTO(List<NotificationViewDTO> content, int page, int size, long totalElements,
            int totalPages, boolean hasNext, long totalNotifications, long unreadNotifications) {
        this(content, page, size, totalElements, totalPages, hasNext, totalNotifications, unreadNotifications, null, null);
    }

    public NotificationPageViewDTO withBackdropPath(String path) {
        return new NotificationPageViewDTO(content, page, size, totalElements, totalPages, hasNext,
                totalNotifications, unreadNotifications, path, nextCursor);
    }
}
