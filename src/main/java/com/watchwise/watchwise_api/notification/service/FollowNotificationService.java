package com.watchwise.watchwise_api.notification.service;

import com.watchwise.watchwise_api.user.entity.User;

import java.util.Collection;
import java.util.UUID;

public interface FollowNotificationService {

    void notifyFollowRequested(User requester, User profileOwner);

    void notifyNewFollower(User follower, User profileOwner);

    void notifyFollowRequestsAccepted(User profileOwner, Collection<User> requesters);

    void markRequestsRead(UUID profileOwnerId, Collection<UUID> requesterIds);
}
