ALTER TABLE refresh_tokens
    ADD COLUMN session_id UUID,
    ADD COLUMN session_closed BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX idx_refresh_tokens_session_id
    ON refresh_tokens (session_id)
    WHERE session_id IS NOT NULL;
