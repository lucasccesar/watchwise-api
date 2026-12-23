package com.watchwise.watchwise_api.user.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDateTime;
import java.util.UUID;

public record PublicUserDTO(
        UUID id,
        String username,
        String name,
        String description,
        String profilePicture,
        Boolean isProfilePublic,
        LocalDateTime createdAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) ViewerFollowStatus viewerFollowStatus
) {
    public PublicUserDTO(UUID id, String username, String name, String description, String profilePicture,
            Boolean isProfilePublic, LocalDateTime createdAt) {
        this(id, username, name, description, profilePicture, isProfilePublic, createdAt, null);
    }

    public PublicUserDTO withViewerFollowStatus(ViewerFollowStatus status) {
        return new PublicUserDTO(id, username, name, description, profilePicture, isProfilePublic, createdAt, status);
    }

    public PublicUserDTO(UUID id, String username, String description, String profilePicture,
            Boolean isProfilePublic, LocalDateTime createdAt) {
        this(id, username, username, description, profilePicture, isProfilePublic, createdAt);
    }
}
