package com.watchwise.watchwise_api.platformimport.service.impl;

import com.watchwise.watchwise_api.common.transaction.UserImportPublicationStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ImportPublicationControl implements UserImportPublicationStatus {
    private final JdbcClient jdbc;

    public void register(UUID jobId) {
        jdbc.sql("""
                INSERT INTO import_publication_control(job_id) VALUES (:jobId)
                ON CONFLICT DO NOTHING
                """).param("jobId", jobId).update();
    }

    public boolean exists(UUID jobId) {
        return stagedItems(jobId) != null;
    }

    @Override
    public boolean isPublishingFor(UUID ownerId) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM import_jobs job
                    JOIN import_publication_control control ON control.job_id = job.id
                    WHERE job.user_id = :ownerId AND job.state = 'IMPORTING'
                )
                """).param("ownerId", ownerId).query(Boolean.class).single();
    }

    public Long stagedItems(UUID jobId) {
        return jdbc.sql("SELECT staged_items FROM import_publication_control WHERE job_id = :jobId")
                .param("jobId", jobId).query(Long.class).optional().orElse(null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reportStagedItems(UUID jobId, long count) {
        jdbc.sql("UPDATE import_publication_control SET staged_items = :count WHERE job_id = :jobId")
                .param("count", count).param("jobId", jobId).update();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void requestCancellation(UUID jobId, UUID ownerId) {
        jdbc.sql("""
                UPDATE import_publication_control control
                SET cancellation_requested = TRUE
                FROM import_jobs job
                WHERE control.job_id = :jobId AND job.id = control.job_id
                  AND job.user_id = :ownerId AND job.state = 'IMPORTING'
                """).param("jobId", jobId).param("ownerId", ownerId).update();
    }

    public boolean isCancellationRequested(UUID jobId) {
        return jdbc.sql("SELECT cancellation_requested FROM import_publication_control WHERE job_id = :jobId")
                .param("jobId", jobId).query(Boolean.class).single();
    }

    public boolean fencePublication(UUID jobId) {
        return !jdbc.sql("""
                SELECT cancellation_requested FROM import_publication_control WHERE job_id = :jobId FOR UPDATE
                """).param("jobId", jobId).query(Boolean.class).single();
    }
}
