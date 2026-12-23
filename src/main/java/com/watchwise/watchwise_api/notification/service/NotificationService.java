package com.watchwise.watchwise_api.notification.service;

import com.watchwise.watchwise_api.notification.dto.MarkAllNotificationsReadDTO;
import com.watchwise.watchwise_api.notification.dto.NotificationPageViewDTO;
import com.watchwise.watchwise_api.notification.dto.NotificationResponseDTO;
import org.springframework.data.domain.Page;

import java.util.UUID;

public interface NotificationService {

    Page<NotificationResponseDTO> getNotifications(UUID userId, Boolean isRead, Integer pageNumber, Integer pageSize);

    default NotificationPageViewDTO getNotificationsView(UUID userId, Boolean isRead, Integer page, Integer size) {
        return getNotificationsView(userId, isRead, page, size, null);
    }

    NotificationPageViewDTO getNotificationsView(UUID userId, Boolean isRead, Integer page, Integer size, String cursor);

    void markAsRead(UUID userId, UUID notificationId);

    MarkAllNotificationsReadDTO markAllAsRead(UUID userId);
}
