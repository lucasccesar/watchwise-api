package com.watchwise.watchwise_api.userlist.service;

import com.watchwise.watchwise_api.content.dto.WatchStatus;
import com.watchwise.watchwise_api.userlist.entity.UserListItem;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public interface UserListContentStateService {

    UserListContentStateResult resolve(UUID viewerId, Collection<UserListItem> items);

    UserListContentStateResult resolve(
            UUID viewerId,
            Collection<UserListItem> allItems,
            Set<UUID> detailedStateItemIds,
            Set<UUID> statusFilterCandidateItemIds,
            WatchStatus requiredWatchStatusFilter);

    Map<UUID, Double> resolveWatchedPercentages(UUID viewerId, Collection<UserListItem> items);
}
