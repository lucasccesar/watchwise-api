package com.watchwise.watchwise_api.content.service;

import com.watchwise.watchwise_api.content.dto.ContentProductionStatus;
import com.watchwise.watchwise_api.content.dto.ContentStateDTO;
import com.watchwise.watchwise_api.content.dto.ReleaseStatus;
import com.watchwise.watchwise_api.content.dto.WatchStatus;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.diaryentry.repository.WatchedEpisodeCoordinate;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public class ContentStateResolver {

    public ContentStateDTO resolve(
            Content content,
            ContentSchedule schedule,
            Set<java.util.UUID> watchedDirectContentIds,
            Set<WatchedEpisodeCoordinate> watchedEpisodeCoordinates,
            Clock clock) {
        Objects.requireNonNull(content, "content is required");
        Objects.requireNonNull(schedule, "schedule is required");
        Objects.requireNonNull(clock, "clock is required");

        WatchProgress watchProgress = resolveWatchProgress(
                content, schedule, watchedDirectContentIds, watchedEpisodeCoordinates, clock);
        return resolveWithKnownWatchProgress(content, watchProgress, schedule, clock);
    }

    public ContentStateDTO resolveWithKnownWatchProgress(
            Content content,
            WatchProgress watchProgress,
            ContentSchedule summarySchedule,
            Clock clock) {
        Objects.requireNonNull(content, "content is required");
        Objects.requireNonNull(watchProgress, "watchProgress is required");
        Objects.requireNonNull(clock, "clock is required");

        LocalDate releaseDate = summarySchedule == null ? null : summarySchedule.releaseDate();
        String externalStatus = summarySchedule == null ? null : summarySchedule.externalStatus();
        ReleaseStatus releaseStatus = resolveReleaseStatus(releaseDate, clock);
        ContentProductionStatus productionStatus = content.getType() == ContentType.EPISODE
                ? null
                : normalizeProductionStatus(externalStatus);

        return new ContentStateDTO(
                watchProgress.status(),
                releaseStatus,
                productionStatus,
                watchProgress.watchedEpisodeCount(),
                watchProgress.releasedEpisodeCount());
    }

    public WatchProgress resolveWatchProgress(
            Content content,
            ContentSchedule schedule,
            Set<java.util.UUID> watchedDirectContentIds,
            Set<WatchedEpisodeCoordinate> watchedEpisodeCoordinates,
            Clock clock) {
        Objects.requireNonNull(content, "content is required");
        Objects.requireNonNull(schedule, "schedule is required");
        Objects.requireNonNull(clock, "clock is required");
        if (content.getType() == ContentType.MOVIE || content.getType() == ContentType.EPISODE) {
            boolean watched = content.getId() != null
                    && watchedDirectContentIds != null
                    && watchedDirectContentIds.contains(content.getId());
            return new WatchProgress(watched ? WatchStatus.WATCHED : WatchStatus.UNWATCHED, null, null);
        }

        if (!schedule.complete()) {
            return new WatchProgress(WatchStatus.UNKNOWN, null, null);
        }

        return resolveEpisodeWatchProgress(
                content.getType(), content.getSeasonNumber(), schedule, watchedEpisodeCoordinates, clock);
    }

    public WatchProgress resolveWatchProgress(
            ContentCoordinate coordinate,
            ContentSchedule schedule,
            Set<WatchedEpisodeCoordinate> watchedEpisodeCoordinates,
            Clock clock) {
        Objects.requireNonNull(coordinate, "coordinate is required");
        Objects.requireNonNull(schedule, "schedule is required");
        Objects.requireNonNull(clock, "clock is required");
        if (coordinate.type() != ContentType.SERIES && coordinate.type() != ContentType.SEASON) {
            return new WatchProgress(WatchStatus.UNKNOWN, null, null);
        }
        return resolveEpisodeWatchProgress(
                coordinate.type(), coordinate.seasonNumber(), schedule, watchedEpisodeCoordinates, clock);
    }

    private WatchProgress resolveEpisodeWatchProgress(
            ContentType type,
            Integer seasonNumber,
            ContentSchedule schedule,
            Set<WatchedEpisodeCoordinate> watchedEpisodeCoordinates,
            Clock clock) {
        if (!schedule.complete()) {
            return new WatchProgress(WatchStatus.UNKNOWN, null, null);
        }
        Set<WatchedEpisodeCoordinate> releasedEpisodes = releasedEpisodeCoordinates(
                type, seasonNumber, schedule, clock);
        Set<WatchedEpisodeCoordinate> watched = watchedEpisodeCoordinates == null
                ? Set.of()
                : watchedEpisodeCoordinates;
        int watchedEpisodeCount = (int) releasedEpisodes.stream().filter(watched::contains).count();
        int releasedEpisodeCount = releasedEpisodes.size();
        return resolveWatchProgress(watchedEpisodeCount, releasedEpisodeCount);
    }

    public static WatchProgress resolveWatchProgress(int watchedEpisodeCount, int releasedEpisodeCount) {
        WatchStatus status = watchedEpisodeCount == 0
                ? WatchStatus.UNWATCHED
                : watchedEpisodeCount == releasedEpisodeCount
                ? WatchStatus.WATCHED
                : WatchStatus.PARTIALLY_WATCHED;
        return new WatchProgress(status, watchedEpisodeCount, releasedEpisodeCount);
    }

    private Set<WatchedEpisodeCoordinate> releasedEpisodeCoordinates(
            ContentType type, Integer seasonNumber, ContentSchedule schedule, Clock clock) {
        LocalDate today = LocalDate.now(clock);
        Predicate<ContentScheduleEpisode> belongsToContent = episode -> switch (type) {
            case SEASON -> Objects.equals(seasonNumber, episode.seasonNumber());
            case SERIES -> Objects.equals(schedule.seriesTmdbId(), episode.seriesTmdbId());
            default -> false;
        };

        return schedule.episodes().stream()
                .filter(Objects::nonNull)
                .filter(this::isRegularEpisode)
                .filter(belongsToContent)
                .filter(episode -> !episode.releaseDate().isAfter(today))
                .map(episode -> toCoordinate(episode, schedule))
                .filter(Objects::nonNull)
                .collect(Collectors.toUnmodifiableSet());
    }

    private boolean isRegularEpisode(ContentScheduleEpisode episode) {
        return episode.seasonNumber() != null
                && episode.seasonNumber() > 0
                && episode.episodeNumber() != null
                && episode.episodeNumber() > 0
                && episode.releaseDate() != null;
    }

    private WatchedEpisodeCoordinate toCoordinate(ContentScheduleEpisode episode, ContentSchedule schedule) {
        String seriesTmdbId = episode.seriesTmdbId() == null
                ? schedule.seriesTmdbId()
                : episode.seriesTmdbId();
        if (seriesTmdbId == null || seriesTmdbId.isBlank()) {
            return null;
        }
        return new WatchedEpisodeCoordinate(seriesTmdbId, episode.seasonNumber(), episode.episodeNumber());
    }

    private ReleaseStatus resolveReleaseStatus(LocalDate releaseDate, Clock clock) {
        if (releaseDate == null) {
            return ReleaseStatus.UNKNOWN;
        }
        return releaseDate.isAfter(LocalDate.now(clock)) ? ReleaseStatus.UPCOMING : ReleaseStatus.RELEASED;
    }

    private ContentProductionStatus normalizeProductionStatus(String externalStatus) {
        if (externalStatus == null) {
            return ContentProductionStatus.UNKNOWN;
        }
        return switch (externalStatus.trim()) {
            case "Released", "Ended" -> ContentProductionStatus.FINISHED;
            case "Canceled" -> ContentProductionStatus.CANCELLED;
            case "Returning Series", "In Production", "Post Production" -> ContentProductionStatus.IN_PROGRESS;
            case "Planned", "Pilot", "Rumored" -> ContentProductionStatus.PRE_RELEASE;
            default -> ContentProductionStatus.UNKNOWN;
        };
    }

    public record WatchProgress(
            WatchStatus status,
            Integer watchedEpisodeCount,
            Integer releasedEpisodeCount) {
    }
}
