package com.watchwise.watchwise_api.seriesprogress.service.impl;

import com.watchwise.watchwise_api.common.exception.TmdbUnavailableException;
import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvDisplayDetails;
import org.junit.jupiter.api.DisplayName;
import com.watchwise.watchwise_api.diaryentry.dto.SeasonProgressDTO;
import com.watchwise.watchwise_api.diaryentry.repository.WatchedEpisodeCoordinate;
import com.watchwise.watchwise_api.seriesprogress.dto.ProgressEpisodeDTO;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SeriesProgressNextEpisodeResolverImplTest {

    private final TmdbClient tmdbClient = mock(TmdbClient.class);
    private final SeriesProgressNextEpisodeResolverImpl resolver =
            new SeriesProgressNextEpisodeResolverImpl(tmdbClient);

    @Test
    @DisplayName("[resolveNext] Should Return The First Unwatched Episode - When An Episode Was Skipped")
    void shouldReturnTheFirstUnwatchedEpisodeWhenAnEpisodeWasSkipped() {
        TmdbTvDisplayDetails series = seriesWithSeasons(
                new TmdbSeasonSummary(1, "Season 1", null, "2020-01-01", 3, null));
        when(tmdbClient.getSeasonEpisodeDetails("1399", 1, "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(season(1,
                        episode(1, "One", "2020-01-01"),
                        episode(2, "Two", "2020-01-08"),
                        episode(3, "Three", "2020-01-15"))));

        ProgressEpisodeDTO result = resolver.resolveNext(
                series,
                "en-US",
                List.of(new SeasonProgressDTO(1, 2L, 3, 66.6)),
                Set.of(
                        new WatchedEpisodeCoordinate("1399", 1, 1),
                        new WatchedEpisodeCoordinate("1399", 1, 3)),
                LocalDate.of(2026, 10, 6));

        assertThat(result.seasonNumber()).isEqualTo(1);
        assertThat(result.episodeNumber()).isEqualTo(2);
        assertThat(result.title()).isEqualTo("Two");
        assertThat(result.tmdbVoteAverage()).isEqualTo(8.4);
        assertThat(result.availableToWatch()).isTrue();
        verify(tmdbClient).getSeasonEpisodeDetails("1399", 1, "en-US");
        verify(tmdbClient, never()).getSeasonFullDetails(any(), anyInt(), any());
    }

    @Test
    @DisplayName("[resolveNext] Should Return A Future Episode As Unavailable - When Completed Seasons Are Skipped")
    void shouldReturnAFutureEpisodeAsUnavailableAfterSkippingCompletedSeasons() {
        TmdbTvDisplayDetails series = seriesWithSeasons(
                new TmdbSeasonSummary(0, "Specials", null, null, 1, null),
                new TmdbSeasonSummary(1, "Season 1", null, "2020-01-01", 1, null),
                new TmdbSeasonSummary(2, "Season 2", null, "2099-01-01", 1, null));
        when(tmdbClient.getSeasonEpisodeDetails("1399", 2, "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(season(2,
                        episode(1, "Future", "2099-01-08"))));

        ProgressEpisodeDTO result = resolver.resolveNext(
                series,
                "en-US",
                List.of(new SeasonProgressDTO(1, 1L, 1, 100.0)),
                Set.of(new WatchedEpisodeCoordinate("1399", 1, 1)),
                LocalDate.of(2026, 10, 6));

        assertThat(result.episodeNumber()).isEqualTo(1);
        assertThat(result.seasonNumber()).isEqualTo(2);
        assertThat(result.availableToWatch()).isFalse();
    }

    @Test
    @DisplayName("[resolveNext] Should Return The Future Episode In The Current Season - When Released Episodes Are Watched")
    void shouldReturnFutureEpisodeInCurrentSeasonWhenAllReleasedEpisodesAreWatched() {
        TmdbTvDisplayDetails series = seriesWithSeasons(
                new TmdbSeasonSummary(1, "Season 1", null, "2020-01-01", 2, null));
        when(tmdbClient.getSeasonEpisodeDetails("1399", 1, "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(season(1,
                        episode(1, "One", "2020-01-01"),
                        episode(2, "Future", "2099-01-08"))));

        ProgressEpisodeDTO result = resolver.resolveNext(
                series,
                "en-US",
                List.of(new SeasonProgressDTO(1, 1L, 1, 100.0)),
                Set.of(new WatchedEpisodeCoordinate("1399", 1, 1)),
                LocalDate.of(2026, 10, 6));

        assertThat(result).isNotNull();
        assertThat(result.seasonNumber()).isEqualTo(1);
        assertThat(result.episodeNumber()).isEqualTo(2);
        assertThat(result.availableToWatch()).isFalse();
    }

    @Test
    @DisplayName("[resolveNext] Should Return Null - When Every Regular Episode Is Watched")
    void shouldReturnNullWhenEveryRegularEpisodeIsWatched() {
        TmdbTvDisplayDetails series = seriesWithSeasons(
                new TmdbSeasonSummary(1, "Season 1", null, "2020-01-01", 2, null));

        ProgressEpisodeDTO result = resolver.resolveNext(
                series,
                "en-US",
                List.of(new SeasonProgressDTO(1, 2L, 2, 100.0)),
                Set.of(
                        new WatchedEpisodeCoordinate("1399", 1, 1),
                        new WatchedEpisodeCoordinate("1399", 1, 2)),
                LocalDate.of(2026, 10, 6));

        assertThat(result).isNull();
        verifyNoInteractions(tmdbClient);
    }

    @Test
    @DisplayName("[resolveNext] Should Return Null - When TMDB Does Not Have The Candidate Season")
    void shouldReturnNullWhenTmdbDoesNotHaveTheCandidateSeason() {
        TmdbTvDisplayDetails series = seriesWithSeasons(
                new TmdbSeasonSummary(1, "Season 1", null, "2020-01-01", 1, null));
        when(tmdbClient.getSeasonEpisodeDetails("1399", 1, "en-US"))
                .thenReturn(new TmdbLookupResult.NotFound<>());

        ProgressEpisodeDTO result = resolver.resolveNext(
                series, "en-US", List.of(), Set.of(), LocalDate.of(2026, 10, 6));

        assertThat(result).isNull();
    }

    @Test
    @DisplayName("[resolveNext] Should Propagate TmdbUnavailableException - When TMDB Is Unavailable For The Candidate Season")
    void shouldPropagateTmdbUnavailableForTheCandidateSeason() {
        TmdbTvDisplayDetails series = seriesWithSeasons(
                new TmdbSeasonSummary(1, "Season 1", null, "2020-01-01", 1, null));
        when(tmdbClient.getSeasonEpisodeDetails("1399", 1, "en-US"))
                .thenReturn(new TmdbLookupResult.Unavailable<>());

        assertThatThrownBy(() -> resolver.resolveNext(
                series, "en-US", List.of(), Set.of(), LocalDate.of(2026, 10, 6)))
                .isInstanceOf(TmdbUnavailableException.class);
    }

    private TmdbTvDisplayDetails seriesWithSeasons(TmdbSeasonSummary... seasons) {
        return new TmdbTvDisplayDetails("1399", "Series", null, null, null, List.of(seasons));
    }

    private TmdbSeasonFullDetails season(Integer seasonNumber, TmdbEpisodeSummary... episodes) {
        return new TmdbSeasonFullDetails(
                seasonNumber, null, null, null, null, seasonNumber, List.of(episodes), null, null);
    }

    private TmdbEpisodeSummary episode(Integer number, String name, String airDate) {
        return new TmdbEpisodeSummary(number, name, null, airDate, 50, "/still.jpg", null, 8.4);
    }
}
