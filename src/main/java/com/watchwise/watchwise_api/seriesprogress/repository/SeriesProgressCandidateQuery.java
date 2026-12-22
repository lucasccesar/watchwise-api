package com.watchwise.watchwise_api.seriesprogress.repository;

final class SeriesProgressCandidateQuery {
    static final String ROWS = """
            WITH episode_entries AS (
                SELECT c.series_tmdb_id AS series_tmdb_id,
                       c.season_number AS season_number,
                       c.episode_number AS episode_number,
                       c.runtime_minutes AS runtime_minutes,
                       d.watched_date AS watched_date,
                       d.created_at AS created_at,
                       d.id AS diary_entry_id,
                       COALESCE(d.watched_date, d.created_at::date) AS effective_date
                FROM diary_entries d
                JOIN contents c ON c.id = d.content_id
                WHERE d.user_id = :userId
                AND c.type = 'EPISODE'
                AND c.season_number > 0
            ),
            watched_series AS (
                SELECT series_tmdb_id, COUNT(DISTINCT (season_number, episode_number)) AS watched_coordinates
                FROM episode_entries
                GROUP BY series_tmdb_id
            ),
            candidate_series AS (
                SELECT watched_series.series_tmdb_id
                FROM watched_series
                WHERE (
                    :includeCompletedOrDropped = TRUE
                    OR NOT EXISTS (
                    SELECT 1
                    FROM diary_completion_projections completion
                    JOIN contents completed_series ON completed_series.id = completion.content_id
                    JOIN user_series_history_states state
                      ON state.user_id = completion.user_id
                     AND state.series_tmdb_id = watched_series.series_tmdb_id
                    JOIN users completion_user ON completion_user.id = completion.user_id
                    LEFT JOIN series_progress_metadata released
                      ON released.series_tmdb_id = watched_series.series_tmdb_id
                    WHERE completion.user_id = :userId
                    AND completed_series.type = 'SERIES'
                    AND completed_series.tmdb_id = watched_series.series_tmdb_id
                    AND completion.history_revision = state.history_revision
                    AND completion.history_revision = state.computed_revision
                    AND completion.schedule_version = state.schedule_version
                    AND completion.valid_until > CURRENT_TIMESTAMP
                    AND state.valid_until > CURRENT_TIMESTAMP
                    AND EXISTS (
                        SELECT 1
                        FROM calendar_schedule_completeness marker
                        WHERE marker.group_type = 'SERIES'
                          AND marker.series_tmdb_id = watched_series.series_tmdb_id
                          AND marker.season_number IS NULL
                          AND marker.region = completion_user.preferred_region
                          AND marker.language = completion_user.preferred_language
                          AND marker.scope_version = completion.schedule_version
                          AND marker.complete = TRUE
                    )
                    AND (released.regular_released_episode_count IS NULL OR
                         released.regular_released_episode_count <= watched_series.watched_coordinates)
                    )
                )
                AND (
                    :includeCompletedOrDropped = TRUE
                    OR NOT EXISTS (
                    SELECT 1
                    FROM dropped_entries dropped
                    JOIN contents dropped_series ON dropped_series.id = dropped.content_id
                    WHERE dropped.user_id = :userId
                    AND dropped.type = 'SERIES'
                    AND dropped_series.type = 'SERIES'
                    AND dropped_series.tmdb_id = watched_series.series_tmdb_id
                    )
                )
            ),
            distinct_episode_coordinates AS (
                SELECT DISTINCT ee.series_tmdb_id,
                                ee.season_number,
                                ee.episode_number,
                                ee.runtime_minutes
                FROM episode_entries ee
                JOIN candidate_series cs ON cs.series_tmdb_id = ee.series_tmdb_id
            ),
            series_aggregates AS (
                SELECT dec.series_tmdb_id,
                       COUNT(*) AS watched_episode_count,
                       CASE WHEN COUNT(dec.runtime_minutes) = COUNT(*)
                            THEN COALESCE(SUM(dec.runtime_minutes), 0)
                            ELSE NULL END AS watched_runtime_minutes,
                       COUNT(dec.runtime_minutes) = COUNT(*) AS watched_runtime_complete
                FROM distinct_episode_coordinates dec
                GROUP BY dec.series_tmdb_id
            ),
            max_progress AS (
                SELECT dec.series_tmdb_id,
                       MAX(dec.season_number) AS max_season_number
                FROM distinct_episode_coordinates dec
                GROUP BY dec.series_tmdb_id
            ),
            max_progress_episode AS (
                SELECT dec.series_tmdb_id,
                       MAX(dec.episode_number) AS max_episode_number
                FROM distinct_episode_coordinates dec
                JOIN max_progress mp ON mp.series_tmdb_id = dec.series_tmdb_id
                                      AND mp.max_season_number = dec.season_number
                GROUP BY dec.series_tmdb_id
            ),
            last_watched_ranked AS MATERIALIZED (
                SELECT DISTINCT ON (ee.series_tmdb_id)
                       ee.series_tmdb_id,
                       ee.season_number,
                       ee.episode_number,
                       ee.effective_date,
                       ee.created_at
                FROM episode_entries ee
                JOIN candidate_series cs ON cs.series_tmdb_id = ee.series_tmdb_id
                ORDER BY ee.series_tmdb_id, ee.effective_date DESC, ee.created_at DESC, ee.diary_entry_id DESC
            ),
            candidate_rows AS (
                SELECT sa.series_tmdb_id,
                       sa.watched_episode_count,
                       sa.watched_runtime_minutes,
                       sa.watched_runtime_complete,
                       mp.max_season_number,
                       mpe.max_episode_number,
                       lw.effective_date AS last_watched_date,
                       lw.created_at AS last_watched_created_at,
                       lw.season_number AS last_watched_season_number,
                       lw.episode_number AS last_watched_episode_number,
                       metadata.regular_released_episode_count AS total_released_episode_count,
                       metadata.total_known_runtime AS total_known_runtime,
                       metadata.last_released_episode_date AS last_released_episode_date,
                       CASE WHEN metadata.regular_released_episode_count > 0
                                      AND sa.watched_episode_count >= metadata.regular_released_episode_count
                            THEN 1 ELSE 0 END AS completion_sort_order,
                       GREATEST(
                           metadata.regular_released_episode_count::bigint - sa.watched_episode_count,
                           0::bigint
                       ) AS remaining_episode_count,
                       CASE
                           WHEN metadata.total_known_runtime IS NULL
                                OR sa.watched_runtime_complete = FALSE
                           THEN NULL
                           ELSE GREATEST(
                               metadata.total_known_runtime::bigint - sa.watched_runtime_minutes,
                               0::bigint
                           )
                       END AS remaining_runtime_minutes
                FROM series_aggregates sa
                JOIN max_progress mp ON mp.series_tmdb_id = sa.series_tmdb_id
                JOIN max_progress_episode mpe ON mpe.series_tmdb_id = sa.series_tmdb_id
                JOIN last_watched_ranked lw ON lw.series_tmdb_id = sa.series_tmdb_id
                LEFT JOIN series_progress_metadata metadata
                    ON metadata.series_tmdb_id = sa.series_tmdb_id
            )
            SELECT series_tmdb_id AS seriesTmdbId,
                   watched_episode_count AS watchedEpisodeCount,
                   watched_runtime_minutes AS watchedRuntimeMinutes,
                   watched_runtime_complete AS watchedRuntimeComplete,
                   max_season_number AS maxSeasonNumber,
                   max_episode_number AS maxEpisodeNumber,
                   last_watched_date AS lastWatchedDate,
                   last_watched_created_at AS lastWatchedCreatedAt,
                   last_watched_season_number AS lastWatchedSeasonNumber,
                   last_watched_episode_number AS lastWatchedEpisodeNumber,
                   total_released_episode_count AS totalReleasedEpisodeCount,
                   total_known_runtime AS totalKnownRuntime,
                   last_released_episode_date AS lastReleasedEpisodeDate,
                   completion_sort_order AS completionSortOrder,
                   remaining_episode_count AS remainingEpisodeCount,
                   remaining_runtime_minutes AS remainingRuntimeMinutes
            FROM candidate_rows
            WHERE CAST(:afterCompletionSortOrder AS integer) IS NULL
               OR completion_sort_order > CAST(:afterCompletionSortOrder AS integer)
               OR (completion_sort_order = CAST(:afterCompletionSortOrder AS integer)
                   AND last_watched_date < CAST(:afterDate AS date))
               OR (completion_sort_order = CAST(:afterCompletionSortOrder AS integer)
                   AND last_watched_date = CAST(:afterDate AS date)
                   AND last_watched_created_at < CAST(:afterCreatedAt AS timestamp))
               OR (completion_sort_order = CAST(:afterCompletionSortOrder AS integer)
                   AND last_watched_date = CAST(:afterDate AS date)
                   AND last_watched_created_at = CAST(:afterCreatedAt AS timestamp)
                   AND series_tmdb_id > CAST(:afterSeriesTmdbId AS text))
            ORDER BY
                completion_sort_order ASC,
                CASE WHEN :sort = 'LAST_WATCHED' AND :direction = 'ASC' THEN last_watched_date END ASC NULLS LAST,
                CASE WHEN :sort = 'LAST_WATCHED' AND :direction = 'ASC' THEN last_watched_created_at END ASC NULLS LAST,
                CASE WHEN :sort = 'LAST_WATCHED' AND :direction = 'DESC' THEN last_watched_date END DESC NULLS LAST,
                CASE WHEN :sort = 'LAST_WATCHED' AND :direction = 'DESC' THEN last_watched_created_at END DESC NULLS LAST,
                CASE WHEN :sort = 'LAST_RELEASED' AND :direction = 'ASC' THEN last_released_episode_date END ASC NULLS LAST,
                CASE WHEN :sort = 'LAST_RELEASED' AND :direction = 'DESC' THEN last_released_episode_date END DESC NULLS LAST,
                CASE WHEN :sort = 'REMAINING_EPISODES' AND :direction = 'ASC' THEN remaining_episode_count END ASC NULLS LAST,
                CASE WHEN :sort = 'REMAINING_EPISODES' AND :direction = 'DESC' THEN remaining_episode_count END DESC NULLS LAST,
                CASE WHEN :sort = 'REMAINING_RUNTIME' AND :direction = 'ASC' THEN remaining_runtime_minutes END ASC NULLS LAST,
                CASE WHEN :sort = 'REMAINING_RUNTIME' AND :direction = 'DESC' THEN remaining_runtime_minutes END DESC NULLS LAST,
                series_tmdb_id ASC

    """;

