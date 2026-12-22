package com.watchwise.watchwise_api.seriesprogress.service.impl;

import com.watchwise.watchwise_api.common.exception.TmdbUnavailableException;
import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvFullDetails;
import com.watchwise.watchwise_api.common.transaction.NewTransactionExecutor;
import com.watchwise.watchwise_api.common.transaction.AdvisoryLock;
import com.watchwise.watchwise_api.common.transaction.RefreshGenerationSequence;
import com.watchwise.watchwise_api.content.service.SeriesRuntimeCalculator;
import com.watchwise.watchwise_api.seriesprogress.entity.SeriesProgressMetadata;
import com.watchwise.watchwise_api.seriesprogress.entity.SeriesProgressSeasonMetadata;
import com.watchwise.watchwise_api.seriesprogress.repository.SeriesProgressMetadataRepository;
import com.watchwise.watchwise_api.seriesprogress.repository.SeriesProgressSeasonMetadataRepository;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressMetadataCalculator;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressMetadataRefreshService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeriesProgressMetadataRefreshServiceImplTest {

    private static final String SERIES_ID = "1399";
    private static final LocalDate TODAY = LocalDate.of(2026, 9, 23);

    @Mock private TmdbClient tmdbClient;
    @Mock private SeriesProgressMetadataRepository metadataRepository;
    @Mock private SeriesProgressSeasonMetadataRepository seasonMetadataRepository;
    @Mock private NewTransactionExecutor newTransactionExecutor;
    @Mock private AdvisoryLock advisoryLock;
    @Mock private RefreshGenerationSequence refreshGenerationSequence;

    private ExecutorService seasonExecutor;
    private ExecutorService refreshExecutor;
    private SeriesProgressMetadataRefreshServiceImpl service;

    @BeforeEach
    void setUp() {
        seasonExecutor = Executors.newFixedThreadPool(4);
        refreshExecutor = Executors.newFixedThreadPool(2);
        AtomicLong generations = new AtomicLong(1);
        lenient().when(refreshGenerationSequence.next()).thenAnswer(invocation -> generations.getAndIncrement());
        lenient().when(newTransactionExecutor.runInNewTransaction(any())).thenAnswer(invocation ->
                ((java.util.function.Supplier<?>) invocation.getArgument(0)).get());
        service = new SeriesProgressMetadataRefreshServiceImpl(
                tmdbClient,
                metadataRepository,
                seasonMetadataRepository,
                new SeriesProgressMetadataCalculator(new SeriesRuntimeCalculator()),
                seasonExecutor,
                refreshExecutor,
                newTransactionExecutor,
                advisoryLock,
                refreshGenerationSequence);
        lenient().when(metadataRepository.findById(SERIES_ID)).thenReturn(Optional.empty());
        lenient().when(seasonMetadataRepository.findAllBySeriesTmdbIdIn(anyCollection())).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        seasonExecutor.shutdownNow();
        refreshExecutor.shutdownNow();
    }

    @Test
    @DisplayName("[refresh] Loads TV Once And Each Positive Season Once")
    void shouldLoadTvOnceAndEachPositiveSeasonOnce() {
        TmdbTvFullDetails details = tv(
                summary(0), summary(2), summary(1), summary(2));
        when(tmdbClient.getSeasonFullDetails(SERIES_ID, 1, "en-US"))
                .thenReturn(found(season(1, episode(1, "2026-09-01", 40))));
        when(tmdbClient.getSeasonFullDetails(SERIES_ID, 2, "en-US"))
                .thenReturn(found(season(2, episode(1, "2026-09-02", 50))));

        SeriesProgressMetadataRefreshService.Snapshot result = service.refresh(SERIES_ID, details, TODAY);

        assertThat(result.series().regularReleasedEpisodeCount()).isEqualTo(2);
        assertThat(result.series().totalKnownRuntime()).isEqualTo(90);
        assertThat(result.series().knownRuntimeEpisodeCount()).isEqualTo(2);
        assertThat(result.seasons()).extracting(SeriesProgressMetadataRefreshService.SeasonSnapshot::seasonNumber)
                .containsExactly(1, 2);
        verify(tmdbClient, never()).getTvFullDetails(anyString(), anyString());
        verify(tmdbClient, times(1)).getSeasonFullDetails(SERIES_ID, 1, "en-US");
        verify(tmdbClient, times(1)).getSeasonFullDetails(SERIES_ID, 2, "en-US");
        verify(seasonMetadataRepository, never()).findBySeriesTmdbIdAndSeasonNumber(anyString(), anyInt());
    }

    @Test
    @DisplayName("[refreshIfMissingOrExpired] Looks Up Tv Once And Each Positive Season Once")
    void shouldLookUpTvOnceAndEachPositiveSeasonOnceWhenSnapshotIsMissing() {
        when(tmdbClient.getTvFullDetails(SERIES_ID, "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(tv(summary(0), summary(2), summary(1), summary(2))));
        when(tmdbClient.getSeasonFullDetails(SERIES_ID, 1, "en-US"))
                .thenReturn(found(season(1, episode(1, "2026-09-01", 40))));
        when(tmdbClient.getSeasonFullDetails(SERIES_ID, 2, "en-US"))
                .thenReturn(found(season(2, episode(1, "2026-09-02", 50))));

        SeriesProgressMetadataRefreshService.Snapshot result =
                service.refreshIfMissingOrExpired(SERIES_ID, TODAY);

        assertThat(result.series().regularReleasedEpisodeCount()).isEqualTo(2);
        assertThat(result.series().totalKnownRuntime()).isEqualTo(90);
        verify(tmdbClient, times(1)).getTvFullDetails(SERIES_ID, "en-US");
        verify(tmdbClient, times(1)).getSeasonFullDetails(SERIES_ID, 1, "en-US");
        verify(tmdbClient, times(1)).getSeasonFullDetails(SERIES_ID, 2, "en-US");
    }

    @Test
    @DisplayName("[refreshIfMissingOrExpired] Rejects TV Details For A Different Series")
    void shouldRejectMismatchedTvDetailsFromLookup() {
        when(tmdbClient.getTvFullDetails(SERIES_ID, "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(tv("different", summary(1))));

        assertThatThrownBy(() -> service.refreshIfMissingOrExpired(SERIES_ID, TODAY))
                .isInstanceOf(TmdbUnavailableException.class);
        verifyNoSeasonFetches();
        verify(metadataRepository, never()).save(any(SeriesProgressMetadata.class));
    }

    @Test
    @DisplayName("[refresh] Fetches Regular Seasons Concurrently Through The Bounded Executor")
    void shouldFetchRegularSeasonsConcurrentlyThroughBoundedExecutor() throws Exception {
        CountDownLatch seasonsStarted = new CountDownLatch(2);
        CountDownLatch releaseSeasons = new CountDownLatch(1);
        when(tmdbClient.getSeasonFullDetails(anyString(), anyInt(), eq("en-US")))
                .thenAnswer(invocation -> {
                    int seasonNumber = invocation.getArgument(1);
                    seasonsStarted.countDown();
                    releaseSeasons.await(5, TimeUnit.SECONDS);
                    return found(season(seasonNumber, episode(1, "2026-09-01", 40)));
                });

        ExecutorService caller = Executors.newSingleThreadExecutor();
        try {
            var refresh = caller.submit(() -> service.refresh(SERIES_ID, tv(summary(1), summary(2)), TODAY));
            boolean bothSeasonsStarted = seasonsStarted.await(1, TimeUnit.SECONDS);
            releaseSeasons.countDown();

            assertThat(bothSeasonsStarted).as("all regular season lookups should be submitted before joining").isTrue();
            refresh.get(5, TimeUnit.SECONDS);
        } finally {
            releaseSeasons.countDown();
            caller.shutdownNow();
        }
    }

    @Test
    @DisplayName("[refresh] Excludes Future Undated And Special Episodes")
    void shouldExcludeFutureUndatedAndSpecialEpisodes() {
        TmdbTvFullDetails details = tv(summary(1));
        when(tmdbClient.getSeasonFullDetails(SERIES_ID, 1, "en-US"))
                .thenReturn(found(season(1,
                        episode(0, "2026-09-01", 10),
                        episode(1, "2026-09-22", 40),
                        episode(2, "2026-09-24", 50),
                        episode(3, null, 60))));

        SeriesProgressMetadataRefreshService.Snapshot result = service.refresh(SERIES_ID, details, TODAY);

        assertThat(result.series().regularReleasedEpisodeCount()).isEqualTo(1);
        assertThat(result.series().totalKnownRuntime()).isEqualTo(40);
        assertThat(result.series().lastReleasedEpisodeDate()).isEqualTo(LocalDate.of(2026, 9, 22));
    }

    @Test
    @DisplayName("[refresh] Publishes Episode Metrics With Null Runtime When Runtime Is Incomplete")
    void shouldPublishEpisodeMetricsWithNullRuntimeWhenRuntimeIsIncomplete() {
        SeriesProgressMetadata existing = storedMetadata(LocalDateTime.of(2026, 9, 1, 10, 0));
        when(metadataRepository.findById(SERIES_ID)).thenReturn(Optional.of(existing));
        when(seasonMetadataRepository.findAllBySeriesTmdbIdIn(anyCollection())).thenReturn(List.of());
        when(tmdbClient.getSeasonFullDetails(SERIES_ID, 1, "en-US"))
                .thenReturn(found(season(1,
                        episode(1, "2026-09-01", null),
                        episode(2, "2026-09-02", 40))));

        SeriesProgressMetadataRefreshService.Snapshot result = service.refresh(SERIES_ID, tv(summary(1)), TODAY);

        assertThat(result.series().regularReleasedEpisodeCount()).isEqualTo(2);
        assertThat(result.series().knownRuntimeEpisodeCount()).isEqualTo(1);
        assertThat(result.series().totalKnownRuntime()).isNull();
        assertThat(result.series().lastReleasedEpisodeDate()).isEqualTo(LocalDate.of(2026, 9, 2));
        verify(metadataRepository).save(argThat(metadata ->
                metadata.getTotalKnownRuntime() == null && metadata.getRuntimeVerifiedAt() == null));
        verify(seasonMetadataRepository).deleteAllBySeriesTmdbIdIn(List.of(SERIES_ID));
        verify(seasonMetadataRepository).saveAll(argThat(seasons -> {
            SeriesProgressSeasonMetadata season = (SeriesProgressSeasonMetadata) seasons.iterator().next();
            return season.getTotalKnownRuntime() == null;
        }));
    }

    @Test
    @DisplayName("[refreshIfMissingOrExpired] Uses A Fresh Snapshot Without TMDB")
    void shouldUseFreshSnapshotWithoutTmdb() {
        SeriesProgressMetadata fresh = storedMetadata(TODAY.atTime(8, 0));
        when(metadataRepository.findById(SERIES_ID)).thenReturn(Optional.of(fresh));
        when(seasonMetadataRepository.findAllBySeriesTmdbIdIn(List.of(SERIES_ID)))
                .thenReturn(List.of(seasonProjection(1, TODAY.atTime(8, 0))));

        SeriesProgressMetadataRefreshService.Snapshot result =
                service.refreshIfMissingOrExpired(SERIES_ID, TODAY);

        assertThat(result.series().seriesTmdbId()).isEqualTo(SERIES_ID);
        assertThat(result.seasons()).extracting(SeriesProgressMetadataRefreshService.SeasonSnapshot::seasonNumber)
                .containsExactly(1);
        verify(tmdbClient, never()).getTvFullDetails(anyString(), anyString());
        verifyNoSeasonFetches();
    }

    @Test
    @DisplayName("[getSnapshotsForRead] Uses A Same-Day Runtime-Incomplete Snapshot Without TMDB")
    void shouldUseSameDayRuntimeIncompleteSnapshotWithoutTmdb() {
        SeriesProgressMetadata incomplete = storedMetadata(TODAY.atTime(8, 0)).toBuilder()
                .totalKnownRuntime(null)
                .knownRuntimeEpisodeCount(1)
                .runtimeVerifiedAt(null)
                .build();
        when(metadataRepository.findAllBySeriesTmdbIdIn(List.of(SERIES_ID)))
                .thenReturn(List.of(metadataProjection(incomplete)));
        when(seasonMetadataRepository.findAllBySeriesTmdbIdIn(List.of(SERIES_ID)))
                .thenReturn(List.of(seasonProjection(1, incomplete.getRefreshedAt())));

        SeriesProgressMetadataRefreshService.Snapshot result = service
                .getSnapshotsForRead(List.of(SERIES_ID), TODAY)
                .get(SERIES_ID);

        assertThat(result.series().regularReleasedEpisodeCount()).isEqualTo(2);
        assertThat(result.series().knownRuntimeEpisodeCount()).isEqualTo(1);
        assertThat(result.series().totalKnownRuntime()).isNull();
        verifyNoInteractions(tmdbClient);
        verify(metadataRepository, never()).save(any(SeriesProgressMetadata.class));
    }

    @Test
    @DisplayName("[getSnapshotsForRead] Reads Series And Season Snapshots In One Batch")
    void shouldReadSeriesAndSeasonSnapshotsInOneBatch() {
        String secondSeriesId = "1400";
        SeriesProgressMetadata first = storedMetadata(TODAY.atTime(8, 0));
        SeriesProgressMetadata second = storedMetadata(TODAY.atTime(8, 0)).toBuilder()
                .seriesTmdbId(secondSeriesId)
                .build();
        when(metadataRepository.findAllBySeriesTmdbIdIn(List.of(SERIES_ID, secondSeriesId)))
                .thenReturn(List.of(metadataProjection(first), metadataProjection(second)));
        when(seasonMetadataRepository.findAllBySeriesTmdbIdIn(List.of(SERIES_ID, secondSeriesId)))
                .thenReturn(List.of(
                        seasonProjection(SERIES_ID, 1, first.getRefreshedAt()),
                        seasonProjection(secondSeriesId, 1, second.getRefreshedAt())));

        var snapshots = service.getSnapshotsForRead(List.of(SERIES_ID, secondSeriesId), TODAY);

        assertThat(snapshots).containsOnlyKeys(SERIES_ID, secondSeriesId);
        verify(metadataRepository, times(1)).findAllBySeriesTmdbIdIn(List.of(SERIES_ID, secondSeriesId));
        verify(seasonMetadataRepository, times(1)).findAllBySeriesTmdbIdIn(List.of(SERIES_ID, secondSeriesId));
        verify(metadataRepository, never()).findById(anyString());
        verifyNoInteractions(tmdbClient);
    }

    @Test
    @DisplayName("[getCachedSnapshotsAndWarmAsync] Should Return Persisted Snapshots Without Waiting - When A Snapshot Is Missing")
    void shouldReturnCachedSnapshotsAndWarmMissingSeriesWithoutWaiting() throws Exception {
        CountDownLatch refreshStarted = new CountDownLatch(1);
        CountDownLatch releaseRefresh = new CountDownLatch(1);
        when(metadataRepository.findAllBySeriesTmdbIdIn(List.of(SERIES_ID))).thenReturn(List.of());
        when(seasonMetadataRepository.findAllBySeriesTmdbIdIn(List.of(SERIES_ID))).thenReturn(List.of());
        when(tmdbClient.getTvFullDetails(SERIES_ID, "en-US")).thenAnswer(invocation -> {
            refreshStarted.countDown();
            releaseRefresh.await(5, TimeUnit.SECONDS);
            return new TmdbLookupResult.Unavailable<>();
        });

        long startedAt = System.nanoTime();
        var snapshots = service.getCachedSnapshotsAndWarmAsync(List.of(SERIES_ID), TODAY);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);

        assertThat(snapshots).isEmpty();
        assertThat(elapsedMillis).isLessThan(500);
        assertThat(refreshStarted.await(1, TimeUnit.SECONDS)).isTrue();
        releaseRefresh.countDown();
        verify(tmdbClient, timeout(1000)).getTvFullDetails(SERIES_ID, "en-US");
        refreshExecutor.shutdown();
        assertThat(refreshExecutor.awaitTermination(1, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @DisplayName("[getSnapshotsForRead] Returns A Stale Snapshot Before Background Refresh Completes")
    void shouldReturnStaleSnapshotWithoutWaitingForBackgroundRefresh() throws Exception {
        SeriesProgressMetadata stale = storedMetadata(TODAY.minusDays(2).atTime(8, 0));
        CountDownLatch refreshStarted = new CountDownLatch(1);
        CountDownLatch releaseRefresh = new CountDownLatch(1);
        when(metadataRepository.findAllBySeriesTmdbIdIn(List.of(SERIES_ID)))
                .thenReturn(List.of(metadataProjection(stale)));
        when(seasonMetadataRepository.findAllBySeriesTmdbIdIn(List.of(SERIES_ID)))
                .thenReturn(List.of(seasonProjection(SERIES_ID, 1, stale.getRefreshedAt())));
        when(tmdbClient.getTvFullDetails(SERIES_ID, "en-US"))
                .thenAnswer(invocation -> {
                    refreshStarted.countDown();
                    releaseRefresh.await(5, TimeUnit.SECONDS);
                    return new TmdbLookupResult.Found<>(tv(summary(1)));
                });
        when(tmdbClient.getSeasonFullDetails(SERIES_ID, 1, "en-US"))
                .thenReturn(found(season(1, episode(1, "2026-09-23", 40))));

        long startedAt = System.nanoTime();
        SeriesProgressMetadataRefreshService.Snapshot result = service
                .getSnapshotsForRead(List.of(SERIES_ID), TODAY)
                .get(SERIES_ID);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);

        assertThat(result.series().totalKnownRuntime()).isEqualTo(100);
        assertThat(elapsedMillis).isLessThan(500);
        assertThat(refreshStarted.await(1, TimeUnit.SECONDS)).isTrue();
        releaseRefresh.countDown();
        verify(metadataRepository, timeout(1000)).save(any(SeriesProgressMetadata.class));
    }

    @Test
    @DisplayName("[refresh] Preserves A Valid Snapshot When TMDB Seasons Are Missing")
    void shouldPreserveValidSnapshotWhenTmdbSeasonsAreMissing() {
        SeriesProgressMetadata previous = storedMetadata(TODAY.minusDays(2).atTime(8, 0));
        when(metadataRepository.findById(SERIES_ID)).thenReturn(Optional.of(previous));
        when(seasonMetadataRepository.findAllBySeriesTmdbIdIn(List.of(SERIES_ID)))
                .thenReturn(List.of(seasonProjection(SERIES_ID, 1, previous.getRefreshedAt())));

        SeriesProgressMetadataRefreshService.Snapshot result = service
                .refresh(SERIES_ID, tvWithNullSeasons(), TODAY);

        assertThat(result.series().totalKnownRuntime()).isEqualTo(100);
        assertThat(result.series().runtimeVerifiedAt()).isEqualTo(previous.getRuntimeVerifiedAt());
        verify(metadataRepository, never()).save(any(SeriesProgressMetadata.class));
        verify(seasonMetadataRepository, never()).deleteAllBySeriesTmdbIdIn(anyCollection());
    }

    @Test
    @DisplayName("[getSnapshotsForRead] Does Not Retry A Failed Runtime Refresh On Every Request")
    void shouldNotRetryFailedRuntimeRefreshOnEveryRequest() throws Exception {
        SeriesProgressMetadata previous = storedMetadata(TODAY.minusDays(2).atTime(8, 0));
        when(metadataRepository.findAllBySeriesTmdbIdIn(List.of(SERIES_ID)))
                .thenReturn(List.of(metadataProjection(previous)));
        when(seasonMetadataRepository.findAllBySeriesTmdbIdIn(List.of(SERIES_ID)))
                .thenReturn(List.of(seasonProjection(SERIES_ID, 1, previous.getRefreshedAt())));
        when(tmdbClient.getTvFullDetails(SERIES_ID, "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(tvWithNullSeasons()));

        service.getSnapshotsForRead(List.of(SERIES_ID), TODAY);
        verify(tmdbClient, timeout(1000)).getTvFullDetails(SERIES_ID, "en-US");

        service.getSnapshotsForRead(List.of(SERIES_ID), TODAY);

        verify(tmdbClient, times(1)).getTvFullDetails(SERIES_ID, "en-US");
    }

    @Test
    @DisplayName("[refreshIfMissingOrExpired] Stale Calls Share One Refresh")
    void shouldShareOneRefreshForConcurrentStaleCalls() throws Exception {
        LocalDate requestToday = LocalDate.now();
        SeriesProgressMetadata stale = storedMetadata(TODAY.minusDays(2).atTime(8, 0));
        AtomicReference<SeriesProgressMetadata> stored = new AtomicReference<>(stale);
        CountDownLatch firstTvLookupStarted = new CountDownLatch(1);
        CountDownLatch allowFirstTvLookup = new CountDownLatch(1);
        when(metadataRepository.findById(SERIES_ID)).thenAnswer(invocation -> Optional.of(stored.get()));
        when(metadataRepository.save(any(SeriesProgressMetadata.class))).thenAnswer(invocation -> {
            SeriesProgressMetadata refreshed = invocation.getArgument(0);
            stored.set(refreshed);
            return refreshed;
        });
        when(seasonMetadataRepository.findAllBySeriesTmdbIdIn(anyCollection())).thenReturn(List.of());
        when(tmdbClient.getTvFullDetails(SERIES_ID, "en-US"))
                .thenAnswer(invocation -> {
                    firstTvLookupStarted.countDown();
                    allowFirstTvLookup.await(5, TimeUnit.SECONDS);
                    return new TmdbLookupResult.Found<>(tv(summary(1)));
                });
        when(tmdbClient.getSeasonFullDetails(SERIES_ID, 1, "en-US"))
                .thenReturn(found(season(1, episode(1, "2026-09-01", 40))));

        var callers = Executors.newFixedThreadPool(2);
        try {
            var first = callers.submit(() -> service.refreshIfMissingOrExpired(SERIES_ID, requestToday));
            assertThat(firstTvLookupStarted.await(1, TimeUnit.SECONDS)).isTrue();
            var secondThread = new AtomicReference<Thread>();
            var second = callers.submit(() -> {
                secondThread.set(Thread.currentThread());
                return service.refreshIfMissingOrExpired(SERIES_ID, requestToday);
            });
            waitForSharedRefresh(List.of(secondThread));
            allowFirstTvLookup.countDown();
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
        } finally {
            allowFirstTvLookup.countDown();
            callers.shutdownNow();
        }

        verify(tmdbClient, times(1)).getTvFullDetails(SERIES_ID, "en-US");
        verify(tmdbClient, times(1)).getSeasonFullDetails(SERIES_ID, 1, "en-US");
    }

    @Test
    @DisplayName("[refreshIfMissingOrExpired] Shares A Failed Refresh And Preserves Stale Snapshot")
    void shouldShareFailedRefreshAndPreserveStaleSnapshotConcurrently() throws Exception {
        SeriesProgressMetadata stale = storedMetadata(TODAY.minusDays(2).atTime(8, 0));
        when(metadataRepository.findById(SERIES_ID)).thenReturn(Optional.of(stale));
        when(seasonMetadataRepository.findAllBySeriesTmdbIdIn(List.of(SERIES_ID)))
                .thenReturn(List.of(seasonProjection(1, stale.getRefreshedAt())));
        CountDownLatch tvLookupStarted = new CountDownLatch(1);
        CountDownLatch releaseTvLookup = new CountDownLatch(1);
        when(tmdbClient.getTvFullDetails(SERIES_ID, "en-US"))
                .thenAnswer(invocation -> {
                    tvLookupStarted.countDown();
                    releaseTvLookup.await(5, TimeUnit.SECONDS);
                    return new TmdbLookupResult.Found<>(tv(summary(1)));
                });
        when(tmdbClient.getSeasonFullDetails(SERIES_ID, 1, "en-US"))
                .thenReturn(new TmdbLookupResult.Unavailable<>());

        var callers = Executors.newFixedThreadPool(2);
        try {
            var first = callers.submit(() -> service.refreshIfMissingOrExpired(SERIES_ID, TODAY));
            assertThat(tvLookupStarted.await(1, TimeUnit.SECONDS)).isTrue();
            var secondThread = new AtomicReference<Thread>();
            var second = callers.submit(() -> {
                secondThread.set(Thread.currentThread());
                return service.refreshIfMissingOrExpired(SERIES_ID, TODAY);
            });
            waitForSharedRefresh(List.of(secondThread));
            releaseTvLookup.countDown();

            assertThat(first.get(5, TimeUnit.SECONDS).series().totalKnownRuntime()).isEqualTo(100);
            assertThat(second.get(5, TimeUnit.SECONDS).series().totalKnownRuntime()).isEqualTo(100);
        } finally {
            releaseTvLookup.countDown();
            callers.shutdownNow();
        }

        verify(tmdbClient, times(1)).getTvFullDetails(SERIES_ID, "en-US");
        verify(tmdbClient, times(1)).getSeasonFullDetails(SERIES_ID, 1, "en-US");
        verify(metadataRepository, never()).save(any(SeriesProgressMetadata.class));
        verify(seasonMetadataRepository, never()).deleteAllBySeriesTmdbIdIn(anyCollection());
        verify(seasonMetadataRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[refreshIfMissingOrExpired] Preserves Stale Snapshot When A Season Is Not Found")
    void shouldPreserveStaleSnapshotWhenSeasonIsNotFound() {
        SeriesProgressMetadata stale = storedMetadata(TODAY.minusDays(2).atTime(8, 0));
        when(metadataRepository.findById(SERIES_ID)).thenReturn(Optional.of(stale));
        when(seasonMetadataRepository.findAllBySeriesTmdbIdIn(List.of(SERIES_ID)))
                .thenReturn(List.of(seasonProjection(1, stale.getRefreshedAt())));
        when(tmdbClient.getTvFullDetails(SERIES_ID, "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(tv(summary(1))));
        when(tmdbClient.getSeasonFullDetails(SERIES_ID, 1, "en-US"))
                .thenReturn(new TmdbLookupResult.NotFound<>());

        SeriesProgressMetadataRefreshService.Snapshot result =
                service.refreshIfMissingOrExpired(SERIES_ID, TODAY);

        assertThat(result.series().totalKnownRuntime()).isEqualTo(100);
        verify(metadataRepository, never()).save(any(SeriesProgressMetadata.class));
        verify(seasonMetadataRepository, never()).deleteAllBySeriesTmdbIdIn(anyCollection());
        verify(seasonMetadataRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[refresh] Rejects TV Details For A Different Series")
    void shouldRejectTvDetailsForDifferentSeries() {
        assertThatThrownBy(() -> service.refresh(SERIES_ID, tv("different", summary(1)), TODAY))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not match");
    }

    @Test
    @DisplayName("[refreshIfMissingOrExpired] Fails When Cold TV Lookup Is Unavailable")
    void shouldFailWhenColdTvLookupIsUnavailable() {
        when(tmdbClient.getTvFullDetails(SERIES_ID, "en-US"))
                .thenReturn(new TmdbLookupResult.Unavailable<>());

        assertThatThrownBy(() -> service.refreshIfMissingOrExpired(SERIES_ID, TODAY))
                .isInstanceOf(TmdbUnavailableException.class);
        verify(metadataRepository, never()).save(any(SeriesProgressMetadata.class));
    }

    @Test
    @DisplayName("[refreshIfMissingOrExpired] Shares A Cold TMDB Failure Between Concurrent Callers")
    void shouldShareColdTmdbFailureConcurrently() throws Exception {
        CountDownLatch tvLookupStarted = new CountDownLatch(1);
        CountDownLatch releaseTvLookup = new CountDownLatch(1);
        TmdbUnavailableException unavailable = new TmdbUnavailableException("TMDB is currently unavailable");
        when(tmdbClient.getTvFullDetails(SERIES_ID, "en-US"))
                .thenAnswer(invocation -> {
                    tvLookupStarted.countDown();
                    releaseTvLookup.await(5, TimeUnit.SECONDS);
                    throw unavailable;
                });

        ExecutorService callers = Executors.newFixedThreadPool(2);
        var firstThread = new AtomicReference<Thread>();
        var secondThread = new AtomicReference<Thread>();
        CyclicBarrier start = new CyclicBarrier(2);
        try {
            Future<SeriesProgressMetadataRefreshService.Snapshot> first =
                    callers.submit(() -> {
                        firstThread.set(Thread.currentThread());
                        start.await();
                        return service.refreshIfMissingOrExpired(SERIES_ID, TODAY);
                    });
            Future<SeriesProgressMetadataRefreshService.Snapshot> second =
                    callers.submit(() -> {
                        secondThread.set(Thread.currentThread());
                        start.await();
                        return service.refreshIfMissingOrExpired(SERIES_ID, TODAY);
                    });
            assertThat(tvLookupStarted.await(1, TimeUnit.SECONDS)).isTrue();
            waitForSharedRefresh(List.of(firstThread, secondThread));
            releaseTvLookup.countDown();

            Throwable firstFailure = failureOf(first);
            Throwable secondFailure = failureOf(second);
            assertThat(firstFailure).isSameAs(unavailable);
            assertThat(secondFailure).isSameAs(unavailable);
        } finally {
            releaseTvLookup.countDown();
            callers.shutdownNow();
        }

        verify(tmdbClient, times(1)).getTvFullDetails(SERIES_ID, "en-US");
        verify(metadataRepository, never()).save(any(SeriesProgressMetadata.class));
    }

    private void waitForSharedRefresh(List<AtomicReference<Thread>> callers) {
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(3)).until(() -> callers.stream()
                .map(AtomicReference::get)
                .filter(java.util.Objects::nonNull)
                .flatMap(caller -> java.util.Arrays.stream(caller.getStackTrace()))
                .anyMatch(frame -> frame.getClassName().equals("java.util.concurrent.CompletableFuture")
                        && frame.getMethodName().equals("join")));
    }

    @Test
    void olderSeasonRefreshFinishingLastCannotReplaceNewerSnapshotOrSeasonSet() throws Exception {
        AtomicReference<SeriesProgressMetadata> storedMetadata = new AtomicReference<>();
        AtomicReference<List<SeriesProgressSeasonMetadata>> storedSeasons = new AtomicReference<>(List.of());
        CountDownLatch olderSeasonStarted = new CountDownLatch(1);
        CountDownLatch releaseOlderSeason = new CountDownLatch(1);
        when(metadataRepository.findById(SERIES_ID))
                .thenAnswer(invocation -> Optional.ofNullable(storedMetadata.get()));
        doAnswer(invocation -> {
            SeriesProgressMetadata saved = invocation.getArgument(0);
            storedMetadata.set(saved);
            return saved;
        }).when(metadataRepository).save(any());
        doAnswer(invocation -> {
            storedSeasons.set(List.of());
            return null;
        }).when(seasonMetadataRepository).deleteAllBySeriesTmdbIdIn(anyCollection());
        doAnswer(invocation -> {
            List<SeriesProgressSeasonMetadata> saved = invocation.getArgument(0);
            storedSeasons.set(List.copyOf(saved));
            return saved;
        }).when(seasonMetadataRepository).saveAll(any());
        when(tmdbClient.getSeasonFullDetails(SERIES_ID, 1, "en-US")).thenAnswer(invocation -> {
            olderSeasonStarted.countDown();
            assertThat(releaseOlderSeason.await(5, TimeUnit.SECONDS)).isTrue();
            return found(season(1, episode(1, "2026-09-01", 35)));
        });
        when(tmdbClient.getSeasonFullDetails(SERIES_ID, 2, "en-US"))
                .thenReturn(found(season(2, episode(1, "2026-09-02", 70))));

        SeriesProgressMetadataRefreshServiceImpl anotherInstance = new SeriesProgressMetadataRefreshServiceImpl(
                tmdbClient, metadataRepository, seasonMetadataRepository,
                new SeriesProgressMetadataCalculator(new SeriesRuntimeCalculator()),
                seasonExecutor, refreshExecutor, newTransactionExecutor, advisoryLock, refreshGenerationSequence);
        ExecutorService olderCall = Executors.newSingleThreadExecutor();
        try {
            Future<SeriesProgressMetadataRefreshService.Snapshot> stale = olderCall.submit(
                    () -> service.refresh(SERIES_ID, tv(summary(1)), TODAY));
            assertThat(olderSeasonStarted.await(5, TimeUnit.SECONDS)).isTrue();
            anotherInstance.refresh(SERIES_ID, tv(summary(2)), TODAY);
            assertThat(storedSeasons.get()).extracting(SeriesProgressSeasonMetadata::getSeasonNumber)
                    .containsExactly(2);
            assertThat(storedMetadata.get().getTotalKnownRuntime()).isEqualTo(70);

            releaseOlderSeason.countDown();
            stale.get(5, TimeUnit.SECONDS);
        } finally {
            releaseOlderSeason.countDown();
            olderCall.shutdownNow();
        }

        assertThat(storedSeasons.get()).extracting(SeriesProgressSeasonMetadata::getSeasonNumber)
                .containsExactly(2);
        assertThat(storedMetadata.get().getTotalKnownRuntime()).isEqualTo(70);
    }

    private static Throwable failureOf(Future<?> future) throws Exception {
        try {
            future.get(5, TimeUnit.SECONDS);
            throw new AssertionError("Expected the future to fail");
        } catch (ExecutionException exception) {
            return exception.getCause();
        }
    }

    private void verifyNoSeasonFetches() {
        verify(tmdbClient, never()).getSeasonFullDetails(anyString(), anyInt(), anyString());
    }

    private static SeriesProgressMetadata storedMetadata(LocalDateTime refreshedAt) {
        return SeriesProgressMetadata.builder()
                .seriesTmdbId(SERIES_ID)
                .regularReleasedEpisodeCount(2)
                .totalKnownRuntime(100)
                .knownRuntimeEpisodeCount(2)
                .lastReleasedEpisodeDate(LocalDate.of(2026, 9, 2))
                .refreshedAt(refreshedAt)
                .runtimeVerifiedAt(refreshedAt)
                .build();
    }

    private static SeriesProgressMetadataRepository.SeriesProgressMetadataProjection metadataProjection(
            SeriesProgressMetadata metadata) {
        return new SeriesProgressMetadataRepository.SeriesProgressMetadataProjection() {
            public String getSeriesTmdbId() { return metadata.getSeriesTmdbId(); }
            public Integer getRegularReleasedEpisodeCount() { return metadata.getRegularReleasedEpisodeCount(); }
            public Integer getTotalKnownRuntime() { return metadata.getTotalKnownRuntime(); }
            public Integer getKnownRuntimeEpisodeCount() { return metadata.getKnownRuntimeEpisodeCount(); }
            public LocalDate getLastReleasedEpisodeDate() { return metadata.getLastReleasedEpisodeDate(); }
            public LocalDateTime getRefreshedAt() { return metadata.getRefreshedAt(); }
            public LocalDateTime getRuntimeVerifiedAt() { return metadata.getRuntimeVerifiedAt(); }
        };
    }

    private static SeriesProgressSeasonMetadataRepository.SeriesProgressSeasonMetadataProjection seasonProjection(
            int seasonNumber, LocalDateTime refreshedAt) {
        return seasonProjection(SERIES_ID, seasonNumber, refreshedAt);
    }

    private static SeriesProgressSeasonMetadataRepository.SeriesProgressSeasonMetadataProjection seasonProjection(
            String seriesTmdbId, int seasonNumber, LocalDateTime refreshedAt) {
        return new SeriesProgressSeasonMetadataRepository.SeriesProgressSeasonMetadataProjection() {
            public String getSeriesTmdbId() { return seriesTmdbId; }
            public Integer getSeasonNumber() { return seasonNumber; }
            public Integer getRegularReleasedEpisodeCount() { return 1; }
            public Integer getTotalKnownRuntime() { return 40; }
            public Integer getKnownRuntimeEpisodeCount() { return 1; }
            public LocalDate getLastReleasedEpisodeDate() { return LocalDate.of(2026, 9, 1); }
            public LocalDateTime getRefreshedAt() { return refreshedAt; }
        };
    }

    private static TmdbLookupResult<TmdbSeasonFullDetails> found(TmdbSeasonFullDetails season) {
        return new TmdbLookupResult.Found<>(season);
    }

    private static TmdbTvFullDetails tv(TmdbSeasonSummary... summaries) {
        return tv(SERIES_ID, summaries);
    }

    private static TmdbTvFullDetails tv(String seriesId, TmdbSeasonSummary... summaries) {
        return new TmdbTvFullDetails(
                seriesId, null, null, null, null, null, null, null, null, null, null,
                List.of(summaries), null, null, null, null, null, null, null, null, null, null);
    }

    private static TmdbTvFullDetails tvWithNullSeasons() {
        return new TmdbTvFullDetails(
                SERIES_ID, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null);
    }

    @Test
    void shouldRejectSeasonReturnedForDifferentNumber() {
        assertInvalidSeason(season(2, episode(1, "2026-09-01", 40)));
    }

    @Test
    void shouldRejectDuplicateEpisodeCoordinate() {
        assertInvalidSeason(season(1,
                episode(1, "2026-09-01", 40), episode(1, "2026-09-01", 40)));
    }

    @Test
    void shouldRejectAbsentOrInvalidEpisodeCoordinate() {
        assertInvalidSeason(season(1, episode(-1, "2026-09-01", 40)));
    }

    @Test
    void shouldRejectNullEpisodeEntry() {
        assertInvalidSeason(season(1, (TmdbEpisodeSummary) null));
    }

    @Test
    void shouldRejectWrongEpisodeParentFromJson() {
        assertInvalidSeason(season(1, episodeJson(1, 123, 2, Integer.parseInt(SERIES_ID))));
    }

    @Test
    void shouldRejectWrongEpisodeShowFromJson() {
        assertInvalidSeason(season(1, episodeJson(1, 123, 1, Integer.parseInt(SERIES_ID) + 1)));
    }

    @Test
    void shouldRejectEpisodeIdReusedAtTwoCoordinatesFromJson() {
        int show = Integer.parseInt(SERIES_ID);
        assertInvalidSeason(season(1, episodeJson(1, 123, 1, show), episodeJson(3, 123, 1, show)));
    }

    @Test
    void shouldRejectNonPositiveEpisodeIdFromJson() {
        assertInvalidSeason(season(1, episodeJson(1, -123, 1, Integer.parseInt(SERIES_ID))));
    }

    @Test
    void shouldAcceptGapsAndAbsentOptionalIdentityFields() {
        when(tmdbClient.getTvFullDetails(SERIES_ID, "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(tv(summary(0), summary(1))));
        when(tmdbClient.getSeasonFullDetails(SERIES_ID, 1, "en-US")).thenReturn(found(season(1,
                episode(1, "2026-09-01", null), episodeJson(8, 123, 1, Integer.parseInt(SERIES_ID)))));

        var snapshot = service.refreshIfMissingOrExpired(SERIES_ID, TODAY);

        assertThat(snapshot.series().regularReleasedEpisodeCount()).isEqualTo(2);
        assertThat(snapshot.series().totalKnownRuntime()).isNull();
        verify(tmdbClient, never()).getSeasonFullDetails(SERIES_ID, 0, "en-US");
    }

    private void assertInvalidSeason(TmdbSeasonFullDetails details) {
        when(tmdbClient.getTvFullDetails(SERIES_ID, "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(tv(summary(1))));
        when(tmdbClient.getSeasonFullDetails(SERIES_ID, 1, "en-US")).thenReturn(found(details));

        assertThatThrownBy(() -> service.refreshIfMissingOrExpired(SERIES_ID, TODAY))
                .isInstanceOf(TmdbUnavailableException.class);
        verify(metadataRepository, never()).save(any(SeriesProgressMetadata.class));
        verify(seasonMetadataRepository, never()).deleteAllBySeriesTmdbIdIn(any());
    }

    private static TmdbEpisodeSummary episodeJson(int number, int id, int season, int show) {
        return new tools.jackson.databind.ObjectMapper().readValue("""
                {"episode_number":%d,"id":%d,"season_number":%d,"show_id":%d,"air_date":"2026-09-01"}
                """.formatted(number, id, season, show), TmdbEpisodeSummary.class);
    }

    private static TmdbSeasonSummary summary(int seasonNumber) {
        return new TmdbSeasonSummary(seasonNumber, null, null, null, null, null);
    }

    private static TmdbSeasonFullDetails season(int seasonNumber, TmdbEpisodeSummary... episodes) {
        return new TmdbSeasonFullDetails(
                null, null, null, null, null, seasonNumber, Arrays.asList(episodes), null, null);
    }

    private static TmdbEpisodeSummary episode(int episodeNumber, String airDate, Integer runtime) {
        return new TmdbEpisodeSummary(episodeNumber, null, null, airDate, runtime, null, null);
    }
}
