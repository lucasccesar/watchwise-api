CREATE TABLE import_content_runtime_tasks (
    kind VARCHAR(10) NOT NULL,
    tmdb_id VARCHAR(20) NOT NULL,
    season_number INTEGER NOT NULL,
    ready_at TIMESTAMP NOT NULL,
    lease_token UUID,
    attempts INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (kind, tmdb_id, season_number),
    CHECK ((kind = 'MOVIE' AND season_number = -1) OR (kind = 'SEASON' AND season_number >= 0))
);

CREATE INDEX idx_import_content_runtime_tasks_ready
    ON import_content_runtime_tasks (ready_at, kind, tmdb_id, season_number);
