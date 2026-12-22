UPDATE user_series_history_states state
SET valid_until = TIMESTAMPTZ '1970-01-01 00:00:00+00',
    version = state.version + 1
FROM users owner
WHERE owner.id = state.user_id
  AND state.valid_until > CURRENT_TIMESTAMP
  AND EXISTS (
      SELECT 1
      FROM calendar_schedule_completeness series
      JOIN calendar_schedule_completeness season
        ON season.series_tmdb_id = series.series_tmdb_id
       AND season.region = series.region
       AND season.language = series.language
       AND season.group_type = 'SEASON'
       AND season.season_number > 0
       AND season.complete
       AND season.expected_episode_count = 0
      WHERE series.group_type = 'SERIES'
        AND series.complete
        AND series.scope_version = state.schedule_version
        AND series.series_tmdb_id = state.series_tmdb_id
        AND series.region = owner.preferred_region
        AND series.language = owner.preferred_language
  );
