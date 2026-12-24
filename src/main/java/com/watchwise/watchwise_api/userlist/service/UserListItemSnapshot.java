package com.watchwise.watchwise_api.userlist.service;

import com.watchwise.watchwise_api.userlist.dto.UserListItemResponseDTO;
import com.watchwise.watchwise_api.userlist.entity.UserListItem;

import java.util.List;

public record UserListItemSnapshot(
        List<UserListItemResponseDTO> items,
        List<UserListItem> entities) {

    public UserListItemSnapshot {
        items = items == null ? List.of() : List.copyOf(items);
        entities = entities == null ? List.of() : List.copyOf(entities);
    }

    public static UserListItemSnapshot ofItems(List<UserListItemResponseDTO> items) {
        return new UserListItemSnapshot(items, List.of());
    }
}