    static final String COUNT = """
            WITH watched_series AS (
                SELECT c.series_tmdb_id,
                       COUNT(DISTINCT (c.season_number, c.episode_number)) AS watched_coordinates
                FROM diary_entries d
                JOIN contents c ON c.id = d.content_id
                WHERE d.user_id = :userId
                AND c.type = 'EPISODE'
                AND c.season_number > 0
                GROUP BY c.series_tmdb_id
            ),
            candidate_series AS (
                SELECT watched_series.series_tmdb_id
                FROM watched_series
                WHERE (
                    :includeCompletedOrDropped = TRUE
                    OR NOT EXISTS (
                    SELECT 1
                    FROM diary_completion_projections completion
                    JOIN contents completed_series ON completed_series.id = completion.content_id
                    JOIN user_series_history_states state
                      ON state.user_id = completion.user_id
                     AND state.series_tmdb_id = watched_series.series_tmdb_id
                    JOIN users completion_user ON completion_user.id = completion.user_id
                    LEFT JOIN series_progress_metadata released
                      ON released.series_tmdb_id = watched_series.series_tmdb_id
                    WHERE completion.user_id = :userId
                    AND completed_series.type = 'SERIES'
                    AND completed_series.tmdb_id = watched_series.series_tmdb_id
                    AND completion.history_revision = state.history_revision
                    AND completion.history_revision = state.computed_revision
                    AND completion.schedule_version = state.schedule_version
                    AND completion.valid_until > CURRENT_TIMESTAMP
                    AND state.valid_until > CURRENT_TIMESTAMP
                    AND EXISTS (
                        SELECT 1
                        FROM calendar_schedule_completeness marker
                        WHERE marker.group_type = 'SERIES'
                          AND marker.series_tmdb_id = watched_series.series_tmdb_id
                          AND marker.season_number IS NULL
                          AND marker.region = completion_user.preferred_region
                          AND marker.language = completion_user.preferred_language
                          AND marker.scope_version = completion.schedule_version
                          AND marker.complete = TRUE
                    )
                    AND (released.regular_released_episode_count IS NULL OR
                         released.regular_released_episode_count <= watched_series.watched_coordinates)
                    )
                )
                AND (
                    :includeCompletedOrDropped = TRUE
                    OR NOT EXISTS (
                    SELECT 1
                    FROM dropped_entries dropped
                    JOIN contents dropped_series ON dropped_series.id = dropped.content_id
                    WHERE dropped.user_id = :userId
                    AND dropped.type = 'SERIES'
                    AND dropped_series.type = 'SERIES'
                    AND dropped_series.tmdb_id = watched_series.series_tmdb_id
                    )
                )
            )
            SELECT COUNT(*)
            FROM candidate_series
            WHERE :sort IS NOT NULL

    """;

    private SeriesProgressCandidateQuery() {
    }
}
