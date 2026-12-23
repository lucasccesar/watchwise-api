package com.watchwise.watchwise_api.userlist.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record UserListItemBulkDeleteDTO(@NotNull @Size(min = 1, max = 100) List<@NotNull UUID> itemIds) {
}
