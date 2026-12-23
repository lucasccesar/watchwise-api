package com.watchwise.watchwise_api.user.dto;

import com.watchwise.watchwise_api.user.entity.User;
import java.util.UUID;

public record SessionIdentityDTO(
        UUID id,
        String username,
        String email,
        String name,
        String description,
        String profilePicture,
        String banner,
        Boolean isProfilePublic,
        String preferredLanguage,
        String preferredRegion
) {
    public static SessionIdentityDTO from(User user) {
        return new SessionIdentityDTO(user.getId(), user.getUsername(), user.getEmail(), user.getName(),
                user.getDescription(), user.getProfilePicture(), user.getBanner(), user.getIsProfilePublic(),
                user.getPreferredLanguage(), user.getPreferredRegion());
    }
}
