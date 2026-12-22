ALTER TABLE picks_template_options ADD COLUMN display_order INTEGER;

WITH ordered AS (
    SELECT id, ROW_NUMBER() OVER (PARTITION BY category_id ORDER BY created_at, id) AS seq
    FROM picks_template_options
)
UPDATE picks_template_options option_row
SET display_order = ordered.seq
FROM ordered
WHERE option_row.id = ordered.id;

ALTER TABLE picks_template_options
    ALTER COLUMN display_order SET NOT NULL,
    ADD CONSTRAINT ck_picks_template_options_display_order CHECK (display_order >= 1);

CREATE INDEX idx_picks_template_options_category_order
    ON picks_template_options (category_id, display_order, id);
