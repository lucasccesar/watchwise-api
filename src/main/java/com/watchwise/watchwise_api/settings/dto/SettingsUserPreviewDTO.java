package com.watchwise.watchwise_api.settings.dto;

import java.time.LocalDateTime;
import java.util.UUID;

public record SettingsUserPreviewDTO(
        UUID id, String username, String name, String profilePicture, LocalDateTime createdAt) {
    public SettingsUserPreviewDTO(UUID id, String username, String name, String profilePicture) {
        this(id, username, name, profilePicture, null);
    }
}
