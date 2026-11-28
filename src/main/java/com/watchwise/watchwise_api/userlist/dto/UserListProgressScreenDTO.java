package com.watchwise.watchwise_api.userlist.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.diaryentry.dto.SeasonProgressDTO;
import com.watchwise.watchwise_api.diaryentry.dto.SeriesInProgressAggregateDTO;
import com.watchwise.watchwise_api.diaryentry.dto.SeriesInProgressResponseDTO;
import com.watchwise.watchwise_api.seriesprogress.dto.ProgressEpisodeDTO;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record UserListProgressScreenDTO(
        UUID id,
        String name,
        String description,
        long totalItems,
        long watchedItems,
        double watchedPercentage,
        List<Item> items,
        UserListProgressAggregateDTO movieProgress,
        SeriesInProgressAggregateDTO seriesProgressAggregate) {

    public UserListProgressScreenDTO {
        items = List.copyOf(items);
    }

    public record Item(
            UUID id, ContentIdentity content, Integer position, String description,
            String customPosterUrl, Series seriesProgress, Season seasonProgress) {
    }

    public record ContentIdentity(
            UUID id, ContentType type, String tmdbId, String seriesTmdbId,
            Integer seasonNumber, Integer episodeNumber) {

        public static ContentIdentity from(Content content) {
            return new ContentIdentity(content.getId(), content.getType(), content.getTmdbId(),
                    content.getSeriesTmdbId(), content.getSeasonNumber(), content.getEpisodeNumber());
        }
    }

    public record Series(
            String seriesTmdbId, LocalDate lastWatchedDate, Long watchedEpisodeCount,
            Integer totalEpisodeCount, Double watchedPercentage, Integer lastWatchedSeasonNumber,
            Integer lastWatchedEpisodeNumber, Long remainingEpisodeCount, Long remainingRuntimeMinutes,
            String customPosterUrl, String seriesTitle, String seriesPosterPath, String lastWatchedEpisodeTitle,
            Episode nextEpisode, List<Season> seasonProgress,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Season> completedSeasonProgress) {

        public static Series from(SeriesInProgressResponseDTO progress) {
            if (progress == null) {
                return null;
            }
            return new Series(progress.seriesTmdbId(), progress.lastWatchedDate(), progress.watchedEpisodeCount(),
                    progress.totalEpisodeCount(), progress.watchedPercentage(), progress.lastWatchedSeasonNumber(),
                    progress.lastWatchedEpisodeNumber(), progress.remainingEpisodeCount(),
                    progress.remainingRuntimeMinutes(), progress.customPosterUrl(), progress.seriesTitle(),
                    progress.seriesPosterPath(), progress.lastWatchedEpisodeTitle(), Episode.from(progress.nextEpisode()),
                    progress.seasonProgress().stream().map(Season::from).toList(),
                    progress.completedSeasonProgress().stream().map(Season::from).toList());
        }
    }

    public record Season(
            Integer seasonNumber, Long watchedEpisodeCount, Integer totalEpisodeCount, Double watchedPercentage) {

        public static Season from(SeasonProgressDTO season) {
            return season == null ? null : new Season(season.seasonNumber(), season.watchedEpisodeCount(),
                    season.totalEpisodeCount(), season.watchedPercentage());
        }
    }

    public record Episode(
            Integer seasonNumber, Integer episodeNumber, String title, LocalDate releaseDate,
            Integer runtimeMinutes, String stillPath, Boolean availableToWatch) {

        private static Episode from(ProgressEpisodeDTO episode) {
            return episode == null ? null : new Episode(episode.seasonNumber(), episode.episodeNumber(),
                    episode.title(), episode.releaseDate(), episode.runtimeMinutes(),
                    episode.stillPath(), episode.availableToWatch());
        }
    }
}
