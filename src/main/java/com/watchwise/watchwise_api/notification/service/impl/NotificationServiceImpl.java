package com.watchwise.watchwise_api.notification.service.impl;

import com.watchwise.watchwise_api.common.exception.ForbiddenException;
import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.common.pagination.PageRequestFactory;
import com.watchwise.watchwise_api.notification.dto.MarkAllNotificationsReadDTO;
import com.watchwise.watchwise_api.notification.dto.NotificationPageViewDTO;
import com.watchwise.watchwise_api.notification.dto.NotificationResponseDTO;
import com.watchwise.watchwise_api.notification.dto.NotificationViewDTO;
import com.watchwise.watchwise_api.notification.entity.Notification;
import com.watchwise.watchwise_api.notification.mapper.NotificationMapper;
import com.watchwise.watchwise_api.notification.repository.NotificationCountsProjection;
import com.watchwise.watchwise_api.notification.repository.NotificationRepository;
import com.watchwise.watchwise_api.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {

    private final NotificationRepository notificationRepository;
    private final NotificationMapper notificationMapper;
    private final PageRequestFactory pageRequestFactory;
    private final NotificationViewAssembler notificationViewAssembler;

    @Override
    public Page<NotificationResponseDTO> getNotifications(UUID userId, Boolean isRead, Integer pageNumber, Integer pageSize) {
        PageRequest pageRequest = pageRequestFactory.build(pageNumber, pageSize);

        Page<Notification> page = isRead == null
                ? notificationRepository.findByUserIdOrderByCreatedAtDesc(userId, pageRequest)
                : notificationRepository.findByUserIdAndIsReadOrderByCreatedAtDesc(userId, isRead, pageRequest);

        return page.map(notificationMapper::notificationToNotificationResponseDto);
    }

    @Override
    public NotificationPageViewDTO getNotificationsView(
            UUID authenticatedUserId, Boolean isRead, Integer page, Integer size, String cursor) {
        if (cursor != null) {
            return getViewAfter(authenticatedUserId, isRead, size, decodeCursor(cursor, authenticatedUserId, isRead));
        }
        PageRequest pageRequest = pageRequestFactory.build(page, size, 20);

        Page<Notification> notifications = isRead == null
                ? notificationRepository.findByUserIdOrderByCreatedAtDesc(authenticatedUserId, pageRequest)
                : notificationRepository.findByUserIdAndIsReadOrderByCreatedAtDesc(
                        authenticatedUserId, isRead, pageRequest);
        return toView(authenticatedUserId, isRead, notifications.getContent(), notifications.getNumber() + 1,
                notifications.getSize(), notifications.getTotalElements(), notifications.getTotalPages(),
                notifications.hasNext(), notificationRepository.findCountsByUserId(authenticatedUserId));
    }

    private NotificationPageViewDTO getViewAfter(UUID userId, Boolean isRead, Integer requestedSize, Cursor cursor) {
        int size = pageRequestFactory.build(1, requestedSize, 20).getPageSize();
        List<Notification> rows = notificationRepository.findVisibleAfter(userId, isRead, cursor.createdAt(),
                cursor.id(), PageRequest.of(0, size + 1));
        boolean hasNext = rows.size() > size;
        NotificationCountsProjection counts = notificationRepository.findCountsByUserId(userId);
        long total = isRead == null ? counts.getTotalNotifications()
                : isRead ? counts.getTotalNotifications() - counts.getUnreadNotifications() : counts.getUnreadNotifications();
        int totalPages = (int) Math.min(Integer.MAX_VALUE, Math.ceilDiv(total, size));
        return toView(userId, isRead, hasNext ? rows.subList(0, size) : rows, cursor.page(), size,
                total, totalPages, hasNext, counts);
    }

    private NotificationPageViewDTO toView(UUID userId, Boolean isRead, List<Notification> notifications,
            int page, int size, long total, int totalPages, boolean hasNext, NotificationCountsProjection counts) {
        List<NotificationResponseDTO> responses = notifications.stream()
                .map(notificationMapper::notificationToNotificationResponseDto).toList();
        List<NotificationViewDTO> content = notificationViewAssembler.assemble(responses, userId);
        String next = hasNext && !notifications.isEmpty()
                ? encodeCursor(userId, isRead, page, notifications.getLast()) : null;
        return new NotificationPageViewDTO(content, page, size, total, totalPages, hasNext,
                counts.getTotalNotifications(), counts.getUnreadNotifications(), null, next);
    }

    private String encodeCursor(UUID userId, Boolean isRead, int page, Notification last) {
        String raw = userId + "|" + isRead + "|" + page + "|" + last.getCreatedAt() + "|" + last.getId();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private Cursor decodeCursor(String value, UUID userId, Boolean isRead) {
        if (value.length() > 192) {
            throw new BadRequestException("Invalid cursor");
        }
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length == 5 && userId.toString().equals(parts[0]) && String.valueOf(isRead).equals(parts[1])) {
                int previousPage = Integer.parseInt(parts[2]);
                LocalDateTime createdAt = LocalDateTime.parse(parts[3]);
                UUID id = UUID.fromString(parts[4]);
                if (previousPage > 0 && previousPage < Integer.MAX_VALUE
                        && createdAt.getYear() >= 1 && createdAt.getYear() <= 9999 && id.toString().equals(parts[4])) {
                    return new Cursor(previousPage + 1, createdAt, id);
                }
            }
        } catch (IllegalArgumentException | DateTimeParseException invalid) {
            throw new BadRequestException("Invalid cursor");
        }
        throw new BadRequestException("Invalid cursor");
    }

    private record Cursor(int page, LocalDateTime createdAt, UUID id) {}

    @Override
    @Transactional
    public void markAsRead(UUID userId, UUID notificationId) {
        Notification notification = notificationRepository.findByIdForUpdate(notificationId)
                .orElseThrow(() -> new NotFoundException("Notification not found"));

        if (!notification.getUser().getId().equals(userId)) {
            throw new ForbiddenException("This notification does not belong to you");
        }

        notification.setIsRead(true);
        notification.setUpdatedAt(LocalDateTime.now());
        notificationRepository.save(notification);
    }

    @Override
    @Transactional
    public MarkAllNotificationsReadDTO markAllAsRead(UUID userId) {
        int updated = notificationRepository.markAllAsRead(userId, LocalDateTime.now());
        return new MarkAllNotificationsReadDTO(updated, 0L);
    }
}
