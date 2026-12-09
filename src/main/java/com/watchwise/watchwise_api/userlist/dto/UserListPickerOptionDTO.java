package com.watchwise.watchwise_api.userlist.dto;

import com.watchwise.watchwise_api.userlist.entity.UserListVisibility;

import java.util.UUID;

public record UserListPickerOptionDTO(
        UUID id,
        String name,
        UserListVisibility visibility,
        UserListItemScope itemScope,
        long itemsCount,
        boolean containsContent,
        UUID contentItemId
) {
}
