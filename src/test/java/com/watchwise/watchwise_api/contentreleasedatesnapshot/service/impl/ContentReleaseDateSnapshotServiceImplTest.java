package com.watchwise.watchwise_api.contentreleasedatesnapshot.service.impl;

import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieReleaseDate;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieReleaseDates;
import com.watchwise.watchwise_api.common.tmdb.TmdbRegionReleaseDates;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvFullDetails;
import com.watchwise.watchwise_api.common.transaction.NewTransactionExecutor;
import com.watchwise.watchwise_api.common.transaction.RefreshGenerationSequence;
import com.watchwise.watchwise_api.common.exception.TmdbUnavailableException;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.contentreleasedatesnapshot.entity.ContentReleaseDateSnapshot;
import com.watchwise.watchwise_api.contentreleasedatesnapshot.repository.ContentReleaseDateSnapshotRepository;
import com.watchwise.watchwise_api.contentreleasedatesnapshot.service.ContentReleaseDateSnapshotService;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.watchlist.entity.WatchlistEntry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ContentReleaseDateSnapshotServiceImplTest {

    @Mock
    private ContentReleaseDateSnapshotRepository snapshotRepository;

    @Mock
    private TmdbClient tmdbClient;

    @Mock
    private NewTransactionExecutor newTransactionExecutor;

    @Mock
    private ExecutorService snapshotRefreshExecutor;

    @Mock
    private RefreshGenerationSequence refreshGenerationSequence;

    private BoundedTrackingExecutor snapshotResolutionExecutor;
    private ContentReleaseDateSnapshotServiceImpl snapshotService;
    private final AtomicLong generation = new AtomicLong();

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        snapshotResolutionExecutor = new BoundedTrackingExecutor(4);
        generation.set(0);
        lenient().when(refreshGenerationSequence.next()).thenAnswer(invocation -> generation.incrementAndGet());
        lenient().when(newTransactionExecutor.runInNewTransaction(any()))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(0)).get());
        snapshotService = new ContentReleaseDateSnapshotServiceImpl(
                snapshotRepository, tmdbClient, newTransactionExecutor,
                snapshotRefreshExecutor, snapshotResolutionExecutor, refreshGenerationSequence);
    }

    @AfterEach
    void tearDown() {
        snapshotResolutionExecutor.shutdownNow();
    }

    @Test
    void shouldPersistMovieReleaseDateFromAppendedReleaseDatesForOwnerRegion() {
        User owner = User.builder().id(UUID.randomUUID()).preferredRegion("BR").build();
        Content movie = Content.builder().id(UUID.randomUUID()).tmdbId("550").type(ContentType.MOVIE).build();
        WatchlistEntry entry = WatchlistEntry.builder()
                .id(UUID.randomUUID()).user(owner).content(movie).type(ContentType.MOVIE).position(1).build();
        TmdbMovieReleaseDates releaseDates = new TmdbMovieReleaseDates("550", List.of(
                new TmdbRegionReleaseDates("US", List.of(new TmdbMovieReleaseDate(null, null, "2027-01-01", null, 3))),
                new TmdbRegionReleaseDates("BR", List.of(new TmdbMovieReleaseDate(null, null, "2027-02-03", null, 3)))
        ));
        TmdbMovieFullDetails details = new TmdbMovieFullDetails("550", "Fight Club", releaseDates);
        ContentReleaseDateSnapshot saved = ContentReleaseDateSnapshot.builder()
                .tmdbId("550").type(ContentType.MOVIE).region("BR")
                .releaseDate(java.time.LocalDate.of(2027, 2, 3))
                .status(ContentReleaseDateSnapshot.Status.FOUND)
                .lastCheckedAt(LocalDateTime.now()).nextCheckAt(LocalDateTime.now().plusDays(1)).build();

        when(snapshotRepository.findByTypeAndRegionAndTmdbIdIn(eq(ContentType.MOVIE), eq("BR"), eq(List.of("550"))))
                .thenReturn(List.of());
        when(tmdbClient.getMovieFullDetails("550", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(new TmdbLookupResult.Found<>(details));
        when(snapshotRepository.saveAndFlush(any(ContentReleaseDateSnapshot.class))).thenReturn(saved);

        var result = snapshotService.resolve(owner, List.of(entry));

        assertThat(result.releaseDates()).containsEntry(entry.getId(), java.time.LocalDate.of(2027, 2, 3));
        verify(snapshotRepository).saveAndFlush(any(ContentReleaseDateSnapshot.class));
    }

    @Test
    void shouldUseSeriesFirstAirDateAndNotCountEpisodes() {
        User owner = User.builder().id(UUID.randomUUID()).preferredRegion("BR").build();
        Content series = Content.builder().id(UUID.randomUUID()).tmdbId("1396").type(ContentType.SERIES).build();
        WatchlistEntry entry = WatchlistEntry.builder()
                .id(UUID.randomUUID()).user(owner).content(series).type(ContentType.SERIES).position(1).build();
        TmdbTvFullDetails details = new TmdbTvFullDetails(
                "1396", "Breaking Bad", null, null, null, null, "2027-03-10", null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);

        when(snapshotRepository.findByTypeAndRegionIsNullAndTmdbIdIn(eq(ContentType.SERIES), eq(List.of("1396"))))
                .thenReturn(List.of());
        when(tmdbClient.getTvFullDetails("1396", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(new TmdbLookupResult.Found<>(details));
        when(snapshotRepository.saveAndFlush(any(ContentReleaseDateSnapshot.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        var result = snapshotService.resolve(owner, List.of(entry));

        assertThat(result.releaseDates()).containsEntry(entry.getId(), java.time.LocalDate.of(2027, 3, 10));
        verify(tmdbClient).getTvFullDetails("1396", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE);
    }

    @Test
    void expiredRefreshLeaseCannotPersistAfterNewClaimantCompletes() throws Exception {
        UUID snapshotId = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now();
        ContentReleaseDateSnapshot snapshot = ContentReleaseDateSnapshot.builder()
                .id(snapshotId)
                .tmdbId("550")
                .type(ContentType.MOVIE)
                .region("BR")
                .releaseDate(java.time.LocalDate.of(2027, 1, 1))
                .status(ContentReleaseDateSnapshot.Status.FOUND)
                .lastCheckedAt(now.minusDays(2))
                .nextCheckAt(now.minusMinutes(1))
                .build();
        CountDownLatch staleFetchStarted = new CountDownLatch(1);
        CountDownLatch releaseStaleFetch = new CountDownLatch(1);
        when(snapshotRepository.findByNextCheckAtBefore(any())).thenReturn(List.of(snapshot));
        when(snapshotRepository.claimDue(eq(snapshotId), any(UUID.class), any(Long.class),
                any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenAnswer(invocation -> {
                    UUID claimId = invocation.getArgument(1);
                    Long refreshGeneration = invocation.getArgument(2);
                    LocalDateTime claimAt = invocation.getArgument(3);
                    LocalDateTime leaseUntil = invocation.getArgument(4);
                    synchronized (snapshot) {
                        if (snapshot.getNextCheckAt().isAfter(claimAt)) {
                            return 0;
                        }
                        snapshot.setNextCheckAt(leaseUntil);
                        snapshot.setRefreshClaimId(claimId);
                        snapshot.setRefreshGeneration(refreshGeneration);
                        return 1;
                    }
                });
        when(snapshotRepository.persistClaimed(eq(snapshotId), any(UUID.class), any(Long.class),
                any(LocalDateTime.class), any(LocalDateTime.class), any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    UUID claimId = invocation.getArgument(1);
                    Long refreshGeneration = invocation.getArgument(2);
                    LocalDateTime leaseUntil = invocation.getArgument(3);
                    LocalDateTime persistAt = invocation.getArgument(4);
                    synchronized (snapshot) {
                        if (!claimId.equals(snapshot.getRefreshClaimId())
                                || !refreshGeneration.equals(snapshot.getRefreshGeneration())
                                || !leaseUntil.equals(snapshot.getNextCheckAt())
                                || !snapshot.getNextCheckAt().isAfter(persistAt)) return 0;
                        snapshot.update(invocation.getArgument(5), invocation.getArgument(6),
                                invocation.getArgument(7), invocation.getArgument(8));
                        snapshot.setRefreshClaimId(null);
                        return 1;
                    }
                });
        when(snapshotRepository.findById(snapshotId)).thenAnswer(invocation -> Optional.of(snapshot));
        TmdbMovieFullDetails newerDetails = new TmdbMovieFullDetails("550", "Movie",
                new TmdbMovieReleaseDates("550", List.of(new TmdbRegionReleaseDates("BR", List.of(
                        new TmdbMovieReleaseDate(null, null, "2027-02-03", null, 3))))));
        when(tmdbClient.getMovieFullDetails("550", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenAnswer(invocation -> {
                    if (Thread.currentThread().getName().equals("stale-snapshot-refresh")) {
                        staleFetchStarted.countDown();
                        assertThat(releaseStaleFetch.await(5, TimeUnit.SECONDS)).isTrue();
                        return new TmdbLookupResult.NotFound<>();
                    }
                    return new TmdbLookupResult.Found<>(newerDetails);
                });
        ContentReleaseDateSnapshotServiceImpl anotherInstance = new ContentReleaseDateSnapshotServiceImpl(
                snapshotRepository, tmdbClient, newTransactionExecutor,
                snapshotRefreshExecutor, snapshotResolutionExecutor, refreshGenerationSequence);
        ExecutorService staleWorker = Executors.newSingleThreadExecutor(
                task -> new Thread(task, "stale-snapshot-refresh"));
        try {
            Future<?> stale = staleWorker.submit(snapshotService::refreshDue);
            assertThat(staleFetchStarted.await(5, TimeUnit.SECONDS)).isTrue();
            snapshot.setNextCheckAt(LocalDateTime.now().minusMinutes(1));

            anotherInstance.refreshDue();
            assertThat(snapshot.getStatus()).isEqualTo(ContentReleaseDateSnapshot.Status.FOUND);
            assertThat(snapshot.getReleaseDate()).isEqualTo(java.time.LocalDate.of(2027, 2, 3));

            releaseStaleFetch.countDown();
            stale.get(5, TimeUnit.SECONDS);
        } finally {
            releaseStaleFetch.countDown();
            staleWorker.shutdownNow();
        }

        assertThat(snapshot.getStatus()).isEqualTo(ContentReleaseDateSnapshot.Status.FOUND);
        assertThat(snapshot.getReleaseDate()).isEqualTo(java.time.LocalDate.of(2027, 2, 3));
    }

    @Test
    void shouldResolveMissingSnapshotsWithBoundedConcurrency() {
        User owner = User.builder().id(UUID.randomUUID()).preferredRegion("BR").build();
        List<WatchlistEntry> entries = IntStream.range(0, 8)
                .mapToObj(index -> {
                    Content series = Content.builder().id(UUID.randomUUID()).tmdbId(String.valueOf(1000 + index))
                            .type(ContentType.SERIES).build();
                    return WatchlistEntry.builder().id(UUID.randomUUID()).user(owner).content(series)
                            .type(ContentType.SERIES).position(index + 1).build();
                })
                .toList();
        List<String> tmdbIds = entries.stream().map(entry -> entry.getContent().getTmdbId()).toList();
        when(snapshotRepository.findByTypeAndRegionIsNullAndTmdbIdIn(ContentType.SERIES, tmdbIds))
                .thenReturn(List.of());
        when(snapshotRepository.saveAndFlush(any(ContentReleaseDateSnapshot.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maximum = new AtomicInteger();
        CyclicBarrier barrier = new CyclicBarrier(4);
        when(tmdbClient.getTvFullDetails(any(String.class), eq(TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE)))
                .thenAnswer(invocation -> {
                    int current = active.incrementAndGet();
                    maximum.updateAndGet(previous -> Math.max(previous, current));
                    try {
                        barrier.await(2, java.util.concurrent.TimeUnit.SECONDS);
                        Thread.sleep(20);
                        return new TmdbLookupResult.NotFound<>();
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("resolution interrupted", exception);
                    } catch (java.util.concurrent.BrokenBarrierException
                             | java.util.concurrent.TimeoutException exception) {
                        throw new IllegalStateException("resolution did not reach the concurrency boundary", exception);
                    } finally {
                        active.decrementAndGet();
                    }
                });

        snapshotService.resolve(owner, entries);

        assertThat(maximum.get()).isGreaterThan(1).isLessThanOrEqualTo(4);
        assertThat(snapshotResolutionExecutor.peakOutstanding()).isLessThanOrEqualTo(4);
    }

    private static final class BoundedTrackingExecutor extends AbstractExecutorService {

        private final ExecutorService delegate;
        private final int maximumOutstanding;
        private final AtomicInteger outstanding = new AtomicInteger();
        private final AtomicInteger peakOutstanding = new AtomicInteger();

        private BoundedTrackingExecutor(int maximumOutstanding) {
            this.delegate = Executors.newFixedThreadPool(maximumOutstanding);
            this.maximumOutstanding = maximumOutstanding;
        }

        @Override
        public void execute(Runnable command) {
            delegate.execute(command);
        }

        @Override
        public <T> Future<T> submit(Callable<T> task) {
            int current = outstanding.incrementAndGet();
            peakOutstanding.updateAndGet(previous -> Math.max(previous, current));
            if (current > maximumOutstanding) {
                outstanding.decrementAndGet();
                throw new RejectedExecutionException("Too many outstanding tasks");
            }
            try {
                return delegate.submit(() -> {
                    try {
                        return task.call();
                    } finally {
                        outstanding.decrementAndGet();
                    }
                });
            } catch (RuntimeException exception) {
                outstanding.decrementAndGet();
                throw exception;
            }
        }

        @Override
        public void shutdown() {
            delegate.shutdown();
        }

        @Override
        public List<Runnable> shutdownNow() {
            return delegate.shutdownNow();
        }

        @Override
        public boolean isShutdown() {
            return delegate.isShutdown();
        }

        @Override
        public boolean isTerminated() {
            return delegate.isTerminated();
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
            return delegate.awaitTermination(timeout, unit);
        }

        private int peakOutstanding() {
            return peakOutstanding.get();
        }
    }

    @Test
    void shouldServeExpiredSnapshotAndScheduleRefreshAsynchronously() {
        User owner = User.builder().id(UUID.randomUUID()).preferredRegion("BR").build();
        Content movie = Content.builder().id(UUID.randomUUID()).tmdbId("550").type(ContentType.MOVIE).build();
        WatchlistEntry entry = WatchlistEntry.builder()
                .id(UUID.randomUUID()).user(owner).content(movie).type(ContentType.MOVIE).position(1).build();
        ContentReleaseDateSnapshot snapshot = ContentReleaseDateSnapshot.builder()
                .id(UUID.randomUUID())
                .tmdbId("550").type(ContentType.MOVIE).region("BR")
                .releaseDate(java.time.LocalDate.of(2027, 2, 3))
                .status(ContentReleaseDateSnapshot.Status.FOUND)
                .lastCheckedAt(LocalDateTime.now().minusDays(2))
                .nextCheckAt(LocalDateTime.now().minusHours(1))
                .build();
        when(snapshotRepository.findByTypeAndRegionAndTmdbIdIn(
                eq(ContentType.MOVIE), eq("BR"), eq(List.of("550"))))
                .thenReturn(List.of(snapshot));
        when(snapshotRepository.claimDue(eq(snapshot.getId()), any(UUID.class), any(Long.class),
                any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(1);

        var result = snapshotService.resolve(owner, List.of(entry));

        assertThat(result.releaseDates()).containsEntry(entry.getId(), java.time.LocalDate.of(2027, 2, 3));
        verify(snapshotRefreshExecutor).execute(any(Runnable.class));
        verifyNoInteractions(tmdbClient);
    }

    @Test
    void shouldClaimExpiredSnapshotBeforeSchedulingRefresh() {
        User owner = User.builder().id(UUID.randomUUID()).preferredRegion("BR").build();
        Content movie = Content.builder().id(UUID.randomUUID()).tmdbId("550").type(ContentType.MOVIE).build();
        WatchlistEntry entry = WatchlistEntry.builder()
                .id(UUID.randomUUID()).user(owner).content(movie).type(ContentType.MOVIE).position(1).build();
        ContentReleaseDateSnapshot snapshot = ContentReleaseDateSnapshot.builder()
                .id(UUID.randomUUID())
                .tmdbId("550").type(ContentType.MOVIE).region("BR")
                .releaseDate(java.time.LocalDate.of(2027, 2, 3))
                .status(ContentReleaseDateSnapshot.Status.FOUND)
                .lastCheckedAt(LocalDateTime.now().minusDays(2))
                .nextCheckAt(LocalDateTime.now().minusHours(1))
                .build();
        when(snapshotRepository.findByTypeAndRegionAndTmdbIdIn(
                eq(ContentType.MOVIE), eq("BR"), eq(List.of("550"))))
                .thenReturn(List.of(snapshot));
        when(snapshotRepository.claimDue(eq(snapshot.getId()), any(UUID.class), any(Long.class),
                any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(1);

        snapshotService.resolve(owner, List.of(entry));

        verify(snapshotRepository).claimDue(
                eq(snapshot.getId()), any(UUID.class), any(Long.class),
                any(LocalDateTime.class), any(LocalDateTime.class));
        verify(snapshotRefreshExecutor).execute(any(Runnable.class));
    }

    @Test
    void shouldNotOverwriteSnapshotAfterConcurrentRefreshBeforeRetry() {
        User owner = User.builder().id(UUID.randomUUID()).preferredRegion("BR").build();
        Content movie = Content.builder().id(UUID.randomUUID()).tmdbId("550").type(ContentType.MOVIE).build();
        WatchlistEntry entry = WatchlistEntry.builder()
                .id(UUID.randomUUID()).user(owner).content(movie).type(ContentType.MOVIE).position(1).build();
        ContentReleaseDateSnapshot snapshot = ContentReleaseDateSnapshot.builder()
                .id(UUID.randomUUID())
                .tmdbId("550").type(ContentType.MOVIE).region("BR")
                .releaseDate(java.time.LocalDate.of(2027, 2, 3))
                .status(ContentReleaseDateSnapshot.Status.FOUND)
                .lastCheckedAt(LocalDateTime.now().minusDays(2))
                .nextCheckAt(LocalDateTime.now().minusHours(1))
                .build();
        when(snapshotRepository.findByTypeAndRegionAndTmdbIdIn(
                eq(ContentType.MOVIE), eq("BR"), eq(List.of("550"))))
                .thenReturn(List.of(snapshot));
        when(snapshotRepository.claimDue(eq(snapshot.getId()), any(UUID.class), any(Long.class),
                any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(1);
        when(tmdbClient.getMovieFullDetails("550", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(new TmdbLookupResult.Unavailable<>());
        AtomicReference<Runnable> refresh = new AtomicReference<>();
        org.mockito.Mockito.doAnswer(invocation -> {
            refresh.set(invocation.getArgument(0));
            return null;
        }).when(snapshotRefreshExecutor).execute(any(Runnable.class));

        snapshotService.resolve(owner, List.of(entry));
        snapshot.setNextCheckAt(LocalDateTime.now().plusHours(4));
        refresh.get().run();

        verify(snapshotRepository, org.mockito.Mockito.never()).saveAndFlush(any());
    }

    @Test
    void shouldReuseFreshSnapshotDuringWriteThrough() {
        User owner = User.builder().id(UUID.randomUUID()).preferredRegion("BR").build();
        Content movie = Content.builder().id(UUID.randomUUID()).tmdbId("550").type(ContentType.MOVIE).build();
        ContentReleaseDateSnapshot snapshot = ContentReleaseDateSnapshot.builder()
                .id(UUID.randomUUID())
                .tmdbId("550").type(ContentType.MOVIE).region("BR")
                .releaseDate(java.time.LocalDate.of(2027, 2, 3))
                .status(ContentReleaseDateSnapshot.Status.FOUND)
                .lastCheckedAt(LocalDateTime.now())
                .nextCheckAt(LocalDateTime.now().plusHours(1))
                .build();
        when(snapshotRepository.findByTypeAndRegionAndTmdbId(
                ContentType.MOVIE, "BR", "550")).thenReturn(Optional.of(snapshot));

        snapshotService.writeThrough(owner, movie);

        verifyNoInteractions(tmdbClient);
        verify(snapshotRepository).findByTypeAndRegionAndTmdbId(ContentType.MOVIE, "BR", "550");
    }

    @Test
    void shouldFailWhenMissingSnapshotCannotBeFilled() {
        User owner = User.builder().id(UUID.randomUUID()).preferredRegion("BR").build();
        Content movie = Content.builder().id(UUID.randomUUID()).tmdbId("550").type(ContentType.MOVIE).build();
        WatchlistEntry entry = WatchlistEntry.builder()
                .id(UUID.randomUUID()).user(owner).content(movie).type(ContentType.MOVIE).position(1).build();
        when(snapshotRepository.findByTypeAndRegionAndTmdbIdIn(
                eq(ContentType.MOVIE), eq("BR"), eq(List.of("550"))))
                .thenReturn(List.of());
        when(tmdbClient.getMovieFullDetails("550", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(new TmdbLookupResult.Unavailable<>());

        assertThatThrownBy(() -> snapshotService.resolve(owner, List.of(entry)))
                .isInstanceOf(TmdbUnavailableException.class);
        verify(snapshotRepository, org.mockito.Mockito.never()).saveAndFlush(any());
    }

    @Test
    void shouldPreservePreviousDateWhenExpiredRefreshIsUnavailable() {
        User owner = User.builder().id(UUID.randomUUID()).preferredRegion("BR").build();
        Content movie = Content.builder().id(UUID.randomUUID()).tmdbId("550").type(ContentType.MOVIE).build();
        WatchlistEntry entry = WatchlistEntry.builder()
                .id(UUID.randomUUID()).user(owner).content(movie).type(ContentType.MOVIE).position(1).build();
        ContentReleaseDateSnapshot snapshot = ContentReleaseDateSnapshot.builder()
                .id(UUID.randomUUID())
                .tmdbId("550").type(ContentType.MOVIE).region("BR")
                .releaseDate(java.time.LocalDate.of(2027, 2, 3))
                .status(ContentReleaseDateSnapshot.Status.FOUND)
                .lastCheckedAt(LocalDateTime.now().minusDays(2))
                .nextCheckAt(LocalDateTime.now().minusHours(1))
                .build();
        when(snapshotRepository.findByTypeAndRegionAndTmdbIdIn(
                eq(ContentType.MOVIE), eq("BR"), eq(List.of("550"))))
                .thenReturn(List.of(snapshot));
        when(snapshotRepository.claimDue(eq(snapshot.getId()), any(UUID.class), any(Long.class),
                any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(1);
        when(tmdbClient.getMovieFullDetails("550", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(new TmdbLookupResult.Unavailable<>());
        org.mockito.Mockito.doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(0)).run();
            return null;
        }).when(snapshotRefreshExecutor).execute(any(Runnable.class));

        var result = snapshotService.resolve(owner, List.of(entry));

        assertThat(result.releaseDates()).containsEntry(entry.getId(), java.time.LocalDate.of(2027, 2, 3));
        assertThat(snapshot.getReleaseDate()).isEqualTo(java.time.LocalDate.of(2027, 2, 3));
        verify(snapshotRepository).rescheduleClaimed(
                eq(snapshot.getId()), any(UUID.class), any(Long.class),
                any(LocalDateTime.class), any(LocalDateTime.class), any(LocalDateTime.class));
    }

    @Test
    void shouldBackoffAndContinueWhenRefreshFailsUnexpectedly() {
        ContentReleaseDateSnapshot snapshot = ContentReleaseDateSnapshot.builder()
                .id(UUID.randomUUID())
                .tmdbId("550").type(ContentType.MOVIE).region("BR")
                .releaseDate(java.time.LocalDate.of(2027, 2, 3))
                .status(ContentReleaseDateSnapshot.Status.FOUND)
                .lastCheckedAt(LocalDateTime.now().minusDays(2))
                .nextCheckAt(LocalDateTime.now().minusHours(1))
                .build();
        when(snapshotRepository.findByNextCheckAtBefore(any(LocalDateTime.class)))
                .thenReturn(List.of(snapshot));
        when(snapshotRepository.claimDue(eq(snapshot.getId()), any(UUID.class), any(Long.class),
                any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(1);
        when(tmdbClient.getMovieFullDetails("550", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenThrow(new IllegalStateException("unexpected TMDB client failure"));

        snapshotService.refreshDue();

        verify(snapshotRepository).rescheduleClaimed(
                eq(snapshot.getId()), any(UUID.class), any(Long.class),
                any(LocalDateTime.class), any(LocalDateTime.class), any(LocalDateTime.class));
    }
}
