package com.watchwise.watchwise_api.content.repository;

import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ContentRepository extends JpaRepository<Content, UUID>, ContentRepositoryCustom {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select content from Content content where content.id = :contentId")
    Optional<Content> findByIdForUpdate(@Param("contentId") UUID contentId);

    Optional<Content> findByTmdbIdAndType(String tmdbId, ContentType type);

    @Modifying
    @Query(value = """
            INSERT INTO contents (id, type, tmdb_id, series_tmdb_id, season_number, episode_number,
                                  is_season_finale, is_series_finale)
            VALUES (gen_random_uuid(), :type, :tmdbId, :seriesTmdbId, :seasonNumber, :episodeNumber,
                    :isSeasonFinale, :isSeriesFinale)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertReferenceIfAbsent(@Param("type") String type, @Param("tmdbId") String tmdbId,
            @Param("seriesTmdbId") String seriesTmdbId, @Param("seasonNumber") Integer seasonNumber,
            @Param("episodeNumber") Integer episodeNumber, @Param("isSeasonFinale") Boolean isSeasonFinale,
            @Param("isSeriesFinale") Boolean isSeriesFinale);

    Optional<Content> findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType(
            String seriesTmdbId, Integer seasonNumber, Integer episodeNumber, ContentType type);

    Optional<Content> findBySeriesTmdbIdAndSeasonNumberAndTypeAndIsSeasonFinaleTrue(
            String seriesTmdbId, Integer seasonNumber, ContentType type);

    Optional<Content> findBySeriesTmdbIdAndTypeAndIsSeriesFinaleTrue(String seriesTmdbId, ContentType type);

    List<Content> findByTypeAndTmdbIdIn(ContentType type, Collection<String> tmdbIds);

    @Modifying
    @Query(value = """
            INSERT INTO contents (id, type, tmdb_id, runtime_minutes, genres, release_year, countries)
            SELECT gen_random_uuid(), :type, reference."tmdbId", reference."runtimeMinutes",
                   reference.genres, reference."releaseYear", reference.countries
            FROM jsonb_to_recordset(CAST(:payload AS jsonb)) AS reference(
                "tmdbId" text, "runtimeMinutes" integer, genres text[], "releaseYear" integer, countries text[])
            ORDER BY reference."tmdbId"
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    void insertWholeTitleReferencesIfAbsent(@Param("type") String type, @Param("payload") String payload);

    List<Content> findByTypeAndSeriesTmdbIdAndSeasonNumberIn(
            ContentType type, String seriesTmdbId, Collection<Integer> seasonNumbers);

    List<Content> findByTypeAndSeriesTmdbIdIn(ContentType type, Collection<String> seriesTmdbIds);

    List<Content> findByTypeAndSeriesTmdbIdAndSeasonNumberAndEpisodeNumberIn(
            ContentType type, String seriesTmdbId, Integer seasonNumber, Collection<Integer> episodeNumbers);

}
