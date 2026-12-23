package com.watchwise.watchwise_api.user.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;

public record UserPreviewDTO(
        UUID id,
        String username,
        String name,
        String profilePicture,
        Boolean isProfilePublic,
        @JsonInclude(JsonInclude.Include.NON_NULL) ViewerFollowStatus viewerFollowStatus
) {
    public UserPreviewDTO(UUID id, String username, String name, String profilePicture, Boolean isProfilePublic) {
        this(id, username, name, profilePicture, isProfilePublic, null);
    }

    public UserPreviewDTO withViewerFollowStatus(ViewerFollowStatus status) {
        return new UserPreviewDTO(id, username, name, profilePicture, isProfilePublic, status);
    }

    public UserPreviewDTO(UUID id, String username, String profilePicture, Boolean isProfilePublic) {
        this(id, username, username, profilePicture, isProfilePublic);
    }
}
