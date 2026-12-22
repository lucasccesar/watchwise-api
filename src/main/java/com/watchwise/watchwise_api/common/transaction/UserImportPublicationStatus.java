package com.watchwise.watchwise_api.common.transaction;

import java.util.UUID;

@FunctionalInterface
public interface UserImportPublicationStatus {
    boolean isPublishingFor(UUID ownerId);
}
