package com.watchwise.watchwise_api.platformimport.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.List;
import java.util.UUID;

@Repository
public class ImportContentRuntimeRepository {
    private final JdbcTemplate jdbc;

    public ImportContentRuntimeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void enqueueMissingRuntimes(UUID jobId, UUID ownerId, LocalDateTime now) {
        // Lock a conflicting task until publication commits. If a worker is deleting the task,
        // PostgreSQL instead inserts a new one for any episodes that publication just added.
        jdbc.update("""
                INSERT INTO import_content_runtime_tasks AS task (kind, tmdb_id, season_number, ready_at)
                SELECT DISTINCT CASE WHEN c.type = 'MOVIE' THEN 'MOVIE' ELSE 'SEASON' END,
                    COALESCE(c.tmdb_id, c.series_tmdb_id), COALESCE(c.season_number, -1), CAST(? AS timestamp)
                FROM external_import_links link
                JOIN diary_entries diary ON diary.id = link.target_id AND diary.user_id = link.user_id
                JOIN contents c ON c.id = diary.content_id
                WHERE link.owning_job_id = ? AND link.user_id = ? AND link.state = 'APPLIED'
                    AND link.target_type = 'DIARY_ENTRY' AND c.type IN ('MOVIE', 'EPISODE')
                    AND c.runtime_minutes IS NULL
                ORDER BY 1, 2, 3
                ON CONFLICT (kind, tmdb_id, season_number) DO UPDATE SET ready_at = task.ready_at
                """, now, jobId, ownerId);
    }

    public Task claim(LocalDateTime now, LocalDateTime leaseUntil, int maxAttempts) {
        List<Task> tasks = claimBatch(now, leaseUntil, 1, maxAttempts);
        return tasks.isEmpty() ? null : tasks.getFirst();
    }

    public List<Task> claimBatch(LocalDateTime now, LocalDateTime leaseUntil, int limit, int maxAttempts) {
        if (limit <= 0) return List.of();
        return jdbc.query("""
                WITH candidate AS (
                    SELECT kind, tmdb_id, season_number FROM import_content_runtime_tasks
                    WHERE ready_at <= ? AND attempts < ?
                    ORDER BY ready_at, kind, tmdb_id, season_number
                    FOR UPDATE SKIP LOCKED LIMIT ?
                )
                UPDATE import_content_runtime_tasks task
                SET ready_at = ?, lease_token = gen_random_uuid(), attempts = task.attempts + 1
                FROM candidate
                WHERE (task.kind, task.tmdb_id, task.season_number) =
                    (candidate.kind, candidate.tmdb_id, candidate.season_number)
                RETURNING task.kind, task.tmdb_id, task.season_number, task.lease_token, task.attempts
                """, result -> {
                    var tasks = new java.util.ArrayList<Task>();
                    while (result.next()) {
                        tasks.add(new Task(result.getString("kind").equals("MOVIE"),
                                result.getString("tmdb_id"), result.getInt("season_number"),
                                result.getObject("lease_token", UUID.class), result.getInt("attempts")));
                    }
                    return tasks;
                }, now, maxAttempts, limit, leaseUntil);
    }

    public boolean removeClaim(Task task) {
        return jdbc.update("""
                DELETE FROM import_content_runtime_tasks
                WHERE kind = ? AND tmdb_id = ? AND season_number = ? AND lease_token = ?
                """, task.kind(), task.tmdbId(), task.seasonNumber(), task.leaseToken()) == 1;
    }

    public void retry(Task task, LocalDateTime readyAt) {
        jdbc.update("""
                UPDATE import_content_runtime_tasks SET ready_at = ?, lease_token = NULL
                WHERE kind = ? AND tmdb_id = ? AND season_number = ? AND lease_token = ?
                """, readyAt, task.kind(), task.tmdbId(), task.seasonNumber(), task.leaseToken());
    }

    public void releaseOnShutdown(Task task, LocalDateTime readyAt) {
        jdbc.update("""
                UPDATE import_content_runtime_tasks
                SET ready_at = ?, lease_token = NULL, attempts = GREATEST(attempts - 1, 0)
                WHERE kind = ? AND tmdb_id = ? AND season_number = ? AND lease_token = ?
                """, readyAt, task.kind(), task.tmdbId(), task.seasonNumber(), task.leaseToken());
    }

    public int discardExhausted(LocalDateTime now, int maxAttempts) {
        return jdbc.update("""
                DELETE FROM import_content_runtime_tasks
                WHERE ready_at <= ? AND attempts >= ?
                """, now, maxAttempts);
    }

    public void fillMovieRuntime(String tmdbId, int runtime, LocalDateTime now) {
        jdbc.update("""
                UPDATE contents SET runtime_minutes = ?, updated_at = ?
                WHERE type = 'MOVIE' AND tmdb_id = ? AND runtime_minutes IS NULL
                """, runtime, now, tmdbId);
    }

    public void fillSeasonRuntimes(String seriesId, int season, Map<Integer, Integer> runtimes, LocalDateTime now) {
        var entries = runtimes.entrySet().stream().toList();
        Integer[] episodes = entries.stream().map(Map.Entry::getKey).toArray(Integer[]::new);
        Integer[] minutes = entries.stream().map(Map.Entry::getValue).toArray(Integer[]::new);
        jdbc.update("""
                UPDATE contents c SET runtime_minutes = runtime.minutes, updated_at = ?
                FROM unnest(CAST(? AS integer[]), CAST(? AS integer[])) AS runtime(episode_number, minutes)
                WHERE c.type = 'EPISODE' AND c.series_tmdb_id = ? AND c.season_number = ?
                    AND c.episode_number = runtime.episode_number AND c.runtime_minutes IS NULL
                """, now, new SqlArrayValue("integer", (Object[]) episodes),
                new SqlArrayValue("integer", (Object[]) minutes), seriesId, season);
    }

    public record Task(boolean movie, String tmdbId, int seasonNumber, UUID leaseToken, int attempts) {
        String kind() {
            return movie ? "MOVIE" : "SEASON";
        }
    }
}
