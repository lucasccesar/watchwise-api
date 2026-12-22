package com.watchwise.watchwise_api.seriesprogress.service;

import com.watchwise.watchwise_api.common.concurrent.ShutdownAwareRunnable;
import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvDisplayDetails;
import com.watchwise.watchwise_api.diaryentry.dto.SeasonProgressDTO;
import com.watchwise.watchwise_api.diaryentry.repository.WatchedEpisodeCoordinate;
import com.watchwise.watchwise_api.seriesprogress.dto.ProgressEpisodeDTO;
import com.watchwise.watchwise_api.seriesprogress.repository.SeriesProgressReadRepository;
import com.watchwise.watchwise_api.user.entity.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;

import java.time.LocalDate;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.ArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

class SeriesProgressPresentationEnricherTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 22);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-22T01:30:00Z"), ZoneOffset.UTC);

    private final TmdbClient tmdbClient = mock(TmdbClient.class);
    private final SeriesProgressNextEpisodeResolver nextEpisodeResolver = mock(SeriesProgressNextEpisodeResolver.class);
    private final SeriesProgressPresentationEnricher enricher =
            new SeriesProgressPresentationEnricher(tmdbClient, nextEpisodeResolver, Runnable::run, CLOCK);

    @Test
    @DisplayName("[enrich] Should Resolve Independent Candidates Concurrently - When Multiple Cards Are Requested")
    void shouldResolveIndependentCandidatesConcurrently() {
        User user = mock(User.class);
        when(user.getPreferredLanguage()).thenReturn("en-US");
        CountDownLatch started = new CountDownLatch(2);
        for (String id : List.of("101", "102")) {
            when(tmdbClient.getTvDisplayDetails(id, "en-US")).thenAnswer(invocation -> {
                started.countDown();
                assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
                var details = tvDisplay(id, id);
                return new TmdbLookupResult.Found<>(details);
            });
        }
        try (var executor = Executors.newFixedThreadPool(2)) {
            var concurrentEnricher = new SeriesProgressPresentationEnricher(
                    tmdbClient, nextEpisodeResolver, executor, CLOCK);
            var result = concurrentEnricher.enrich(user, List.of(row("101", null, null), row("102", null, null)),
                    Map.of(), Set.of(), true);
            assertThat(result).containsOnlyKeys("101", "102");
            assertThat(result.get("101").seriesTitle()).isEqualTo("101");
            assertThat(result.get("102").seriesTitle()).isEqualTo("102");
            verify(tmdbClient).getTvDisplayDetails("101", "en-US");
            verify(tmdbClient).getTvDisplayDetails("102", "en-US");
            verify(tmdbClient, never()).getTvFullDetails("101", "en-US");
            verify(tmdbClient, never()).getTvFullDetails("102", "en-US");
        }
    }

    @Test
    @DisplayName("[enrich] Should Keep The Progress Row - When The Executor Shuts Down")
    void shouldKeepTheProgressRowWhenTheExecutorShutsDown() {
        User user = mock(User.class);
        when(user.getPreferredLanguage()).thenReturn("en-US");
        var stoppedEnricher = new SeriesProgressPresentationEnricher(tmdbClient, nextEpisodeResolver,
                task -> ((ShutdownAwareRunnable) task).onShutdownRejection(), CLOCK);

        var result = stoppedEnricher.enrich(user, List.of(row("101", null, null)), Map.of(), Set.of(), true);

        assertThat(result).containsOnlyKeys("101");
        assertThat(result.get("101").seriesTitle()).isNull();
        assertThat(result.get("101").nextEpisode()).isNull();
    }

    @Test
    @DisplayName("[enrich] Should Resolve Series And Episode Presentation - When Loading Detailed Progress")
    void shouldResolveSeriesAndLastEpisodePresentationAndDelegateNextEpisode() {
        User user = mock(User.class);
        when(user.getPreferredLanguage()).thenReturn("pt-BR");
        SeriesProgressReadRepository.SeriesProgressCandidate row = row("1399", 1, 3);
        TmdbTvDisplayDetails series = tvDisplay("1399", "Breaking Bad");
        when(tmdbClient.getTvDisplayDetails("1399", "pt-BR"))
                .thenReturn(new TmdbLookupResult.Found<>(series));
        when(tmdbClient.getEpisodeFullDetails("1399", 1, 3, "pt-BR"))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbEpisodeFullDetails(
                        3, "Last Episode", null, "2026-10-01", 3, 1, 50, "/last.jpg", List.of())));
        ProgressEpisodeDTO next = new ProgressEpisodeDTO(
                1, 4, "Next Episode", LocalDate.of(2026, 10, 8), 52, "/next.jpg", true);
        when(nextEpisodeResolver.resolveNext(
                series, "pt-BR", List.of(new SeasonProgressDTO(1, 2L, 3, 66.6)), Set.of(), TODAY))
                .thenReturn(next);

        Map<String, SeriesProgressPresentationEnricher.Enrichment> result = enricher.enrich(
                user,
                List.of(row),
                Map.of("1399", List.of(new SeasonProgressDTO(1, 2L, 3, 66.6))),
                Set.of(),
                true);

        SeriesProgressPresentationEnricher.Enrichment enrichment = result.get("1399");
        assertThat(enrichment.seriesTitle()).isEqualTo("Breaking Bad");
        assertThat(enrichment.seriesPosterPath()).isEqualTo("/poster.jpg");
        assertThat(enrichment.lastWatchedEpisodeTitle()).isEqualTo("Last Episode");
        assertThat(enrichment.nextEpisode()).isEqualTo(next);
    }

    @Test
    @DisplayName("[enrich] Should Resolve The Next Episode Without Reading The Last Episode - When Loading Home")
    void shouldSkipLastWatchedTitleForHome() {
        User user = mock(User.class);
        when(user.getPreferredLanguage()).thenReturn("en-US");
        TmdbTvDisplayDetails series = tvDisplay("1399", "Series");
        when(tmdbClient.getTvDisplayDetails("1399", "en-US")).thenReturn(new TmdbLookupResult.Found<>(series));
        var next = new ProgressEpisodeDTO(1, 4, "Next", TODAY, 52, null, true);
        when(nextEpisodeResolver.resolveNext(series, "en-US", List.of(), Set.of(), TODAY)).thenReturn(next);

        var result = enricher.enrich(user, List.of(row("1399", 1, 3)), Map.of(), Set.of(), false);

        assertThat(result.get("1399").nextEpisode()).isEqualTo(next);
        verify(tmdbClient, never()).getEpisodeFullDetails("1399", 1, 3, "en-US");
    }

    @Test
    @DisplayName("[enrich] Should Resolve Next Episode Using The UTC Date - When Clock Crosses A Local Date Boundary")
    void shouldResolveNextEpisodeUsingUtcDateWhenClockCrossesALocalDateBoundary() {
        User user = mock(User.class);
        when(user.getPreferredLanguage()).thenReturn("en-US");
        TmdbTvDisplayDetails series = tvDisplay("1399", "Series");
        when(tmdbClient.getTvDisplayDetails("1399", "en-US")).thenReturn(new TmdbLookupResult.Found<>(series));
        SeriesProgressPresentationEnricher fixedClockEnricher =
                new SeriesProgressPresentationEnricher(tmdbClient, nextEpisodeResolver, Runnable::run, CLOCK);

        fixedClockEnricher.enrich(user, List.of(row("1399", null, null)), Map.of(), Set.of(), false);

        verify(nextEpisodeResolver).resolveNext(series, "en-US", List.of(), Set.of(), LocalDate.of(2026, 12, 22));
    }

    @Test
    @DisplayName("[enrich] Should Keep The Row - When Optional TV Presentation Is Not Found")
    void shouldKeepTheRowWhenOptionalTvPresentationIsNotFound() {
        User user = mock(User.class);
        when(user.getPreferredLanguage()).thenReturn("en-US");
        SeriesProgressReadRepository.SeriesProgressCandidate row = row("404", null, null);
        when(tmdbClient.getTvDisplayDetails("404", "en-US"))
                .thenReturn(new TmdbLookupResult.NotFound<>());

        Map<String, SeriesProgressPresentationEnricher.Enrichment> result = enricher.enrich(
                user, List.of(row), Map.of("404", List.of()), Set.of(), true);

        assertThat(result).containsKey("404");
        assertThat(result.get("404").seriesTitle()).isNull();
        assertThat(result.get("404").nextEpisode()).isNull();
    }

    @Test
    @DisplayName("[enrich] Should Resolve Duplicate Series Once - When Multiple Rows Reference The Same Series")
    void shouldDeduplicateRepeatedSeriesWhenMultipleRowsReferenceTheSameSeries() {
        User user = mock(User.class);
        when(user.getPreferredLanguage()).thenReturn("en-US");
        when(tmdbClient.getTvDisplayDetails("101", "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(tvDisplay("101", "Series 101")));

        Map<String, SeriesProgressPresentationEnricher.Enrichment> result = enricher.enrich(
                user, List.of(row("101", null, null), row("101", 1, 2)), Map.of(), Set.of(), false);

        assertThat(result).containsOnlyKeys("101");
        assertThat(result.get("101").seriesTitle()).isEqualTo("Series 101");
        verify(tmdbClient, times(1)).getTvDisplayDetails("101", "en-US");
    }

    @Test
    @DisplayName("[enrich] Should Enrich Siblings When One Lookup Is Unavailable - When Loading Multiple Series")
    void shouldEnrichSiblingWhenOneSeriesLookupIsUnavailable() {
        User user = mock(User.class);
        when(user.getPreferredLanguage()).thenReturn("en-US");
        when(tmdbClient.getTvDisplayDetails("101", "en-US"))
                .thenReturn(new TmdbLookupResult.Unavailable<>());
        when(tmdbClient.getTvDisplayDetails("102", "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(tvDisplay("102", "Series 102")));

        Map<String, SeriesProgressPresentationEnricher.Enrichment> result = enricher.enrich(
                user, List.of(row("101", null, null), row("102", null, null)), Map.of(), Set.of(), false);

        assertThat(result).containsOnlyKeys("101", "102");
        assertThat(result.get("101").seriesTitle()).isNull();
        assertThat(result.get("102").seriesTitle()).isEqualTo("Series 102");
    }

    @Test
    @DisplayName("[enrich] Should Cancel Pending Sibling Lookups - When One Series Lookup Throws")
    void shouldCancelSiblingLookupWhenOneSeriesLookupThrows() {
        User user = mock(User.class);
        when(user.getPreferredLanguage()).thenReturn("en-US");
        List<Runnable> queuedTasks = new ArrayList<>();
        AtomicInteger submissions = new AtomicInteger();
        Executor controlledExecutor = task -> {
            if (submissions.getAndIncrement() == 0) task.run();
            else queuedTasks.add(task);
        };
        SeriesProgressPresentationEnricher controlledEnricher =
                new SeriesProgressPresentationEnricher(tmdbClient, nextEpisodeResolver, controlledExecutor, CLOCK);
        when(tmdbClient.getTvDisplayDetails("100", "en-US"))
                .thenThrow(new IllegalStateException("unexpected lookup failure"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> controlledEnricher.enrich(
                        user, List.of(row("100", null, null), row("101", null, null)), Map.of(), Set.of(), false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("unexpected lookup failure");
        assertThat(queuedTasks).hasSize(1);
        queuedTasks.getFirst().run();

        verify(tmdbClient, never()).getTvDisplayDetails("101", "en-US");
    }

    @Test
    @DisplayName("[enrich] Should Cancel Pending Sibling Lookups - When One Series Lookup Throws Error")
    void shouldCancelSiblingLookupWhenOneSeriesLookupThrowsError() {
        User user = mock(User.class);
        when(user.getPreferredLanguage()).thenReturn("en-US");
        List<Runnable> queuedTasks = new ArrayList<>();
        AtomicInteger submissions = new AtomicInteger();
        Executor controlledExecutor = task -> {
            if (submissions.getAndIncrement() == 0) task.run();
            else queuedTasks.add(task);
        };
        SeriesProgressPresentationEnricher controlledEnricher =
                new SeriesProgressPresentationEnricher(tmdbClient, nextEpisodeResolver, controlledExecutor, CLOCK);
        when(tmdbClient.getTvDisplayDetails("100", "en-US"))
                .thenThrow(new AssertionError("fatal lookup failure"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> controlledEnricher.enrich(
                        user, List.of(row("100", null, null), row("101", null, null)), Map.of(), Set.of(), false))
                .isInstanceOf(AssertionError.class)
                .hasMessage("fatal lookup failure");
        assertThat(queuedTasks).hasSize(1);
        queuedTasks.getFirst().run();

        verify(tmdbClient, never()).getTvDisplayDetails("101", "en-US");
    }

    private static TmdbTvDisplayDetails tvDisplay(String id, String name) {
        return new TmdbTvDisplayDetails(id, name, null, "/poster.jpg", "/backdrop.jpg", List.of());
    }

    private SeriesProgressReadRepository.SeriesProgressCandidate row(
            String seriesTmdbId, Integer lastSeason, Integer lastEpisode) {
        SeriesProgressReadRepository.SeriesProgressCandidate row =
                mock(SeriesProgressReadRepository.SeriesProgressCandidate.class);
        when(row.getSeriesTmdbId()).thenReturn(seriesTmdbId);
        when(row.getLastWatchedSeasonNumber()).thenReturn(lastSeason);
        when(row.getLastWatchedEpisodeNumber()).thenReturn(lastEpisode);
        return row;
    }
}
