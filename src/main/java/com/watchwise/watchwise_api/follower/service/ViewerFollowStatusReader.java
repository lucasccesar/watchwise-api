package com.watchwise.watchwise_api.follower.service;

import com.watchwise.watchwise_api.follower.repository.FollowerRepository;
import com.watchwise.watchwise_api.user.dto.ViewerFollowStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ViewerFollowStatusReader {

    private final FollowerRepository followerRepository;

    public Map<UUID, ViewerFollowStatus> read(UUID viewerId, Collection<UUID> authorIds) {
        if (viewerId == null || authorIds.isEmpty()) {
            return Map.of();
        }
        var targets = authorIds.stream().filter(Objects::nonNull).filter(id -> !viewerId.equals(id))
                .distinct().toList();
        Map<UUID, ViewerFollowStatus> statuses = new HashMap<>();
        statuses.put(viewerId, ViewerFollowStatus.SELF);
        if (!targets.isEmpty()) {
            followerRepository.findOutgoingViewerRelations(viewerId, targets).forEach(relation -> statuses.put(
                    relation.getFollowedId(), switch (relation.getStatus()) {
                        case ACCEPTED -> ViewerFollowStatus.ACCEPTED;
                        case PENDING -> ViewerFollowStatus.PENDING;
                    }));
        }
        return statuses;
    }
}
