package com.watchwise.watchwise_api.diaryentry.repository;

import com.watchwise.watchwise_api.calendar.service.WatchedCalendarKey;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.diaryentry.entity.DiaryEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public interface DiaryEntryRepository extends JpaRepository<DiaryEntry, UUID>, DiaryEntryRepositoryCustom {

    @Query("""
            SELECT d.user.id AS userId, COUNT(d.id) AS count
            FROM DiaryEntry d
            WHERE d.user.id IN :userIds AND d.ignore = false
            GROUP BY d.user.id
            """)
    List<UserDiaryCount> countVisibleDiaryEntriesByUserIdIn(@Param("userIds") Collection<UUID> userIds);

    interface UserDiaryCount {
        UUID getUserId();
        Long getCount();
    }

    // --- Feed (GET /feed) ---

    @Query("""
            SELECT d FROM DiaryEntry d JOIN FETCH d.content JOIN FETCH d.user
            WHERE d.user.id IN :userIds
            AND d.ignore = false
            AND (
                CAST(:cursorCreatedAt AS timestamp) IS NULL
                OR d.createdAt < :cursorCreatedAt
                OR (d.createdAt = :cursorCreatedAt AND :cursorId IS NOT NULL AND d.id < :cursorId)
            )
            ORDER BY d.createdAt DESC, d.id DESC
            """)
    List<DiaryEntry> findFeedCandidates(
            @Param("userIds") Collection<UUID> userIds,
            @Param("cursorCreatedAt") LocalDateTime cursorCreatedAt,
            @Param("cursorId") UUID cursorId,
            Pageable pageable);

    @Modifying
    @Query("UPDATE DiaryEntry d SET d.likesCount = d.likesCount + 1 WHERE d.id = :id")
    void incrementLikesCount(@Param("id") UUID id);

    @Modifying
    @Query("UPDATE DiaryEntry d SET d.likesCount = d.likesCount - 1 WHERE d.id = :id AND d.likesCount > 0")
    void decrementLikesCount(@Param("id") UUID id);

    @Query("SELECT d FROM DiaryEntry d JOIN FETCH d.content WHERE d.user.id = :userId ORDER BY d.createdAt DESC, d.id DESC")
    Page<DiaryEntry> findByUserIdOrderByCreatedAtDesc(@Param("userId") UUID userId, Pageable pageable);

    @Query("""
            SELECT d FROM DiaryEntry d JOIN FETCH d.content
            WHERE d.user.id = :userId
            AND (:type IS NULL OR d.content.type = :type)
            AND (CAST(:watchedDateStart AS date) IS NULL OR d.watchedDate >= :watchedDateStart)
            AND (CAST(:watchedDateEnd AS date) IS NULL OR d.watchedDate <= :watchedDateEnd)
            AND (:hasReview IS NULL
                 OR (:hasReview = TRUE AND d.comment IS NOT NULL)
                 OR (:hasReview = FALSE AND d.comment IS NULL))
            AND (:seriesTmdbId IS NULL OR (
                d.content.type = com.watchwise.watchwise_api.content.entity.ContentType.EPISODE
                AND d.content.seriesTmdbId = :seriesTmdbId))
            AND (:score IS NULL OR d.score = :score)
            ORDER BY d.createdAt DESC, d.id DESC
            """)
    Page<DiaryEntry> findByUserIdWithFilters(
            @Param("userId") UUID userId,
            @Param("type") ContentType type,
            @Param("watchedDateStart") LocalDate watchedDateStart,
            @Param("watchedDateEnd") LocalDate watchedDateEnd,
            @Param("hasReview") Boolean hasReview,
            @Param("seriesTmdbId") String seriesTmdbId,
            @Param("score") Integer score,
            Pageable pageable);

    default Page<DiaryEntry> findByUserIdWithFilters(
            UUID userId,
            ContentType type,
            LocalDate watchedDateStart,
            LocalDate watchedDateEnd,
            Boolean hasReview,
            Pageable pageable) {
        return findByUserIdWithFilters(userId, type, watchedDateStart, watchedDateEnd, hasReview, null, null, pageable);
    }

    interface DiarySeriesCount {
        String getSeriesTmdbId();
        Long getEntriesCount();
    }

    @Query(value = """
            SELECT c.series_tmdb_id AS seriesTmdbId,
                   COUNT(d.id) AS entriesCount
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId
            AND c.type = 'EPISODE'
            GROUP BY c.series_tmdb_id
            ORDER BY COUNT(d.id) DESC,
                     c.series_tmdb_id ASC
            """, nativeQuery = true)
    List<DiarySeriesCount> findSeriesEntryCountsByUserId(@Param("userId") UUID userId);

    List<DiaryEntry> findByUserIdAndContentIdAndWatchNumberGreaterThan(UUID userId, UUID contentId, Integer watchNumber);

    @Query("SELECT d FROM DiaryEntry d JOIN FETCH d.user WHERE d.id = :id")
    Optional<DiaryEntry> findByIdWithUser(@Param("id") UUID id);

    @Query("SELECT d FROM DiaryEntry d JOIN FETCH d.content JOIN FETCH d.user WHERE d.id = :id")
    Optional<DiaryEntry> findByIdWithContentAndUser(@Param("id") UUID id);

    @Query("SELECT d FROM DiaryEntry d JOIN FETCH d.content JOIN FETCH d.user WHERE d.id IN :ids")
    List<DiaryEntry> findByIdInWithContentAndUser(@Param("ids") Collection<UUID> ids);

    @Query("SELECT d FROM DiaryEntry d JOIN FETCH d.content WHERE d.user.id = :userId AND d.id IN :ids")
    List<DiaryEntry> findOwnedEntriesWithContent(@Param("userId") UUID userId, @Param("ids") Collection<UUID> ids);

    interface ContentReviewKey {
        UUID getReviewId();
        String getSource();
    }

    String USER_REVIEW_KEYS = """
            FROM (
                SELECT d.id AS review_id, 'DIARY' AS source,
                       COALESCE(d.watched_date::timestamp, d.created_at AT TIME ZONE 'UTC') AS activity_at,
                       c.type AS content_type, d.score AS score, d.watched_in_theater AS in_theater
                FROM diary_entries d
                JOIN contents c ON c.id = d.content_id
                WHERE d.user_id = :userId
                  AND c.type IN ('MOVIE', 'EPISODE')
                  AND d.comment IS NOT NULL AND btrim(d.comment) <> ''
                UNION ALL
                SELECT r.id AS review_id, 'CONTENT_REVIEW' AS source,
                       COALESCE(r.source_published_at AT TIME ZONE 'UTC',
                                r.source_published_on::timestamp,
                                r.created_at AT TIME ZONE 'UTC') AS activity_at,
                       r.content_type, r.score_at_publication, false
                FROM content_reviews r
                WHERE r.user_id = :userId
                  AND r.content_type IN ('SERIES', 'SEASON')
                  AND r.publication_kind = 'WRITTEN_REVIEW'
                  AND r.comment IS NOT NULL AND btrim(r.comment) <> ''
            ) reviews
            """;

    String USER_REVIEW_FILTERS = """
            WHERE (CAST(:type AS text) IS NULL OR content_type = :type)
              AND (CAST(:dateFrom AS date) IS NULL OR activity_at::date >= :dateFrom)
              AND (CAST(:dateTo AS date) IS NULL OR activity_at::date <= :dateTo)
              AND (CAST(:scoreFrom AS integer) IS NULL OR score >= :scoreFrom)
              AND (CAST(:scoreTo AS integer) IS NULL OR score <= :scoreTo)
              AND (NOT :theaterOnly OR in_theater)
            """;

    @Query(value = "SELECT review_id, source " + USER_REVIEW_KEYS + " ORDER BY activity_at DESC, review_id DESC",
            countQuery = "SELECT COUNT(*) " + USER_REVIEW_KEYS, nativeQuery = true)
    Page<ContentReviewKey> findUserReviewKeys(@Param("userId") UUID userId, Pageable pageable);

    @Query(value = "SELECT review_id, source " + USER_REVIEW_KEYS + USER_REVIEW_FILTERS + """
            ORDER BY CASE WHEN :sortBy = 'RATING_DESC' THEN score END DESC NULLS LAST,
                     CASE WHEN :sortBy = 'RATING_ASC' THEN score END ASC NULLS LAST,
                     CASE WHEN :sortBy = 'OLDEST' THEN activity_at::date END ASC,
                     CASE WHEN :sortBy <> 'OLDEST' THEN activity_at::date END DESC,
                     review_id ASC, source ASC
            """, countQuery = "SELECT COUNT(*) " + USER_REVIEW_KEYS + USER_REVIEW_FILTERS, nativeQuery = true)
    Page<ContentReviewKey> findFilteredUserReviewKeys(
            @Param("userId") UUID userId,
            @Param("type") String type,
            @Param("dateFrom") LocalDate dateFrom,
            @Param("dateTo") LocalDate dateTo,
            @Param("scoreFrom") Integer scoreFrom,
            @Param("scoreTo") Integer scoreTo,
            @Param("theaterOnly") boolean theaterOnly,
            @Param("sortBy") String sortBy,
            Pageable pageable);
    default Page<ContentReviewKey> findContentReviewKeys(
            UUID contentId, UUID viewerId, Pageable pageable) {
        return findContentReviewKeys(contentId, viewerId, ContentReviewSort.RECENT.name(), pageable);
    }

    @Query(value = """
            SELECT review_id, source
            FROM (
                SELECT d.id AS review_id, 'DIARY' AS source, d.likes_count AS likes_count, d.created_at AS created_at
                FROM diary_entries d
                JOIN users u ON u.id = d.user_id
                WHERE d.content_id = :contentId
                  AND d.comment IS NOT NULL
                  AND (u.is_profile_public = true
                       OR u.id = :viewerId
                       OR EXISTS (
                           SELECT 1 FROM followers f
                           WHERE f.follower_id = :viewerId AND f.followed_id = u.id
                           AND f.status = 'ACCEPTED'
                       ))
                  AND NOT EXISTS (SELECT 1 FROM user_blocks b
                                  WHERE (b.blocker_id = :viewerId AND b.blocked_id = u.id)
                                     OR (b.blocker_id = u.id AND b.blocked_id = :viewerId))
                  AND (:sort <> 'FOLLOWING' OR EXISTS (
                           SELECT 1 FROM followers f
                           WHERE f.follower_id = :viewerId AND f.followed_id = u.id
                           AND f.status = 'ACCEPTED'
                       ))
                UNION ALL
                SELECT d.id AS review_id, 'DROPPED' AS source, d.likes_count AS likes_count, d.created_at AS created_at
                FROM dropped_entries d
                JOIN users u ON u.id = d.user_id
                WHERE d.content_id = :contentId
                  AND d.comment IS NOT NULL
                  AND (u.is_profile_public = true
                       OR u.id = :viewerId
                       OR EXISTS (
                           SELECT 1 FROM followers f
                           WHERE f.follower_id = :viewerId AND f.followed_id = u.id
                           AND f.status = 'ACCEPTED'
                       ))
                  AND NOT EXISTS (SELECT 1 FROM user_blocks b
                                  WHERE (b.blocker_id = :viewerId AND b.blocked_id = u.id)
                                     OR (b.blocker_id = u.id AND b.blocked_id = :viewerId))
                  AND (:sort <> 'FOLLOWING' OR EXISTS (
                           SELECT 1 FROM followers f
                           WHERE f.follower_id = :viewerId AND f.followed_id = u.id
                           AND f.status = 'ACCEPTED'
                       ))
                UNION ALL
                SELECT r.id AS review_id, 'CONTENT_REVIEW' AS source,
                       (SELECT COUNT(*) FROM likes l WHERE l.content_review_id = r.id) AS likes_count,
                       COALESCE(r.source_published_at AT TIME ZONE 'UTC',
                                r.source_published_on::timestamp,
                                r.created_at AT TIME ZONE 'UTC') AS created_at
                FROM content_reviews r
                JOIN users u ON u.id = r.user_id
                WHERE r.content_id = :contentId
                  AND r.publication_kind = 'WRITTEN_REVIEW'
                  AND r.comment IS NOT NULL AND btrim(r.comment) <> ''
                  AND (u.is_profile_public = true OR u.id = :viewerId OR EXISTS (
                           SELECT 1 FROM followers f
                           WHERE f.follower_id = :viewerId AND f.followed_id = u.id
                             AND f.status = 'ACCEPTED'))
                  AND NOT EXISTS (SELECT 1 FROM user_blocks b
                                  WHERE (b.blocker_id = :viewerId AND b.blocked_id = u.id)
                                     OR (b.blocker_id = u.id AND b.blocked_id = :viewerId))
                  AND (:sort <> 'FOLLOWING' OR EXISTS (
                           SELECT 1 FROM followers f
                           WHERE f.follower_id = :viewerId AND f.followed_id = u.id
                             AND f.status = 'ACCEPTED'))
            ) reviews
            ORDER BY CASE WHEN :sort = 'POPULAR' THEN likes_count END DESC,
                     created_at DESC, review_id DESC
            """,
            countQuery = """
            SELECT COUNT(*)
            FROM (
                SELECT d.id
                FROM diary_entries d
                JOIN users u ON u.id = d.user_id
                WHERE d.content_id = :contentId
                  AND d.comment IS NOT NULL
                  AND (u.is_profile_public = true
                       OR u.id = :viewerId
                       OR EXISTS (
                           SELECT 1 FROM followers f
                           WHERE f.follower_id = :viewerId AND f.followed_id = u.id
                           AND f.status = 'ACCEPTED'
                       ))
                  AND NOT EXISTS (SELECT 1 FROM user_blocks b
                                  WHERE (b.blocker_id = :viewerId AND b.blocked_id = u.id)
                                     OR (b.blocker_id = u.id AND b.blocked_id = :viewerId))
                  AND (:sort <> 'FOLLOWING' OR EXISTS (
                           SELECT 1 FROM followers f
                           WHERE f.follower_id = :viewerId AND f.followed_id = u.id
                           AND f.status = 'ACCEPTED'
                       ))
                UNION ALL
                SELECT d.id
                FROM dropped_entries d
                JOIN users u ON u.id = d.user_id
                WHERE d.content_id = :contentId
                  AND d.comment IS NOT NULL
                  AND (u.is_profile_public = true
                       OR u.id = :viewerId
                       OR EXISTS (
                           SELECT 1 FROM followers f
                           WHERE f.follower_id = :viewerId AND f.followed_id = u.id
                           AND f.status = 'ACCEPTED'
                       ))
                  AND NOT EXISTS (SELECT 1 FROM user_blocks b
                                  WHERE (b.blocker_id = :viewerId AND b.blocked_id = u.id)
                                     OR (b.blocker_id = u.id AND b.blocked_id = :viewerId))
                  AND (:sort <> 'FOLLOWING' OR EXISTS (
                           SELECT 1 FROM followers f
                           WHERE f.follower_id = :viewerId AND f.followed_id = u.id
                           AND f.status = 'ACCEPTED'
                       ))
                UNION ALL
                SELECT r.id
                FROM content_reviews r
                JOIN users u ON u.id = r.user_id
                WHERE r.content_id = :contentId
                  AND r.publication_kind = 'WRITTEN_REVIEW'
                  AND r.comment IS NOT NULL AND btrim(r.comment) <> ''
                  AND (u.is_profile_public = true OR u.id = :viewerId OR EXISTS (
                           SELECT 1 FROM followers f
                           WHERE f.follower_id = :viewerId AND f.followed_id = u.id
                             AND f.status = 'ACCEPTED'))
                  AND NOT EXISTS (SELECT 1 FROM user_blocks b
                                  WHERE (b.blocker_id = :viewerId AND b.blocked_id = u.id)
                                     OR (b.blocker_id = u.id AND b.blocked_id = :viewerId))
                  AND (:sort <> 'FOLLOWING' OR EXISTS (
                           SELECT 1 FROM followers f
                           WHERE f.follower_id = :viewerId AND f.followed_id = u.id
                             AND f.status = 'ACCEPTED'))
            ) reviews
            """, nativeQuery = true)
    Page<ContentReviewKey> findContentReviewKeys(
            @Param("contentId") UUID contentId, @Param("viewerId") UUID viewerId,
            @Param("sort") String sort, Pageable pageable);

    @Query(value = """
            SELECT COUNT(*)
            FROM (
                SELECT d.id
                FROM diary_entries d
                JOIN users u ON u.id = d.user_id
                WHERE d.content_id = :contentId
                  AND d.comment IS NOT NULL
                  AND (u.is_profile_public = true OR u.id = :viewerId OR EXISTS (
                      SELECT 1 FROM followers f
                      WHERE f.follower_id = :viewerId AND f.followed_id = u.id AND f.status = 'ACCEPTED'))
                  AND NOT EXISTS (SELECT 1 FROM user_blocks b
                      WHERE (b.blocker_id = :viewerId AND b.blocked_id = u.id)
                         OR (b.blocker_id = u.id AND b.blocked_id = :viewerId))
                UNION ALL
                SELECT d.id
                FROM dropped_entries d
                JOIN users u ON u.id = d.user_id
                WHERE d.content_id = :contentId
                  AND d.comment IS NOT NULL
                  AND (u.is_profile_public = true OR u.id = :viewerId OR EXISTS (
                      SELECT 1 FROM followers f
                      WHERE f.follower_id = :viewerId AND f.followed_id = u.id AND f.status = 'ACCEPTED'))
                  AND NOT EXISTS (SELECT 1 FROM user_blocks b
                      WHERE (b.blocker_id = :viewerId AND b.blocked_id = u.id)
                         OR (b.blocker_id = u.id AND b.blocked_id = :viewerId))
                UNION ALL
                SELECT r.id
                FROM content_reviews r
                JOIN users u ON u.id = r.user_id
                WHERE r.content_id = :contentId
                  AND r.publication_kind = 'WRITTEN_REVIEW'
                  AND r.comment IS NOT NULL AND btrim(r.comment) <> ''
                  AND (u.is_profile_public = true OR u.id = :viewerId OR EXISTS (
                      SELECT 1 FROM followers f
                      WHERE f.follower_id = :viewerId AND f.followed_id = u.id AND f.status = 'ACCEPTED'))
                  AND NOT EXISTS (SELECT 1 FROM user_blocks b
                      WHERE (b.blocker_id = :viewerId AND b.blocked_id = u.id)
                         OR (b.blocker_id = u.id AND b.blocked_id = :viewerId))
            ) visible_reviews
            """, nativeQuery = true)
    long countVisibleContentReviews(@Param("contentId") UUID contentId, @Param("viewerId") UUID viewerId);

    @Query("""
            SELECT COALESCE(MAX(de.watchNumber), 0) FROM DiaryEntry de
            WHERE de.user.id = :userId
            AND de.content.id = :contentId
            """)
    int findMaxWatchNumber(@Param("userId") UUID userId, @Param("contentId") UUID contentId);

    Optional<DiaryEntry> findFirstByUserIdAndContentIdAndWatchNumber(UUID userId, UUID contentId, Integer watchNumber);

    @Query("""
            SELECT DISTINCT d.content.id FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.id IN :contentIds
            """)
    Set<UUID> findWatchedDirectContentIds(
            @Param("userId") UUID userId, @Param("contentIds") Collection<UUID> contentIds);

    @Query(value = """
            SELECT EXISTS (
                SELECT 1
                FROM diary_entries d
                JOIN contents c ON c.id = d.content_id
                WHERE d.user_id = :userId
                  AND :type = 'MOVIE'
                  AND c.type = 'MOVIE'
                  AND c.tmdb_id = :tmdbId
            ) OR (
                :type = 'SERIES' AND EXISTS (
                    SELECT 1
                    FROM diary_entries d
                    JOIN contents c ON c.id = d.content_id
                    WHERE d.user_id = :userId
                      AND c.type = 'EPISODE'
                      AND c.series_tmdb_id = :tmdbId
                )
            )
            """, nativeQuery = true)
    boolean existsWatchEvidenceForWatchlist(
            @Param("userId") UUID userId,
            @Param("type") String type,
            @Param("tmdbId") String tmdbId);

    @Query("""
            SELECT DISTINCT content.tmdbId FROM DiaryEntry entry JOIN entry.content content
            WHERE entry.user.id = :userId AND content.type = :type AND content.tmdbId IN :tmdbIds
            """)
    List<String> findWatchedContentIdsForWatchlist(@Param("userId") UUID userId,
                                                   @Param("type") ContentType type,
                                                   @Param("tmdbIds") Collection<String> tmdbIds);

    @Query("""
            SELECT DISTINCT content.seriesTmdbId FROM DiaryEntry entry JOIN entry.content content
            WHERE entry.user.id = :userId
              AND content.type = com.watchwise.watchwise_api.content.entity.ContentType.EPISODE
              AND content.seriesTmdbId IN :seriesTmdbIds
            """)
    List<String> findWatchedSeriesIdsForWatchlist(@Param("userId") UUID userId,
                                                  @Param("seriesTmdbIds") Collection<String> seriesTmdbIds);

    @Query("""
            SELECT d FROM DiaryEntry d JOIN FETCH d.content
            WHERE d.user.id = :userId
            AND d.content.id IN :contentIds
            """)
    List<DiaryEntry> findViewerStateEntriesByContentIdIn(
            @Param("userId") UUID userId, @Param("contentIds") Collection<UUID> contentIds);

    @Query("""
            SELECT DISTINCT c.seriesTmdbId AS seriesTmdbId,
                            c.seasonNumber AS seasonNumber,
                            c.episodeNumber AS episodeNumber
            FROM DiaryEntry d JOIN d.content c
            WHERE d.user.id = :userId
            AND c.type = com.watchwise.watchwise_api.content.entity.ContentType.EPISODE
            AND c.seriesTmdbId IN :seriesTmdbIds
            """)
    List<WatchedEpisodeCoordinateProjection> findWatchedEpisodeCoordinatesByUserIdAndSeriesTmdbIdIn(
            @Param("userId") UUID userId, @Param("seriesTmdbIds") Collection<String> seriesTmdbIds);

    @Query("""
            SELECT DISTINCT c.seriesTmdbId AS seriesTmdbId,
                            c.seasonNumber AS seasonNumber,
                            c.episodeNumber AS episodeNumber
            FROM DiaryEntry d JOIN d.content c
            WHERE d.user.id = :userId
            AND c.type = com.watchwise.watchwise_api.content.entity.ContentType.EPISODE
            AND c.seriesTmdbId = :seriesTmdbId
            AND c.seasonNumber = :seasonNumber
            """)
    List<WatchedEpisodeCoordinateProjection>
    findWatchedEpisodeCoordinatesByUserIdAndSeriesTmdbIdAndSeasonNumber(
            @Param("userId") UUID userId,
            @Param("seriesTmdbId") String seriesTmdbId,
            @Param("seasonNumber") Integer seasonNumber);

    interface WatchedEpisodeCoordinateProjection {
        String getSeriesTmdbId();
        Integer getSeasonNumber();
        Integer getEpisodeNumber();
    }

    record WatchedEpisodeCoordinateRow(
            String seriesTmdbId, Integer seasonNumber, Integer episodeNumber)
            implements WatchedEpisodeCoordinateProjection {

        @Override
        public String getSeriesTmdbId() {
            return seriesTmdbId;
        }

        @Override
        public Integer getSeasonNumber() {
            return seasonNumber;
        }

        @Override
        public Integer getEpisodeNumber() {
            return episodeNumber;
        }
    }

    @Query("""
            SELECT DISTINCT
                CASE WHEN d.content.type = com.watchwise.watchwise_api.content.entity.ContentType.MOVIE
                     THEN com.watchwise.watchwise_api.content.entity.ContentType.MOVIE
                     ELSE com.watchwise.watchwise_api.content.entity.ContentType.SERIES END AS type,
                CASE WHEN d.content.type = com.watchwise.watchwise_api.content.entity.ContentType.MOVIE
                     THEN d.content.tmdbId ELSE d.content.seriesTmdbId END AS tmdbId,
                CASE WHEN d.content.type = com.watchwise.watchwise_api.content.entity.ContentType.MOVIE
                     THEN NULL ELSE d.content.seriesTmdbId END AS seriesTmdbId
            FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND ((d.content.type = com.watchwise.watchwise_api.content.entity.ContentType.MOVIE
                  AND d.content.tmdbId IN :tmdbIds)
                 OR (d.content.type = com.watchwise.watchwise_api.content.entity.ContentType.EPISODE
                     AND d.content.seriesTmdbId IN :tmdbIds))
            """)
    List<PersonCreditMedia> findWatchedMediaForPersonCredits(
            @Param("userId") UUID userId, @Param("tmdbIds") Collection<String> tmdbIds);

    interface PersonCreditMedia {
        ContentType getType();
        String getTmdbId();
        String getSeriesTmdbId();
    }

    @Query("""
            SELECT DISTINCT new com.watchwise.watchwise_api.diaryentry.repository.WatchedEpisodeCoordinate(
                d.content.seriesTmdbId, d.content.seasonNumber, d.content.episodeNumber)
            FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.type = com.watchwise.watchwise_api.content.entity.ContentType.EPISODE
            AND d.content.seriesTmdbId IN :seriesTmdbIds
            """)
    Set<WatchedEpisodeCoordinate> findWatchedEpisodeCoordinates(
            @Param("userId") UUID userId, @Param("seriesTmdbIds") Collection<String> seriesTmdbIds);

    @Query("""
            SELECT de.content.episodeNumber AS episodeNumber, COUNT(de) AS count FROM DiaryEntry de
            WHERE de.user.id = :userId
            AND de.content.type = com.watchwise.watchwise_api.content.entity.ContentType.EPISODE
            AND de.content.seriesTmdbId = :seriesTmdbId
            AND de.content.seasonNumber = :seasonNumber
            GROUP BY de.content.episodeNumber
            """)
    List<EpisodeWatchCount> countEntriesByEpisodeNumberInSeason(
            @Param("userId") UUID userId,
            @Param("seriesTmdbId") String seriesTmdbId,
            @Param("seasonNumber") Integer seasonNumber);

    interface EpisodeWatchCount {
        Integer getEpisodeNumber();
        Long getCount();
    }

    @Query("""
            SELECT COALESCE(SUM(d.content.runtimeMinutes), 0) FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.type IN (com.watchwise.watchwise_api.content.entity.ContentType.MOVIE,
                                    com.watchwise.watchwise_api.content.entity.ContentType.EPISODE)
            """)
    long sumRuntimeMinutesByUserId(@Param("userId") UUID userId);

    @Query("""
            SELECT COUNT(d) FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.watchedInTheater = true
            """)
    long countByUserIdAndWatchedInTheaterTrue(@Param("userId") UUID userId);

    @Query("""
            SELECT COALESCE(SUM(d.content.runtimeMinutes), 0) FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.type IN (com.watchwise.watchwise_api.content.entity.ContentType.MOVIE,
                                    com.watchwise.watchwise_api.content.entity.ContentType.EPISODE)
            AND d.watchedDate BETWEEN :start AND :end
            """)
    long sumRuntimeMinutesByUserIdAndWatchedDateBetween(
            @Param("userId") UUID userId, @Param("start") LocalDate start, @Param("end") LocalDate end);

    interface GenreCount {
        String getGenre();
        Long getCount();
    }

    @Query(value = """
            WITH episode_entries AS (
                SELECT c.series_tmdb_id AS series_tmdb_id,
                       c.season_number AS season_number,
                       c.episode_number AS episode_number,
                       COALESCE(d.watched_date, d.created_at::date) AS effective_date
                FROM diary_entries d
                JOIN contents c ON c.id = d.content_id
                WHERE d.user_id = :userId
                AND c.type = 'EPISODE'
                AND c.season_number > 0
            ),
            series_agg AS (
                SELECT series_tmdb_id,
                       COUNT(DISTINCT (season_number, episode_number)) AS watched_episode_count,
                       MAX(season_number) AS max_season_number,
                       MAX(effective_date) AS last_watched_date
                FROM episode_entries
                GROUP BY series_tmdb_id
            ),
            max_episode AS (
                SELECT ee.series_tmdb_id AS series_tmdb_id,
                       MAX(ee.episode_number) AS max_episode_number
                FROM episode_entries ee
                JOIN series_agg sa ON sa.series_tmdb_id = ee.series_tmdb_id AND sa.max_season_number = ee.season_number
                GROUP BY ee.series_tmdb_id
            )
            SELECT sa.series_tmdb_id AS seriesTmdbId,
                   sa.watched_episode_count AS watchedEpisodeCount,
                   sa.max_season_number AS maxSeasonNumber,
                   me.max_episode_number AS maxEpisodeNumber,
                   sa.last_watched_date AS lastWatchedDate
            FROM series_agg sa
            JOIN max_episode me ON me.series_tmdb_id = sa.series_tmdb_id
            WHERE NOT EXISTS (
                SELECT 1
                FROM diary_completion_projections projection
                JOIN contents completed_series ON completed_series.id = projection.content_id
                JOIN user_series_history_states history
                  ON history.user_id = projection.user_id
                 AND history.series_tmdb_id = sa.series_tmdb_id
                JOIN users owner ON owner.id = projection.user_id
                JOIN calendar_schedule_completeness marker
                  ON marker.series_tmdb_id = sa.series_tmdb_id
                 AND marker.group_type = 'SERIES'
                 AND marker.season_number IS NULL
                 AND marker.region = owner.preferred_region
                 AND marker.language = owner.preferred_language
                 AND marker.scope_version = projection.schedule_version
                 AND marker.complete = TRUE
                WHERE projection.user_id = :userId
                  AND projection.content_type = 'SERIES'
                  AND completed_series.type = 'SERIES'
                  AND completed_series.tmdb_id = sa.series_tmdb_id
                  AND projection.history_revision = history.history_revision
                  AND history.computed_revision = history.history_revision
                  AND projection.schedule_version = history.schedule_version
                  AND projection.valid_until > CURRENT_TIMESTAMP
                  AND history.valid_until > CURRENT_TIMESTAMP
            )
            AND NOT EXISTS (
                SELECT 1 FROM dropped_entries de
                JOIN contents c3 ON c3.id = de.content_id
                WHERE de.user_id = :userId
                AND de.type = 'SERIES'
                AND c3.tmdb_id = sa.series_tmdb_id
            )
            ORDER BY sa.last_watched_date DESC
            """,
            countQuery = """
            WITH episode_entries AS (
                SELECT c.series_tmdb_id AS series_tmdb_id
                FROM diary_entries d
                JOIN contents c ON c.id = d.content_id
                WHERE d.user_id = :userId
                AND c.type = 'EPISODE'
                AND c.season_number > 0
            ),
            series_agg AS (
                SELECT series_tmdb_id
                FROM episode_entries
                GROUP BY series_tmdb_id
            )
            SELECT COUNT(*)
            FROM series_agg sa
            WHERE NOT EXISTS (
                SELECT 1
                FROM diary_completion_projections projection
                JOIN contents completed_series ON completed_series.id = projection.content_id
                JOIN user_series_history_states history
                  ON history.user_id = projection.user_id
                 AND history.series_tmdb_id = sa.series_tmdb_id
                JOIN users owner ON owner.id = projection.user_id
                JOIN calendar_schedule_completeness marker
                  ON marker.series_tmdb_id = sa.series_tmdb_id
                 AND marker.group_type = 'SERIES'
                 AND marker.season_number IS NULL
                 AND marker.region = owner.preferred_region
                 AND marker.language = owner.preferred_language
                 AND marker.scope_version = projection.schedule_version
                 AND marker.complete = TRUE
                WHERE projection.user_id = :userId
                  AND projection.content_type = 'SERIES'
                  AND completed_series.type = 'SERIES'
                  AND completed_series.tmdb_id = sa.series_tmdb_id
                  AND projection.history_revision = history.history_revision
                  AND history.computed_revision = history.history_revision
                  AND projection.schedule_version = history.schedule_version
                  AND projection.valid_until > CURRENT_TIMESTAMP
                  AND history.valid_until > CURRENT_TIMESTAMP
            )
            AND NOT EXISTS (
                SELECT 1 FROM dropped_entries de
                JOIN contents c3 ON c3.id = de.content_id
                WHERE de.user_id = :userId
                AND de.type = 'SERIES'
                AND c3.tmdb_id = sa.series_tmdb_id
            )
            """,
            nativeQuery = true)
    Page<SeriesInProgress> findSeriesInProgressByUserId(@Param("userId") UUID userId, Pageable pageable);

    @Query(value = """
            SELECT c.series_tmdb_id AS seriesTmdbId,
                   c.season_number AS seasonNumber,
                   COUNT(DISTINCT c.episode_number) AS watchedEpisodeCount
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId
            AND c.type = 'EPISODE'
            AND c.season_number > 0
            AND c.series_tmdb_id IN (:seriesTmdbIds)
            GROUP BY c.series_tmdb_id, c.season_number
            ORDER BY c.series_tmdb_id, c.season_number
            """, nativeQuery = true)
    List<SeasonProgressCount> findWatchedEpisodeCountsByUserIdAndSeriesTmdbIds(
            @Param("userId") UUID userId, @Param("seriesTmdbIds") Collection<String> seriesTmdbIds);

    @Query(value = """
            SELECT c.series_tmdb_id AS seriesTmdbId,
                   COUNT(DISTINCT (c.season_number, c.episode_number)) AS watchedEpisodeCount,
                   MAX(d.watched_date) AS lastWatchedDate
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId
            AND c.type = 'EPISODE'
            AND c.season_number > 0
            AND c.series_tmdb_id IS NOT NULL
            GROUP BY c.series_tmdb_id
            ORDER BY c.series_tmdb_id
            """, nativeQuery = true)
    List<EpisodeRatingsMapSeriesCount> findEpisodeSeriesCountsByUserId(@Param("userId") UUID userId);

    @Query(value = """
            WITH distinct_episode_coordinates AS (
                SELECT DISTINCT c.series_tmdb_id,
                                c.season_number,
                                c.episode_number,
                                c.runtime_minutes
                FROM diary_entries d
                JOIN contents c ON c.id = d.content_id
                WHERE d.user_id = :userId
                AND c.type = 'EPISODE'
                AND c.season_number > 0
                AND c.series_tmdb_id IN (:seriesTmdbIds)
            )
            SELECT series_tmdb_id AS seriesTmdbId,
                   season_number AS seasonNumber,
                   COUNT(*) AS watchedEpisodeCount,
                   CASE WHEN COUNT(runtime_minutes) = COUNT(*)
                        THEN COALESCE(SUM(runtime_minutes), 0)
                        ELSE NULL END AS watchedRuntimeMinutes,
                   COUNT(runtime_minutes) = COUNT(*) AS watchedRuntimeComplete
            FROM distinct_episode_coordinates
            GROUP BY series_tmdb_id, season_number
            ORDER BY series_tmdb_id, season_number
            """, nativeQuery = true)
    List<SeasonProgress> findWatchedEpisodeProgressByUserIdAndSeriesTmdbIds(
            @Param("userId") UUID userId, @Param("seriesTmdbIds") Collection<String> seriesTmdbIds);

    @Query(value = """
            SELECT c.season_number AS seasonNumber,
                   MAX(COALESCE(d.watched_date, d.created_at::date)) AS lastWatchedDate
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId
              AND c.type = 'EPISODE'
              AND c.season_number > 0
              AND c.series_tmdb_id = :seriesTmdbId
            GROUP BY c.season_number
            """, nativeQuery = true)
    List<SeasonViewerHistoryDate> findSeasonViewerHistoryDates(
            @Param("userId") UUID userId, @Param("seriesTmdbId") String seriesTmdbId);

    interface SeriesInProgress {
        String getSeriesTmdbId();
        Long getWatchedEpisodeCount();
        Integer getMaxSeasonNumber();
        Integer getMaxEpisodeNumber();
        LocalDate getLastWatchedDate();
    }

    interface SeriesEpisodeCount {
        String getSeriesTmdbId();
        Long getWatchedEpisodeCount();
    }

    interface EpisodeRatingsMapSeriesCount {
        String getSeriesTmdbId();
        Long getWatchedEpisodeCount();
        LocalDate getLastWatchedDate();
    }

    @Query(value = """
            WITH watched_coordinates AS (
                SELECT DISTINCT c.series_tmdb_id, c.season_number, c.episode_number
                FROM diary_entries d
                JOIN contents c ON c.id = d.content_id
                WHERE d.user_id = :userId
                  AND c.type = 'EPISODE'
                  AND c.season_number > 0
                  AND c.series_tmdb_id IN :seriesTmdbIds
            )
            SELECT series_tmdb_id AS \"seriesTmdbId\", COUNT(*) AS \"watchedEpisodeCount\"
            FROM watched_coordinates
            GROUP BY series_tmdb_id
            """, nativeQuery = true)
    List<SeriesEpisodeCount> findEpisodeSeriesCountsByUserIdAndSeriesTmdbIdIn(
            @Param("userId") UUID userId, @Param("seriesTmdbIds") Collection<String> seriesTmdbIds);

    interface SeasonProgressCount {
        String getSeriesTmdbId();
        Integer getSeasonNumber();
        Long getWatchedEpisodeCount();
    }

    interface SeasonProgress {
        String getSeriesTmdbId();
        Integer getSeasonNumber();
        Long getWatchedEpisodeCount();
        Long getWatchedRuntimeMinutes();

        default Boolean getWatchedRuntimeComplete() {
            return true;
        }
    }

    interface SeasonViewerHistoryDate {
        Integer getSeasonNumber();

        LocalDate getLastWatchedDate();
    }

    interface HomeWatchAggregate {
        Long getTotalMinutesWatchedMovies();
        Long getTotalMinutesWatchedEpisodes();
        Long getTotalMoviesWatched();
        Long getTotalDistinctMoviesWatched();
        Long getTotalEpisodesWatched();
        Long getDistinctSeriesWatched();
    }

    @Query(value = """
            WITH watched_series AS (
                SELECT CASE WHEN c.type = 'SERIES' THEN c.tmdb_id ELSE c.series_tmdb_id END AS series_tmdb_id
                FROM diary_entries history
                JOIN contents c ON c.id = history.content_id
                WHERE history.user_id = :userId
                  AND c.type IN ('SERIES', 'SEASON', 'EPISODE')
                UNION
                SELECT CASE WHEN c.type = 'SERIES' THEN c.tmdb_id ELSE c.series_tmdb_id END AS series_tmdb_id
                FROM diary_completion_projections p
                JOIN contents c ON c.id = p.content_id
                WHERE p.user_id = :userId
            )
            SELECT
                COALESCE(SUM(CASE WHEN c.type = 'MOVIE' THEN COALESCE(c.runtime_minutes, 0) ELSE 0 END), 0)
                    AS "totalMinutesWatchedMovies",
                COALESCE(SUM(CASE WHEN c.type = 'EPISODE' THEN COALESCE(c.runtime_minutes, 0) ELSE 0 END), 0)
                    AS "totalMinutesWatchedEpisodes",
                COUNT(CASE WHEN c.type = 'MOVIE' THEN 1 END) AS "totalMoviesWatched",
                COUNT(DISTINCT CASE WHEN c.type = 'MOVIE' THEN c.tmdb_id END) AS "totalDistinctMoviesWatched",
                COUNT(CASE WHEN c.type = 'EPISODE' THEN 1 END) AS "totalEpisodesWatched",
                (SELECT COUNT(*) FROM watched_series) AS "distinctSeriesWatched"
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId
            """, nativeQuery = true)
    HomeWatchAggregate findHomeWatchAggregate(@Param("userId") UUID userId);

    @Query("""
            SELECT COALESCE(SUM(d.content.runtimeMinutes), 0) FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.type = :contentType
            """)
    long sumRuntimeMinutesByUserIdAndContentType(@Param("userId") UUID userId, @Param("contentType") ContentType contentType);

    @Query("""
            SELECT COALESCE(SUM(d.content.runtimeMinutes), 0) FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.type = :contentType
            AND d.watchedDate BETWEEN :start AND :end
            """)
    long sumRuntimeMinutesByUserIdAndContentTypeAndWatchedDateBetween(
            @Param("userId") UUID userId, @Param("contentType") ContentType contentType,
            @Param("start") LocalDate start, @Param("end") LocalDate end);

    @Query(value = """
            WITH watched_series AS (
                SELECT CASE WHEN c.type = 'SERIES' THEN c.tmdb_id ELSE c.series_tmdb_id END AS series_tmdb_id
                FROM diary_entries d
                JOIN contents c ON c.id = d.content_id
                WHERE d.user_id = :userId
                  AND c.type IN ('EPISODE', 'SEASON', 'SERIES')
                UNION
                SELECT CASE WHEN c.type = 'SERIES' THEN c.tmdb_id ELSE c.series_tmdb_id END AS series_tmdb_id
                FROM diary_completion_projections p
                JOIN contents c ON c.id = p.content_id
                WHERE p.user_id = :userId
            )
            SELECT genre AS genre, COUNT(DISTINCT series.tmdb_id) AS count
            FROM watched_series watched
            JOIN contents series ON series.tmdb_id = watched.series_tmdb_id AND series.type = 'SERIES'
            CROSS JOIN LATERAL unnest(series.genres) AS genre
            GROUP BY genre
            ORDER BY count DESC, genre ASC
            """, nativeQuery = true)
    List<GenreCount> countDistinctTitlesByGenreAndUserIdForSeries(@Param("userId") UUID userId);

    @Query("""
            SELECT d.score AS score, COUNT(d) AS count FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.type = :contentType
            AND d.score IS NOT NULL
            GROUP BY d.score
            """)
    List<ScoreCount> countByUserIdAndContentTypeGroupByScore(@Param("userId") UUID userId, @Param("contentType") ContentType contentType);

    interface ScoreCount {
        Integer getScore();
        Long getCount();
    }

    @Query("""
            SELECT d FROM DiaryEntry d JOIN FETCH d.content
            WHERE d.user.id = :userId
            AND d.content.type = :contentType
            ORDER BY d.createdAt DESC
            """)
    List<DiaryEntry> findTopByUserIdAndContentTypeOrderByCreatedAtDesc(
            @Param("userId") UUID userId, @Param("contentType") ContentType contentType, Pageable pageable);

    @Query(value = """
            SELECT d.id
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId
              AND c.type IN (:contentTypes)
            ORDER BY COALESCE(d.watched_at, d.watched_date::timestamp AT TIME ZONE 'UTC', d.created_at) DESC,
                     d.created_at DESC,
                     d.id DESC
            """, nativeQuery = true)
    List<UUID> findRecentHomeEntryIds(
            @Param("userId") UUID userId,
            @Param("contentTypes") Collection<String> contentTypes,
            Pageable pageable);

    @Query("""
            SELECT d FROM DiaryEntry d JOIN FETCH d.content
            WHERE d.id IN :entryIds
            """)
    List<DiaryEntry> findHomeEntriesWithContentByIdIn(@Param("entryIds") Collection<UUID> entryIds);

    default List<DiaryEntry> findRecentHomeEntries(
            UUID userId, Collection<String> contentTypes, Pageable pageable) {
        List<UUID> entryIds = findRecentHomeEntryIds(userId, contentTypes, pageable);
        if (entryIds.isEmpty()) {
            return List.of();
        }

        Map<UUID, DiaryEntry> entriesById = findHomeEntriesWithContentByIdIn(entryIds).stream()
                .collect(Collectors.toMap(DiaryEntry::getId, entry -> entry));
        return entryIds.stream()
                .map(entriesById::get)
                .filter(Objects::nonNull)
                .toList();
    }

    // --- Month/Year in Review + All Time Stats aggregations ---

    @Query("""
            SELECT MIN(d.watchedDate) FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.type IN (com.watchwise.watchwise_api.content.entity.ContentType.MOVIE,
                                    com.watchwise.watchwise_api.content.entity.ContentType.EPISODE)
            """)
    Optional<LocalDate> findMinWatchedDateByUserId(@Param("userId") UUID userId);

    @Query("""
            SELECT d FROM DiaryEntry d JOIN FETCH d.content
            WHERE d.user.id = :userId
            AND d.content.type = :contentType
            AND d.watchedDate BETWEEN :start AND :end
            ORDER BY d.watchedDate DESC, d.createdAt DESC
            """)
    List<DiaryEntry> findByUserIdAndContentTypeAndWatchedDateBetweenOrderByWatchedDateDesc(
            @Param("userId") UUID userId, @Param("contentType") ContentType contentType,
            @Param("start") LocalDate start, @Param("end") LocalDate end, Pageable pageable);

    @Query("""
            SELECT d FROM DiaryEntry d JOIN FETCH d.content
            WHERE d.user.id = :userId
            AND d.content.type = :contentType
            AND d.watchedDate BETWEEN :start AND :end
            ORDER BY d.watchedDate ASC, d.createdAt ASC
            """)
    List<DiaryEntry> findEarliestWatchedEntriesByUserIdAndContentTypeAndWatchedDateBetween(
            @Param("userId") UUID userId, @Param("contentType") ContentType contentType,
            @Param("start") LocalDate start, @Param("end") LocalDate end, Pageable pageable);

    @Query("""
            SELECT d FROM DiaryEntry d JOIN FETCH d.content
            WHERE d.user.id = :userId
            AND d.content.type = :contentType
            AND d.watchedDate BETWEEN :start AND :end
            ORDER BY d.watchedDate DESC, d.createdAt DESC
            """)
    List<DiaryEntry> findLatestWatchedEntriesByUserIdAndContentTypeAndWatchedDateBetween(
            @Param("userId") UUID userId, @Param("contentType") ContentType contentType,
            @Param("start") LocalDate start, @Param("end") LocalDate end, Pageable pageable);

    @Query("""
            SELECT COUNT(d) FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.type = :contentType
            AND d.watchedDate BETWEEN :start AND :end
            """)
    long countByUserIdAndContentTypeAndWatchedDateBetween(
            @Param("userId") UUID userId, @Param("contentType") ContentType contentType,
            @Param("start") LocalDate start, @Param("end") LocalDate end);

    @Query("""
            SELECT COUNT(d) FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.type = :contentType
            """)
    long countByUserIdAndContentType(@Param("userId") UUID userId, @Param("contentType") ContentType contentType);

    @Query("""
            SELECT COUNT(DISTINCT d.content.tmdbId) FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.type = com.watchwise.watchwise_api.content.entity.ContentType.MOVIE
            """)
    long countDistinctMoviesByUserId(@Param("userId") UUID userId);

    @Query("""
            SELECT MIN(d.watchedDate) FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.type = :contentType
            AND d.watchedDate BETWEEN :start AND :end
            """)
    Optional<LocalDate> findMinWatchedDateByUserIdAndContentTypeAndWatchedDateBetween(
            @Param("userId") UUID userId, @Param("contentType") ContentType contentType,
            @Param("start") LocalDate start, @Param("end") LocalDate end);

    @Query("""
            SELECT MAX(d.watchedDate) FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.type = :contentType
            AND d.watchedDate BETWEEN :start AND :end
            """)
    Optional<LocalDate> findMaxWatchedDateByUserIdAndContentTypeAndWatchedDateBetween(
            @Param("userId") UUID userId, @Param("contentType") ContentType contentType,
            @Param("start") LocalDate start, @Param("end") LocalDate end);

    @Query("""
            SELECT d.watchedDate AS watchedDate, COALESCE(SUM(d.content.runtimeMinutes), 0) AS minutes FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.type = :contentType
            AND d.watchedDate BETWEEN :start AND :end
            GROUP BY d.watchedDate
            ORDER BY d.watchedDate
            """)
    List<DailyMinutes> sumRuntimeMinutesByUserIdAndContentTypeGroupByWatchedDateBetween(
            @Param("userId") UUID userId, @Param("contentType") ContentType contentType,
            @Param("start") LocalDate start, @Param("end") LocalDate end);

    interface DailyMinutes {
        LocalDate getWatchedDate();
        Long getMinutes();
    }

    @Query(value = """
            SELECT EXTRACT(ISODOW FROM d.watched_date)::int AS dayOfWeek, COUNT(d.id) AS count
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId
            AND c.type = 'MOVIE'
            AND d.watched_date BETWEEN :start AND :end
            GROUP BY dayOfWeek
            ORDER BY dayOfWeek
            """, nativeQuery = true)
    List<DayOfWeekCount> countByUserIdAndWatchedDateBetweenGroupByDayOfWeekForMovies(
            @Param("userId") UUID userId, @Param("start") LocalDate start, @Param("end") LocalDate end);

    @Query(value = """
            SELECT EXTRACT(ISODOW FROM d.watched_date)::int AS dayOfWeek, COUNT(d.id) AS count
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId
            AND c.type = 'EPISODE'
            AND d.watched_date BETWEEN :start AND :end
            GROUP BY dayOfWeek
            ORDER BY dayOfWeek
            """, nativeQuery = true)
    List<DayOfWeekCount> countByUserIdAndWatchedDateBetweenGroupByDayOfWeekForEpisodes(
            @Param("userId") UUID userId, @Param("start") LocalDate start, @Param("end") LocalDate end);

    interface DayOfWeekCount {
        Integer getDayOfWeek();
        Long getCount();
    }

    @Query(value = """
            SELECT EXTRACT(MONTH FROM d.watched_date)::int AS month, COUNT(d.id) AS count
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId
            AND c.type = 'MOVIE'
            AND d.watched_date BETWEEN :start AND :end
            GROUP BY month
            ORDER BY month
            """, nativeQuery = true)
    List<MonthCount> countByUserIdAndWatchedDateBetweenGroupByMonthForMovies(
            @Param("userId") UUID userId, @Param("start") LocalDate start, @Param("end") LocalDate end);

    @Query(value = """
            SELECT EXTRACT(MONTH FROM d.watched_date)::int AS month, COUNT(d.id) AS count
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId
            AND c.type = 'EPISODE'
            AND d.watched_date BETWEEN :start AND :end
            GROUP BY month
            ORDER BY month
            """, nativeQuery = true)
    List<MonthCount> countByUserIdAndWatchedDateBetweenGroupByMonthForEpisodes(
            @Param("userId") UUID userId, @Param("start") LocalDate start, @Param("end") LocalDate end);

    interface MonthCount {
        Integer getMonth();
        Long getCount();
    }

    @Query(value = """
            SELECT EXTRACT(YEAR FROM d.watched_date)::int AS year, COUNT(d.id) AS count
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId
            AND c.type = 'MOVIE'
            GROUP BY year
            ORDER BY year
            """, nativeQuery = true)
    List<YearCount> countByUserIdGroupByYearForMovies(@Param("userId") UUID userId);

    @Query(value = """
            SELECT EXTRACT(YEAR FROM d.watched_date)::int AS year, COUNT(d.id) AS count
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId
            AND c.type = 'EPISODE'
            GROUP BY year
            ORDER BY year
            """, nativeQuery = true)
    List<YearCount> countByUserIdGroupByYearForEpisodes(@Param("userId") UUID userId);

    interface YearCount {
        Integer getYear();
        Long getCount();
    }

    @Query("""
            SELECT d.score AS score, COUNT(d) AS count FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.type = :contentType
            AND d.watchedDate BETWEEN :start AND :end
            AND d.score IS NOT NULL
            GROUP BY d.score
            """)
    List<ScoreCount> countByUserIdAndContentTypeAndWatchedDateBetweenGroupByScore(
            @Param("userId") UUID userId, @Param("contentType") ContentType contentType,
            @Param("start") LocalDate start, @Param("end") LocalDate end);

    @Query(value = """
            SELECT genre AS genre, COUNT(d.id) AS count
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            CROSS JOIN LATERAL unnest(c.genres) AS genre
            WHERE d.user_id = :userId
            AND c.type = 'MOVIE'
            AND d.watched_date BETWEEN :start AND :end
            GROUP BY genre
            ORDER BY count DESC
            """, nativeQuery = true)
    List<GenreCount> countEntriesByGenreAndUserIdForMoviesAndWatchedDateBetween(
            @Param("userId") UUID userId, @Param("start") LocalDate start, @Param("end") LocalDate end);

    @Query(value = """
            SELECT genre AS genre, COUNT(d.id) AS count
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            CROSS JOIN LATERAL unnest(c.genres) AS genre
            WHERE d.user_id = :userId
            AND c.type = 'MOVIE'
            GROUP BY genre
            ORDER BY count DESC
            """, nativeQuery = true)
    List<GenreCount> countEntriesByGenreAndUserIdForMovies(@Param("userId") UUID userId);

    @Query(value = """
            WITH watched_series AS (
                SELECT CASE WHEN c.type = 'SERIES' THEN c.tmdb_id ELSE c.series_tmdb_id END AS series_tmdb_id
                FROM diary_entries d
                JOIN contents c ON c.id = d.content_id
                WHERE d.user_id = :userId
                  AND c.type IN ('EPISODE', 'SEASON', 'SERIES')
                  AND d.watched_date BETWEEN :start AND :end
                UNION
                SELECT CASE WHEN c.type = 'SERIES' THEN c.tmdb_id ELSE c.series_tmdb_id END AS series_tmdb_id
                FROM diary_completion_projections p
                JOIN contents c ON c.id = p.content_id
                WHERE p.user_id = :userId
                  AND p.completed_on BETWEEN :start AND :end
            )
            SELECT genre AS genre, COUNT(DISTINCT series.tmdb_id) AS count
            FROM watched_series watched
            JOIN contents series ON series.tmdb_id = watched.series_tmdb_id AND series.type = 'SERIES'
            CROSS JOIN LATERAL unnest(series.genres) AS genre
            GROUP BY genre
            ORDER BY count DESC, genre ASC
            """, nativeQuery = true)
    List<GenreCount> countDistinctTitlesByGenreAndUserIdForSeriesAndWatchedDateBetween(
            @Param("userId") UUID userId, @Param("start") LocalDate start, @Param("end") LocalDate end);

    @Query(value = """
            SELECT genre AS genre, COUNT(d.id) AS count
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            JOIN contents sc ON sc.tmdb_id = c.series_tmdb_id AND sc.type = 'SERIES'
            CROSS JOIN LATERAL unnest(sc.genres) AS genre
            WHERE d.user_id = :userId
            AND c.type = 'EPISODE'
            AND d.watched_date BETWEEN :start AND :end
            GROUP BY genre
            ORDER BY count DESC
            """, nativeQuery = true)
    List<GenreCount> countEpisodeEntriesByGenreAndUserIdForSeriesAndWatchedDateBetween(
            @Param("userId") UUID userId, @Param("start") LocalDate start, @Param("end") LocalDate end);

    @Query("""
            SELECT d FROM DiaryEntry d JOIN FETCH d.content
            WHERE d.user.id = :userId
            AND d.content.type = :contentType
            AND d.watchedDate BETWEEN :start AND :end
            AND d.score IS NOT NULL
            ORDER BY d.score DESC, d.watchedDate DESC
            """)
    List<DiaryEntry> findTopRatedByUserIdAndContentTypeAndWatchedDateBetween(
            @Param("userId") UUID userId, @Param("contentType") ContentType contentType,
            @Param("start") LocalDate start, @Param("end") LocalDate end, Pageable pageable);

    @Query("""
            SELECT d FROM DiaryEntry d JOIN FETCH d.content
            WHERE d.user.id = :userId
            AND d.content.type = :contentType
            AND d.watchedDate BETWEEN :start AND :end
            AND d.score IS NOT NULL
            ORDER BY d.score ASC, d.watchedDate DESC
            """)
    List<DiaryEntry> findBottomRatedByUserIdAndContentTypeAndWatchedDateBetween(
            @Param("userId") UUID userId, @Param("contentType") ContentType contentType,
            @Param("start") LocalDate start, @Param("end") LocalDate end, Pageable pageable);

    @Query("""
            SELECT d FROM DiaryEntry d JOIN FETCH d.content
            WHERE d.user.id = :userId
            AND d.content.type IN (com.watchwise.watchwise_api.content.entity.ContentType.MOVIE,
                                    com.watchwise.watchwise_api.content.entity.ContentType.SERIES)
            AND d.score IS NOT NULL
            ORDER BY d.score DESC, d.watchedDate DESC
            """)
    List<DiaryEntry> findTopRatedByUserId(@Param("userId") UUID userId, Pageable pageable);

    @Query("""
            SELECT d FROM DiaryEntry d JOIN FETCH d.content
            WHERE d.user.id = :userId
            AND d.content.type IN (com.watchwise.watchwise_api.content.entity.ContentType.MOVIE,
                                    com.watchwise.watchwise_api.content.entity.ContentType.SERIES)
            AND d.score IS NOT NULL
            ORDER BY d.score ASC, d.watchedDate DESC
            """)
    List<DiaryEntry> findBottomRatedByUserId(@Param("userId") UUID userId, Pageable pageable);

    @Query(value = """
            SELECT c.series_tmdb_id AS seriesTmdbId,
                   sc.id AS contentId,
                   COALESCE(SUM(c.runtime_minutes), 0) AS totalMinutes
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            LEFT JOIN contents sc ON sc.tmdb_id = c.series_tmdb_id AND sc.type = 'SERIES'
            WHERE d.user_id = :userId
            AND c.type = 'EPISODE'
            AND d.watched_date BETWEEN :start AND :end
            GROUP BY c.series_tmdb_id, sc.id
            ORDER BY totalMinutes DESC
            """, nativeQuery = true)
    List<SeriesRuntime> sumRuntimeMinutesByUserIdGroupBySeriesTmdbIdAndWatchedDateBetween(
            @Param("userId") UUID userId, @Param("start") LocalDate start, @Param("end") LocalDate end, Pageable pageable);

    interface SeriesRuntime {
        UUID getContentId();
        String getSeriesTmdbId();
        Long getTotalMinutes();
    }

    @Query(value = """
            SELECT DISTINCT c.*
            FROM contents c
            JOIN diary_entries d ON d.content_id = c.id
            WHERE d.user_id = :userId
            AND c.type = 'MOVIE'
            AND d.watched_date BETWEEN :start AND :end
            ORDER BY c.runtime_minutes DESC NULLS LAST
            """, nativeQuery = true)
    List<Content> findDistinctMovieContentByUserIdAndWatchedDateBetweenOrderByRuntimeDesc(
            @Param("userId") UUID userId, @Param("start") LocalDate start, @Param("end") LocalDate end, Pageable pageable);

    @Query(value = """
            SELECT c.id AS contentId, COUNT(d.id) AS count
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId
            AND c.type IN ('MOVIE', 'SERIES')
            GROUP BY c.id
            ORDER BY count DESC
            """, nativeQuery = true)
    List<ContentWatchCount> countDiaryEntriesGroupByContentId(@Param("userId") UUID userId, Pageable pageable);

    interface ContentWatchCount {
        UUID getContentId();
        Long getCount();
    }

    @Query(value = """
            SELECT ((CASE WHEN c.type = 'MOVIE' THEN c.release_year ELSE sc.release_year END) / 10) * 10 AS decade,
                   COUNT(DISTINCT CASE WHEN c.type = 'MOVIE' THEN c.id::text ELSE c.series_tmdb_id END) AS count
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            LEFT JOIN contents sc ON c.type = 'EPISODE' AND sc.tmdb_id = c.series_tmdb_id AND sc.type = 'SERIES'
            WHERE d.user_id = :userId
            AND c.type IN ('MOVIE', 'EPISODE')
            AND (CASE WHEN c.type = 'MOVIE' THEN c.release_year ELSE sc.release_year END) IS NOT NULL
            GROUP BY decade
            ORDER BY decade
            """, nativeQuery = true)
    List<DecadeCount> countDistinctTitlesByDecadeAndUserId(@Param("userId") UUID userId);

    interface DecadeCount {
        Integer getDecade();
        Long getCount();
    }

    @Query(value = """
            SELECT country AS country,
                   COUNT(DISTINCT CASE WHEN c.type = 'MOVIE' THEN c.id::text ELSE c.series_tmdb_id END) AS count
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            LEFT JOIN contents sc ON c.type = 'EPISODE' AND sc.tmdb_id = c.series_tmdb_id AND sc.type = 'SERIES'
            CROSS JOIN LATERAL unnest(CASE WHEN c.type = 'MOVIE' THEN c.countries ELSE sc.countries END) AS country
            WHERE d.user_id = :userId
            AND c.type IN ('MOVIE', 'EPISODE')
            GROUP BY country
            ORDER BY count DESC
            """, nativeQuery = true)
    List<CountryCount> countDistinctTitlesByCountryAndUserId(@Param("userId") UUID userId);

    interface CountryCount {
        String getCountry();
        Long getCount();
    }

    @Query("""
            SELECT d FROM DiaryEntry d JOIN FETCH d.content
            WHERE d.user.id = :userId
            AND d.content.type = com.watchwise.watchwise_api.content.entity.ContentType.EPISODE
            AND d.content.seriesTmdbId = :seriesTmdbId
            """)
    List<DiaryEntry> findEpisodeEntriesBySeriesForUser(
            @Param("userId") UUID userId, @Param("seriesTmdbId") String seriesTmdbId);

    @Query("""
            SELECT de FROM DiaryEntry de JOIN FETCH de.content
            WHERE de.user.id = :userId
            AND de.content.type = com.watchwise.watchwise_api.content.entity.ContentType.EPISODE
            AND de.content.seriesTmdbId = :seriesTmdbId
            AND de.content.seasonNumber = :seasonNumber
            """)
    List<DiaryEntry> findEpisodeEntriesByUserIdAndSeriesTmdbIdAndSeasonNumber(
            @Param("userId") UUID userId, @Param("seriesTmdbId") String seriesTmdbId,
            @Param("seasonNumber") Integer seasonNumber);

    // --- List item sort by episode average rating (GET /lists/{listId}?sortBy=episodeAvgRating) ---

    @Query("""
            SELECT d FROM DiaryEntry d JOIN FETCH d.content
            WHERE d.user.id = :userId
            AND d.content.type = com.watchwise.watchwise_api.content.entity.ContentType.EPISODE
            AND d.content.seriesTmdbId IN :seriesTmdbIds
            AND d.score IS NOT NULL
            """)
    List<DiaryEntry> findScoredEpisodeEntriesByUserIdAndSeriesTmdbIdIn(
            @Param("userId") UUID userId, @Param("seriesTmdbIds") Collection<String> seriesTmdbIds);

    @Query("""
            SELECT d.content.seriesTmdbId AS seriesTmdbId,
                   d.content.seasonNumber AS seasonNumber,
                   d.content.episodeNumber AS episodeNumber,
                   SUM(d.score) AS scoreSum,
                   COUNT(d.score) AS scoreCount
            FROM DiaryEntry d
            WHERE d.content.type = com.watchwise.watchwise_api.content.entity.ContentType.EPISODE
            AND d.content.seriesTmdbId IN :seriesTmdbIds
            AND d.score IS NOT NULL
            AND d.user.isProfilePublic = true
            GROUP BY d.content.seriesTmdbId, d.content.seasonNumber, d.content.episodeNumber
            """)
    List<PublicEpisodeRatingAggregate> findPublicEpisodeRatingAggregatesBySeriesTmdbIdIn(
            @Param("seriesTmdbIds") Collection<String> seriesTmdbIds);

    interface PublicEpisodeRatingAggregate {
        String getSeriesTmdbId();
        Integer getSeasonNumber();
        Integer getEpisodeNumber();
        Long getScoreSum();
        Long getScoreCount();
    }

    @Query(value = """
            WITH ranked AS (
                SELECT c.series_tmdb_id,
                       c.season_number,
                       c.episode_number,
                       d.score,
                       ROW_NUMBER() OVER (
                           PARTITION BY d.user_id,
                                        c.series_tmdb_id,
                                        c.season_number,
                                        c.episode_number
                           ORDER BY d.watch_number DESC,
                                    d.created_at DESC,
                                    d.id DESC
                       ) AS row_number
                FROM diary_entries d
                JOIN contents c ON c.id = d.content_id
                JOIN users u ON u.id = d.user_id
                WHERE c.type = 'EPISODE'
                  AND c.season_number > 0
                  AND d.score IS NOT NULL
                  AND u.is_profile_public = true
                  AND c.series_tmdb_id = :seriesTmdbId
            )
            SELECT series_tmdb_id AS seriesTmdbId,
                   season_number AS seasonNumber,
                   episode_number AS episodeNumber,
                   SUM(score) AS scoreSum,
                   COUNT(score) AS scoreCount
            FROM ranked
            WHERE row_number = 1
            GROUP BY series_tmdb_id, season_number, episode_number
            ORDER BY season_number, episode_number
            """, nativeQuery = true)
    List<LatestPublicEpisodeRatingAggregate> findLatestPublicEpisodeRatingAggregatesBySeriesTmdbId(
            @Param("seriesTmdbId") String seriesTmdbId);

    interface LatestPublicEpisodeRatingAggregate {
        String getSeriesTmdbId();
        Integer getSeasonNumber();
        Integer getEpisodeNumber();
        Long getScoreSum();
        Long getScoreCount();
    }

    @Query(value = """
            WITH ranked AS (
                SELECT c.season_number,
                       c.episode_number,
                       d.score,
                       ROW_NUMBER() OVER (
                           PARTITION BY c.season_number, c.episode_number
                           ORDER BY d.watch_number DESC,
                                    d.created_at DESC,
                                    d.id DESC
                       ) AS row_number
                FROM diary_entries d
                JOIN contents c ON c.id = d.content_id
                WHERE d.user_id = :userId
                  AND c.type = 'EPISODE'
                  AND c.series_tmdb_id = :seriesTmdbId
                  AND c.season_number > 0
                  AND d.score IS NOT NULL
            )
            SELECT season_number AS seasonNumber,
                   episode_number AS episodeNumber,
                   score
            FROM ranked
            WHERE row_number = 1
            ORDER BY season_number, episode_number
            """, nativeQuery = true)
    List<LatestUserEpisodeScore> findLatestUserEpisodeScoresByUserIdAndSeriesTmdbId(
            @Param("userId") UUID userId,
            @Param("seriesTmdbId") String seriesTmdbId);

    interface LatestUserEpisodeScore {
        Integer getSeasonNumber();
        Integer getEpisodeNumber();
        Integer getScore();
    }

    // --- Delete all diary entries for a series, every watchNumber (DELETE /diary/series/{seriesTmdbId}) ---
    // Episode side reuses findEpisodeEntriesBySeriesForUser above (same filter, already unscoped by watchNumber).

    @Query("""
            SELECT de FROM DiaryEntry de
            WHERE de.user.id = :userId
            AND de.content.type = com.watchwise.watchwise_api.content.entity.ContentType.SEASON
            AND de.content.seriesTmdbId = :seriesTmdbId
            """)
    List<DiaryEntry> findAllSeasonEntriesInSeries(
            @Param("userId") UUID userId, @Param("seriesTmdbId") String seriesTmdbId);

    @Query("""
            SELECT de FROM DiaryEntry de
            WHERE de.user.id = :userId
            AND de.content.type = com.watchwise.watchwise_api.content.entity.ContentType.SERIES
            AND de.content.tmdbId = :seriesTmdbId
            """)
    List<DiaryEntry> findAllSeriesEntriesInSeries(
            @Param("userId") UUID userId, @Param("seriesTmdbId") String seriesTmdbId);

    // --- Content stats (aggregated across all users, GET /contents/{contentId}/stats) ---

    @Query("""
            SELECT d.content.id AS contentId, AVG(d.score) AS averageScore, COUNT(d) AS playsCount,
                   SUM(CASE WHEN d.comment IS NOT NULL THEN 1L ELSE 0L END) AS reviewsCount
            FROM DiaryEntry d
            WHERE d.content.id IN :contentIds
            AND d.user.isProfilePublic = true
            GROUP BY d.content.id
            """)
    List<ContentStats> findContentStatsByContentIdIn(@Param("contentIds") Collection<UUID> contentIds);

    interface ContentStats {
        UUID getContentId();
        Double getAverageScore();
        long getPlaysCount();
        long getReviewsCount();
    }

    @Query("""
            SELECT d.score AS score, COUNT(d) AS count
            FROM DiaryEntry d
            WHERE d.content.id = :contentId
            AND d.user.isProfilePublic = true
            AND d.score IS NOT NULL
            GROUP BY d.score
            ORDER BY d.score
            """)
    List<PublicScoreDistribution> findPublicScoreDistributionByContentId(@Param("contentId") UUID contentId);

    interface PublicScoreDistribution {
        Integer getScore();
        long getCount();
    }

    // --- Reviews scoped by Content, across all users (GET /contents/{contentId}/reviews) ---

    @Query("""
            SELECT d FROM DiaryEntry d JOIN FETCH d.content JOIN FETCH d.user u
            WHERE d.content.id = :contentId
            AND d.comment IS NOT NULL
            AND (u.isProfilePublic = true
                 OR u.id = :viewerId
                 OR EXISTS (
                     SELECT 1 FROM Follower f
                     WHERE f.follower.id = :viewerId AND f.followed.id = u.id
                     AND f.status = com.watchwise.watchwise_api.follower.entity.FollowStatus.ACCEPTED
                 ))
            AND NOT EXISTS (SELECT b.id FROM UserBlock b WHERE
                            (b.blocker.id = :viewerId AND b.blocked.id = u.id)
                            OR (b.blocker.id = u.id AND b.blocked.id = :viewerId))
            ORDER BY d.createdAt DESC, d.id DESC
            """)
    Page<DiaryEntry> findReviewsByContentId(
            @Param("contentId") UUID contentId, @Param("viewerId") UUID viewerId, Pageable pageable);

    // --- Home summary (GET /users/{userId}/summary/home) ---

    @Query("""
            SELECT d.watchedDate AS watchedDate, COUNT(d) AS count FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND d.content.type IN (com.watchwise.watchwise_api.content.entity.ContentType.MOVIE,
                                    com.watchwise.watchwise_api.content.entity.ContentType.EPISODE)
            AND d.watchedDate BETWEEN :start AND :end
            GROUP BY d.watchedDate
            ORDER BY d.watchedDate
            """)
    List<DailyWatchCount> countByUserIdAndWatchedDateBetween(
            @Param("userId") UUID userId, @Param("start") LocalDate start, @Param("end") LocalDate end);

    interface DailyWatchCount {
        LocalDate getWatchedDate();
        long getCount();
    }

    // --- Content tracking job (daily TMDB change detection) ---

    @Query(value = """
            SELECT DISTINCT episode_content.series_tmdb_id
            FROM diary_entries episode_entry
            JOIN contents episode_content ON episode_content.id = episode_entry.content_id
            JOIN users owner ON owner.id = episode_entry.user_id
            WHERE episode_content.type = 'EPISODE'
              AND (:userId IS NULL OR episode_entry.user_id = :userId)
              AND NOT EXISTS (
                  SELECT 1
                  FROM diary_completion_projections projection
                  JOIN contents completed_series ON completed_series.id = projection.content_id
                  JOIN user_series_history_states history
                    ON history.user_id = episode_entry.user_id
                   AND history.series_tmdb_id = episode_content.series_tmdb_id
                  JOIN calendar_schedule_completeness marker
                    ON marker.series_tmdb_id = episode_content.series_tmdb_id
                   AND marker.group_type = 'SERIES'
                   AND marker.season_number IS NULL
                   AND marker.region = owner.preferred_region
                   AND marker.language = owner.preferred_language
                   AND marker.scope_version = projection.schedule_version
                   AND marker.complete = TRUE
                  WHERE projection.user_id = episode_entry.user_id
                    AND projection.content_type = 'SERIES'
                    AND completed_series.type = 'SERIES'
                    AND completed_series.tmdb_id = episode_content.series_tmdb_id
                    AND projection.history_revision = history.history_revision
                    AND history.computed_revision = history.history_revision
                    AND projection.schedule_version = history.schedule_version
                    AND projection.valid_until > CURRENT_TIMESTAMP
                    AND history.valid_until > CURRENT_TIMESTAMP
              )
            """, nativeQuery = true)
    List<String> findInProgressSeriesTmdbIds(@Param("userId") UUID userId);

    default Set<WatchedCalendarKey> findWatchedCalendarKeys(
            UUID userId, Collection<WatchedCalendarKey> requestedKeys) {
        if (requestedKeys.isEmpty()) {
            return Set.of();
        }

        Set<String> movieTmdbIds = requestedKeys.stream()
                .filter(key -> key.type() == ContentType.MOVIE)
                .map(WatchedCalendarKey::tmdbId)
                .collect(java.util.stream.Collectors.toSet());
        Set<String> seriesTmdbIds = requestedKeys.stream()
                .filter(key -> key.type() == ContentType.EPISODE)
                .map(WatchedCalendarKey::seriesTmdbId)
                .collect(java.util.stream.Collectors.toSet());
        Set<Integer> seasonNumbers = requestedKeys.stream()
                .filter(key -> key.type() == ContentType.EPISODE)
                .map(WatchedCalendarKey::seasonNumber)
                .collect(java.util.stream.Collectors.toSet());
        Set<Integer> episodeNumbers = requestedKeys.stream()
                .filter(key -> key.type() == ContentType.EPISODE)
                .map(WatchedCalendarKey::episodeNumber)
                .collect(java.util.stream.Collectors.toSet());

        return findWatchedCalendarKeyCandidates(
                userId,
                movieTmdbIds.isEmpty() ? Set.of("") : movieTmdbIds,
                seriesTmdbIds.isEmpty() ? Set.of("") : seriesTmdbIds,
                seasonNumbers.isEmpty() ? Set.of(-1) : seasonNumbers,
                episodeNumbers.isEmpty() ? Set.of(-1) : episodeNumbers).stream()
                .filter(requestedKeys::contains)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    @Query("""
            SELECT DISTINCT new com.watchwise.watchwise_api.calendar.service.WatchedCalendarKey(
                d.content.type,
                d.content.tmdbId,
                d.content.seriesTmdbId,
                d.content.seasonNumber,
                d.content.episodeNumber)
            FROM DiaryEntry d
            WHERE d.user.id = :userId
            AND (
                (d.content.type = com.watchwise.watchwise_api.content.entity.ContentType.MOVIE
                 AND d.content.tmdbId IN :movieTmdbIds)
                OR
                (d.content.type = com.watchwise.watchwise_api.content.entity.ContentType.EPISODE
                 AND d.content.seriesTmdbId IN :seriesTmdbIds
                 AND d.content.seasonNumber IN :seasonNumbers
                 AND d.content.episodeNumber IN :episodeNumbers)
            )
            """)
    Set<WatchedCalendarKey> findWatchedCalendarKeyCandidates(
            @Param("userId") UUID userId,
            @Param("movieTmdbIds") Collection<String> movieTmdbIds,
            @Param("seriesTmdbIds") Collection<String> seriesTmdbIds,
            @Param("seasonNumbers") Collection<Integer> seasonNumbers,
            @Param("episodeNumbers") Collection<Integer> episodeNumbers);

    @Query("""
            SELECT DISTINCT d.user.id FROM DiaryEntry d
            WHERE d.content.type = com.watchwise.watchwise_api.content.entity.ContentType.EPISODE
            AND d.content.seriesTmdbId = :seriesTmdbId
            """)
    List<UUID> findUserIdsWatchingSeries(@Param("seriesTmdbId") String seriesTmdbId);

    @Query("""
            SELECT DISTINCT d.content.seriesTmdbId
            FROM DiaryEntry d
            WHERE d.user.id = :userId
              AND d.content.type = com.watchwise.watchwise_api.content.entity.ContentType.EPISODE
            """)
    List<String> findSeriesTmdbIdsForDiaryView(@Param("userId") UUID userId);

    @Query(value = """
            SELECT d.id AS diaryEntryId,
                   c.series_tmdb_id AS seriesTmdbId,
                   c.season_number AS seasonNumber,
                   c.episode_number AS episodeNumber,
                   d.watch_number AS watchNumber,
                   d.watched_date AS watchedDate,
                   d.watched_at AS watchedAt,
                   d.created_at AS recordedAt
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId
              AND c.type = 'EPISODE'
              AND c.series_tmdb_id IN :seriesTmdbIds
            """, nativeQuery = true)
    List<EpisodeCompletionWatch> findEpisodeCompletionWatches(
            @Param("userId") UUID userId,
            @Param("seriesTmdbIds") Collection<String> seriesTmdbIds);

    @Query(value = """
            SELECT d.id AS diaryEntryId,
                   c.series_tmdb_id AS seriesTmdbId,
                   c.season_number AS seasonNumber,
                   c.episode_number AS episodeNumber,
                   d.watch_number AS watchNumber,
                   d.watched_date AS watchedDate,
                   d.watched_at AS watchedAt,
                   d.created_at AS recordedAt
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId AND c.type = 'EPISODE'
              AND c.series_tmdb_id = :seriesTmdbId
              AND c.season_number IN :seasonNumbers
            ORDER BY c.season_number, d.watch_number, c.episode_number, d.created_at
            """, nativeQuery = true)
    List<EpisodeCompletionWatch> findEpisodeCompletionWatchesBySeason(
            @Param("userId") UUID userId,
            @Param("seriesTmdbId") String seriesTmdbId,
            @Param("seasonNumbers") Collection<Integer> seasonNumbers);

    @Query(value = """
            WITH trusted_seasons AS (
                SELECT owner.id AS user_id, content.id AS content_id,
                       marker.series_tmdb_id, marker.season_number, marker.scope_version,
                       marker.expected_episode_count, state.history_revision
                FROM calendar_schedule_completeness marker
                JOIN users owner ON owner.preferred_region = marker.region
                  AND owner.preferred_language = marker.language AND owner.id = :userId
                JOIN user_series_history_states state ON state.user_id = owner.id
                  AND state.series_tmdb_id = marker.series_tmdb_id
                  AND state.history_revision = state.computed_revision
                LEFT JOIN contents content ON content.type = 'SEASON'
                  AND content.series_tmdb_id = marker.series_tmdb_id
                  AND content.season_number = marker.season_number
                JOIN calendar_schedule_snapshots snapshot ON snapshot.event_type = 'EPISODE'
                  AND snapshot.series_tmdb_id = marker.series_tmdb_id
                  AND snapshot.season_number = marker.season_number
                  AND snapshot.region = marker.region AND snapshot.language = marker.language
                  AND snapshot.present_in_last_tmdb_snapshot = true
                WHERE marker.group_type = 'SEASON' AND marker.complete = true
                  AND marker.expected_episode_count > 0
                GROUP BY owner.id, content.id, marker.series_tmdb_id, marker.season_number,
                         marker.scope_version, marker.expected_episode_count, state.history_revision
                HAVING COUNT(snapshot.id) = marker.expected_episode_count
                  AND COUNT(DISTINCT snapshot.episode_number) = marker.expected_episode_count
                  AND COUNT(*) FILTER (WHERE snapshot.episode_number > 0
                      AND snapshot.release_date IS NOT NULL AND snapshot.release_date <= :today
                      AND snapshot.next_check_at > :checkedAt) = marker.expected_episode_count
            ), passes AS (
                SELECT diary.user_id, content.series_tmdb_id, content.season_number, diary.watch_number
                FROM diary_entries diary
                JOIN contents content ON content.id = diary.content_id AND content.type = 'EPISODE'
                WHERE diary.user_id = :userId
                GROUP BY diary.user_id, content.series_tmdb_id, content.season_number, diary.watch_number
            )
            SELECT DISTINCT trusted.series_tmdb_id AS seriesTmdbId,
                            trusted.season_number AS seasonNumber,
                            pass.watch_number AS watchNumber
            FROM trusted_seasons trusted
            JOIN passes pass ON pass.user_id = trusted.user_id
              AND pass.series_tmdb_id = trusted.series_tmdb_id
              AND pass.season_number = trusted.season_number
            WHERE NOT EXISTS (
                SELECT 1 FROM calendar_schedule_snapshots required
                WHERE required.event_type = 'EPISODE'
                  AND required.series_tmdb_id = trusted.series_tmdb_id
                  AND required.season_number = trusted.season_number
                  AND required.region = (SELECT preferred_region FROM users WHERE id = :userId)
                  AND required.language = (SELECT preferred_language FROM users WHERE id = :userId)
                  AND required.present_in_last_tmdb_snapshot = true
                  AND NOT EXISTS (
                      SELECT 1 FROM diary_entries watched
                      JOIN contents watched_content ON watched_content.id = watched.content_id
                      WHERE watched.user_id = :userId AND watched.watch_number = pass.watch_number
                        AND watched_content.type = 'EPISODE'
                        AND watched_content.series_tmdb_id = trusted.series_tmdb_id
                        AND watched_content.season_number = trusted.season_number
                        AND watched_content.episode_number = required.episode_number
                  )
            )
            AND NOT EXISTS (
                SELECT 1 FROM diary_completion_projections projection
                WHERE projection.user_id = trusted.user_id
                  AND projection.content_id = trusted.content_id
                  AND projection.watch_number = pass.watch_number
                  AND projection.history_revision = trusted.history_revision
                  AND projection.schedule_version = trusted.scope_version
                  AND projection.valid_until > :now
            )
            ORDER BY trusted.series_tmdb_id, trusted.season_number, pass.watch_number
            LIMIT :limit
            """, nativeQuery = true)
    List<SeasonCompletionCandidate> findSeasonCompletionCandidates(
            @Param("userId") UUID userId,
            @Param("today") LocalDate today,
            @Param("checkedAt") LocalDateTime checkedAt,
            @Param("now") Instant now,
            @Param("limit") int limit);

    interface SeasonCompletionCandidate {
        String getSeriesTmdbId();
        Integer getSeasonNumber();
        Integer getWatchNumber();
    }

    @Query(value = """
            WITH valid_seasons AS (
                SELECT marker.series_tmdb_id, marker.season_number
                FROM calendar_schedule_completeness marker
                JOIN users owner ON owner.id = :userId
                  AND owner.preferred_region = marker.region
                  AND owner.preferred_language = marker.language
                JOIN calendar_schedule_snapshots snapshot ON snapshot.event_type = 'EPISODE'
                  AND snapshot.series_tmdb_id = marker.series_tmdb_id
                  AND snapshot.season_number = marker.season_number
                  AND snapshot.region = marker.region AND snapshot.language = marker.language
                  AND snapshot.present_in_last_tmdb_snapshot = true
                WHERE marker.group_type = 'SEASON' AND marker.complete = true
                  AND marker.expected_episode_count > 0
                GROUP BY marker.series_tmdb_id, marker.season_number, marker.expected_episode_count
                HAVING COUNT(snapshot.id) = marker.expected_episode_count
                  AND COUNT(DISTINCT snapshot.episode_number) = marker.expected_episode_count
                  AND COUNT(*) FILTER (WHERE snapshot.episode_number > 0
                      AND snapshot.release_date IS NOT NULL AND snapshot.next_check_at > :checkedAt)
                      = marker.expected_episode_count
            ), candidates AS (
                SELECT content.series_tmdb_id, content.season_number,
                       MAX(COALESCE(diary.watched_at, diary.watched_date::timestamp AT TIME ZONE 'UTC',
                                    diary.created_at AT TIME ZONE 'UTC')) AS latest_activity_at
                FROM diary_entries diary
                JOIN contents content ON content.id = diary.content_id AND content.type = 'EPISODE'
                LEFT JOIN valid_seasons valid ON valid.series_tmdb_id = content.series_tmdb_id
                  AND valid.season_number = content.season_number
                WHERE diary.user_id = :userId AND content.season_number > 0 AND valid.season_number IS NULL
                GROUP BY content.series_tmdb_id, content.season_number
            )
            SELECT series_tmdb_id AS seriesTmdbId, season_number AS seasonNumber,
                   latest_activity_at AS latestActivityAt
            FROM candidates
            WHERE CAST(:afterActivityAt AS timestamptz) IS NULL OR latest_activity_at < :afterActivityAt
               OR (latest_activity_at = :afterActivityAt
                   AND (series_tmdb_id, season_number) > (:afterSeriesId, :afterSeasonNumber))
            ORDER BY latest_activity_at DESC, series_tmdb_id, season_number
            LIMIT :limit
            """, nativeQuery = true)
    List<SeasonScheduleRepairCandidate> findSeasonScheduleRepairCandidates(
            @Param("userId") UUID userId,
            @Param("checkedAt") LocalDateTime checkedAt,
            @Param("limit") int limit,
            @Param("afterActivityAt") Instant afterActivityAt,
            @Param("afterSeriesId") String afterSeriesId,
            @Param("afterSeasonNumber") Integer afterSeasonNumber);

    interface SeasonScheduleRepairCandidate {
        String getSeriesTmdbId();
        Integer getSeasonNumber();
        Instant getLatestActivityAt();
    }

    @Query(value = """
            SELECT d.id AS diaryEntryId,
                   c.series_tmdb_id AS seriesTmdbId,
                   c.season_number AS seasonNumber,
                   c.episode_number AS episodeNumber,
                   d.watch_number AS watchNumber,
                   d.watched_date AS watchedDate,
                   d.watched_at AS watchedAt,
                   d.created_at AS recordedAt
            FROM diary_entries d
            JOIN contents c ON c.id = d.content_id
            WHERE d.user_id = :userId
              AND d.id IN :eventIds
              AND c.type = 'EPISODE'
            """, nativeQuery = true)
    List<EpisodeCompletionWatch> findEpisodeCompletionWatchesByUserIdAndDiaryEntryIdIn(
            @Param("userId") UUID userId,
            @Param("eventIds") Collection<UUID> eventIds);

    interface EpisodeCompletionWatch {
        UUID getDiaryEntryId();
        String getSeriesTmdbId();
        Integer getSeasonNumber();
        Integer getEpisodeNumber();
        Integer getWatchNumber();
        LocalDate getWatchedDate();
        Instant getWatchedAt();
        Instant getRecordedAt();
    }

}
