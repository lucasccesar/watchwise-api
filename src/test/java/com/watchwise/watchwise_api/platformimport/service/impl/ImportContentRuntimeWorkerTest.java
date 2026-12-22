package com.watchwise.watchwise_api.platformimport.service.impl;

import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieRuntimeDetails;
import com.watchwise.watchwise_api.platformimport.repository.ImportContentRuntimeRepository;
import com.watchwise.watchwise_api.platformimport.repository.ImportContentRuntimeRepository.Task;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ImportContentRuntimeWorkerTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 22, 12, 0);

    @Mock private ImportContentRuntimeRepository runtimes;
    @Mock private TmdbClient tmdb;
    @Mock private PlatformTransactionManager transactionManager;
    @Captor private ArgumentCaptor<Task> taskCaptor;

    private ExecutorService fetchExecutor;
    private int concurrency = 4;

    @AfterEach
    void shutdownFetchExecutor() {
        if (fetchExecutor != null) fetchExecutor.shutdownNow();
    }

    @Test
    @DisplayName("[resolveMovie] Should Use Lightweight Runtime Lookup And Ignore Mismatched Id - When Task Is Movie")
    void shouldResolveMovieUsingLightweightRuntimeLookupWhenTaskIsMovie() {
        Task first = task(true, "603", -1, 1);
        Task second = task(true, "604", -1, 1);
        Task third = task(true, "605", -1, 1);
        when(runtimes.claim(any(), any(), eq(10))).thenReturn(first, second, third, null);
        when(tmdb.getMovieRuntimeDetails("603", "en-US")).thenReturn(new TmdbLookupResult.Found<>(
                new TmdbMovieRuntimeDetails("603", 136)));
        when(tmdb.getMovieRuntimeDetails("604", "en-US")).thenReturn(new TmdbLookupResult.Found<>(
                new TmdbMovieRuntimeDetails("604", 0)));
        when(tmdb.getMovieRuntimeDetails("605", "en-US")).thenReturn(new TmdbLookupResult.Found<>(
                new TmdbMovieRuntimeDetails("different-id", 136)));
        when(runtimes.removeClaim(any())).thenReturn(true);
        setUpTransactions();
        createWorker(Executors.newFixedThreadPool(1), 1);

        assertThat(worker().runNext()).isTrue();
        assertThat(worker().runNext()).isTrue();
        assertThat(worker().runNext()).isTrue();
        assertThat(worker().runNext()).isFalse();

        verify(tmdb).getMovieRuntimeDetails("603", "en-US");
        verify(tmdb).getMovieRuntimeDetails("604", "en-US");
        verify(tmdb, never()).getMovieFullDetails(anyString(), anyString());
        verify(runtimes).fillMovieRuntime("603", 136, NOW);
        verify(runtimes, never()).fillMovieRuntime(eq("604"), anyInt(), any());
        verify(runtimes, never()).fillMovieRuntime(eq("605"), anyInt(), any());
    }

    @Test
    @DisplayName("[retry] Should Discard Exhausted Claim - When Unavailable Task Reaches Max Attempts")
    void shouldDiscardTaskDeterministicallyWhenAttemptsReachMaxAttemptsOnUnavailable() {
        Task task = task(true, "603", -1, 10);
        when(runtimes.claim(any(), any(), eq(10))).thenReturn(task);
        when(tmdb.getMovieRuntimeDetails("603", "en-US")).thenReturn(new TmdbLookupResult.Unavailable<>());
        when(runtimes.removeClaim(task)).thenReturn(true);
        createWorker(Executors.newFixedThreadPool(1), 1);

        assertThat(worker().runNext()).isTrue();

        verify(runtimes).removeClaim(task);
        verify(runtimes, never()).retry(any(), any());
    }

    @Test
    @DisplayName("[retry] Should Schedule Exponential Backoff From Claimed Attempt - When TMDB Is Unavailable")
    void shouldScheduleExponentialBackoffUsingClaimedAttemptWithoutDoubleIncrementWhenUnavailable() {
        Task first = task(true, "603", -1, 1);
        Task third = task(true, "604", -1, 3);
        when(runtimes.claim(any(), any(), eq(10))).thenReturn(first, third);
        when(tmdb.getMovieRuntimeDetails(anyString(), eq("en-US")))
                .thenReturn(new TmdbLookupResult.Unavailable<>());
        createWorker(Executors.newFixedThreadPool(1), 1);

        assertThat(worker().runNext()).isTrue();
        assertThat(worker().runNext()).isTrue();

        verify(runtimes).retry(first, NOW.plusMinutes(1));
        verify(runtimes).retry(third, NOW.plusMinutes(4));
    }

    @Test
    @DisplayName("[runBatch] Should Process Claimed Tasks Concurrently With Their Lease Tokens - When Four Tasks Are Ready")
    void shouldExecuteClaimedBatchConcurrentlyWithinBoundedConcurrencyWhenMultipleTasksAreReady() throws Exception {
        List<Task> tasks = List.of(task(true, "601", -1, 1), task(true, "602", -1, 1),
                task(true, "603", -1, 1), task(true, "604", -1, 1));
        when(runtimes.claimBatch(any(), any(), eq(4), eq(10))).thenReturn(tasks);
        when(runtimes.removeClaim(any())).thenReturn(false);
        CountDownLatch allEntered = new CountDownLatch(4);
        CountDownLatch release = new CountDownLatch(1);
        when(tmdb.getMovieRuntimeDetails(anyString(), eq("en-US"))).thenAnswer(invocation -> {
            allEntered.countDown();
            if (!release.await(3, TimeUnit.SECONDS)) throw new IllegalStateException("Timed out waiting for release");
            return new TmdbLookupResult.Found<>(new TmdbMovieRuntimeDetails(invocation.getArgument(0), 100));
        });
        setUpTransactions();
        createWorker(Executors.newFixedThreadPool(4), 4);

        CompletableFuture<Integer> batch = CompletableFuture.supplyAsync(() -> worker().runBatch(4));
        boolean allTasksEntered = allEntered.await(3, TimeUnit.SECONDS);
        release.countDown();

        assertThat(allTasksEntered).isTrue();
        assertThat(batch.get(3, TimeUnit.SECONDS)).isEqualTo(4);
        verify(runtimes, times(4)).removeClaim(taskCaptor.capture());
        assertThat(taskCaptor.getAllValues()).containsExactlyInAnyOrderElementsOf(tasks);
    }

    @Test
    @DisplayName("[runBatch] Should Release Claims Without Burning Attempts - When Fetch Executor Rejects On Shutdown")
    void shouldReleaseClaimWithoutBurningAttemptWhenFetchExecutorRejectsOnShutdown() {
        Task first = task(true, "603", -1, 1);
        Task second = task(false, "1396", 1, 1);
        when(runtimes.claimBatch(any(), any(), eq(2), eq(10))).thenReturn(List.of(first, second));
        fetchExecutor = Executors.newFixedThreadPool(2);
        fetchExecutor.shutdown();
        createWorker(fetchExecutor, 2);

        assertThat(worker().runBatch(2)).isEqualTo(2);

        verify(runtimes).releaseOnShutdown(first, NOW);
        verify(runtimes).releaseOnShutdown(second, NOW);
        verify(tmdb, never()).getMovieRuntimeDetails(anyString(), anyString());
    }

    private void setUpTransactions() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        doNothing().when(transactionManager).commit(any());
    }

    private ImportContentRuntimeWorker worker() {
        return new ImportContentRuntimeWorker(runtimes, tmdb, transactionManager,
                Clock.fixed(Instant.parse("2026-12-22T12:00:00Z"), ZoneOffset.UTC), true, fetchExecutor, concurrency);
    }

    private void createWorker(ExecutorService executor, int concurrency) {
        fetchExecutor = executor;
        this.concurrency = concurrency;
    }

    private static Task task(boolean movie, String tmdbId, int seasonNumber, int attempts) {
        return new Task(movie, tmdbId, seasonNumber, UUID.randomUUID(), attempts);
    }
}
