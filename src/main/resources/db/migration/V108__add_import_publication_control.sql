CREATE TABLE import_publication_control (
    job_id UUID PRIMARY KEY REFERENCES import_jobs(id) ON DELETE CASCADE,
    staged_items BIGINT NOT NULL DEFAULT 0 CHECK (staged_items >= 0),
    cancellation_requested BOOLEAN NOT NULL DEFAULT FALSE
);
