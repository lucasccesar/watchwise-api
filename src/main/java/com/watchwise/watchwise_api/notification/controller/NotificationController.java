package com.watchwise.watchwise_api.notification.controller;

import com.watchwise.watchwise_api.common.dto.PageResponseDTO;
import com.watchwise.watchwise_api.notification.dto.MarkAllNotificationsReadDTO;
import com.watchwise.watchwise_api.notification.dto.NotificationPageViewDTO;
import com.watchwise.watchwise_api.notification.dto.NotificationResponseDTO;
import com.watchwise.watchwise_api.notification.service.NotificationService;
import com.watchwise.watchwise_api.summary.service.SummaryService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;
    private final SummaryService summaryService;

    @GetMapping
    public ResponseEntity<PageResponseDTO<NotificationResponseDTO>> getNotifications(
            @RequestParam(required = false) Boolean isRead,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        Page<NotificationResponseDTO> notifications = notificationService.getNotifications(getCurrentUserId(), isRead, page, size);
        return ResponseEntity.ok(PageResponseDTO.of(notifications));
    }

    @GetMapping("/view")
    public ResponseEntity<NotificationPageViewDTO> getNotificationsView(
            @RequestParam(required = false) Boolean isRead,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String cursor
    ) {
        UUID viewerId = getCurrentUserId();
        var view = notificationService.getNotificationsView(viewerId, isRead, page, size, cursor);
        return ResponseEntity.ok(view.withBackdropPath(
                summaryService.getLatestWatchedBackdrop(viewerId).latestWatchedBackdropPath()));
    }

    @PatchMapping("/{notificationId}/read")
    public ResponseEntity<Void> markAsRead(@PathVariable UUID notificationId) {
        notificationService.markAsRead(getCurrentUserId(), notificationId);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/read-all")
    public ResponseEntity<MarkAllNotificationsReadDTO> markAllAsRead() {
        return ResponseEntity.ok(notificationService.markAllAsRead(getCurrentUserId()));
    }

    private UUID getCurrentUserId() {
        return (UUID) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }
}
