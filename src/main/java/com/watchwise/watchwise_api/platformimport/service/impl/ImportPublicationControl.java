package com.watchwise.watchwise_api.platformimport.service.impl;

import com.watchwise.watchwise_api.common.transaction.UserImportPublicationStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Component
@RequiredArgsConstructor
public class ImportPublicationControl implements UserImportPublicationStatus {
    private final JdbcClient jdbc;
    private final ConcurrentMap<UUID, Long> liveStagedItems = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, Set<UUID>> activeOwnerPublications = new ConcurrentHashMap<>();
    private final Set<UUID> cancelledJobs = ConcurrentHashMap.newKeySet();

    public void register(UUID jobId) {
        jdbc.sql("""
                INSERT INTO import_publication_control(job_id) VALUES (:jobId)
                ON CONFLICT DO NOTHING
                """).param("jobId", jobId).update();
    }

    public boolean exists(UUID jobId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM import_publication_control WHERE job_id = :jobId)")
                .param("jobId", jobId).query(Boolean.class).single();
    }

    @Override
    public boolean isPublishingFor(UUID ownerId) {
        if (activeOwnerPublications.containsKey(ownerId)) return true;
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM import_jobs job
                    JOIN import_publication_control control ON control.job_id = job.id
                    WHERE job.user_id = :ownerId AND job.state = 'IMPORTING'
                )
                """).param("ownerId", ownerId).query(Boolean.class).single();
    }

    public void beginPublication(UUID jobId, UUID ownerId) {
        liveStagedItems.put(jobId, 0L);
        activeOwnerPublications.compute(ownerId, (id, active) -> {
            Set<UUID> jobs = active == null ? ConcurrentHashMap.newKeySet() : active;
            jobs.add(jobId);
            return jobs;
        });
    }

    public Long stagedItems(UUID jobId) {
        Long staged = liveStagedItems.get(jobId);
        if (staged != null) return staged;
        return exists(jobId) ? 0L : null;
    }

    public void reportStagedItems(UUID jobId, long count) {
        liveStagedItems.replace(jobId, count);
    }

    public void endPublication(UUID jobId, UUID ownerId) {
        liveStagedItems.computeIfPresent(jobId, (id, staged) -> {
            cancelledJobs.remove(id);
            return null;
        });
        activeOwnerPublications.computeIfPresent(ownerId, (id, active) -> {
            active.remove(jobId);
            return active.isEmpty() ? null : active;
        });
    }

    public void clearCancellation(UUID jobId) {
        jdbc.sql("UPDATE import_publication_control SET cancellation_requested = FALSE WHERE job_id = :jobId")
                .param("jobId", jobId).update();
        cancelledJobs.remove(jobId);
    }

    public boolean isCancellationRequestedFast(UUID jobId) {
        return cancelledJobs.contains(jobId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void requestCancellation(UUID jobId, UUID ownerId) {
        int updated = jdbc.sql("""
                UPDATE import_publication_control control
                SET cancellation_requested = TRUE
                FROM import_jobs job
                WHERE control.job_id = :jobId AND job.id = control.job_id
                  AND job.user_id = :ownerId AND job.state = 'IMPORTING'
                """).param("jobId", jobId).param("ownerId", ownerId).update();
        if (updated == 1) markActiveCancellation(jobId);
    }

    private void markActiveCancellation(UUID jobId) {
        liveStagedItems.computeIfPresent(jobId, (id, staged) -> {
            cancelledJobs.add(id);
            return staged;
        });
    }

    public boolean isCancellationRequested(UUID jobId) {
        return jdbc.sql("SELECT cancellation_requested FROM import_publication_control WHERE job_id = :jobId")
                .param("jobId", jobId).query(Boolean.class).single();
    }

    public boolean fencePublication(UUID jobId) {
        return !lockCancellationRequested(jobId);
    }

    public boolean lockCancellationRequested(UUID jobId) {
        return jdbc.sql("""
                SELECT cancellation_requested FROM import_publication_control WHERE job_id = :jobId FOR UPDATE
                """).param("jobId", jobId).query(Boolean.class).single();
    }
}
