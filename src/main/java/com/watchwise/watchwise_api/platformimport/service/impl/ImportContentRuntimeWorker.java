package com.watchwise.watchwise_api.platformimport.service.impl;

import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieRuntimeDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonFullDetails;
import com.watchwise.watchwise_api.platformimport.repository.ImportContentRuntimeRepository;
import com.watchwise.watchwise_api.platformimport.repository.ImportContentRuntimeRepository.Task;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.watchwise.watchwise_api.common.tmdb.TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE;

@Component
public class ImportContentRuntimeWorker {
    private static final Logger log = LoggerFactory.getLogger(ImportContentRuntimeWorker.class);
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final int MAX_ATTEMPTS = 10;
    private static final int MAX_PER_PASS = 24;
    private static final int MIN_CONCURRENCY = 1;
    private static final int MAX_CONCURRENCY = 4;

    private final ImportContentRuntimeRepository runtimes;
    private final TmdbClient tmdb;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final boolean enabled;
    private final ExecutorService fetchExecutor;
    private final int concurrency;

    public ImportContentRuntimeWorker(ImportContentRuntimeRepository runtimes, TmdbClient tmdb,
                                      PlatformTransactionManager transactionManager, Clock clock,
                                      @Value("${app.import.worker.enabled:true}") boolean enabled,
                                      @Qualifier("importRuntimeFetchExecutor") ExecutorService fetchExecutor,
                                      @Value("${app.import.runtime-worker.concurrency:4}") int concurrency) {
        this.runtimes = runtimes;
        this.tmdb = tmdb;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.enabled = enabled;
        this.fetchExecutor = fetchExecutor;
        this.concurrency = Math.max(MIN_CONCURRENCY, Math.min(MAX_CONCURRENCY, concurrency));
    }

    @Scheduled(fixedDelayString = "${app.import.worker.fixed-delay-ms:1000}", scheduler = "importRuntimeScheduler")
    public void runScheduled() {
        if (!enabled) return;
        runtimes.discardExhausted(LocalDateTime.now(clock), MAX_ATTEMPTS);
        int processed = 0;
        while (processed < MAX_PER_PASS) {
            int batchLimit = Math.min(concurrency, MAX_PER_PASS - processed);
            int claimed = runBatch(batchLimit);
            processed += claimed;
            if (claimed == 0 || claimed < batchLimit || fetchExecutor.isShutdown()
                    || Thread.currentThread().isInterrupted()) return;
        }
    }

    public boolean runNext() {
        LocalDateTime now = LocalDateTime.now(clock);
        runtimes.discardExhausted(now, MAX_ATTEMPTS);
        Task task = runtimes.claim(now, now.plus(LEASE), MAX_ATTEMPTS);
        if (task == null) return false;
        process(task);
        return true;
    }

    public int runBatch(int limit) {
        int batchLimit = Math.min(limit, concurrency);
        if (batchLimit <= 0) return 0;
        LocalDateTime now = LocalDateTime.now(clock);
        List<Task> tasks = runtimes.claimBatch(now, now.plus(LEASE), batchLimit, MAX_ATTEMPTS);
        if (tasks.isEmpty()) return 0;
        if (tasks.size() == 1) {
            process(tasks.getFirst());
            return 1;
        }

        List<PendingTask> pending = new ArrayList<>(tasks.size());
        for (Task task : tasks) {
            AtomicBoolean started = new AtomicBoolean();
            try {
                Future<?> future = fetchExecutor.submit(() -> {
                    started.set(true);
                    process(task);
                });
                pending.add(new PendingTask(task, started, future));
            } catch (RejectedExecutionException rejected) {
                runtimes.releaseOnShutdown(task, LocalDateTime.now(clock));
            }
        }
        waitForTasks(pending);
        return tasks.size();
    }

    private void process(Task task) {
        try {
            if (task.movie()) resolveMovie(task);
            else resolveSeason(task);
        } catch (RuntimeException failure) {
            retry(task);
            log.warn("Could not store imported content runtimes for TMDB {} season {}",
                    task.tmdbId(), task.seasonNumber(), failure);
        }
    }

    private void resolveMovie(Task task) {
        TmdbLookupResult<TmdbMovieRuntimeDetails> result = tmdb.getMovieRuntimeDetails(
                task.tmdbId(), LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE);
        if (result.isUnavailable()) {
            retry(task);
            return;
        }
        Integer runtime = result.toOptional()
                .filter(details -> task.tmdbId().equals(details.id()))
                .map(TmdbMovieRuntimeDetails::runtime)
                .filter(minutes -> minutes > 0).orElse(null);
        complete(task, () -> {
            if (runtime != null) runtimes.fillMovieRuntime(task.tmdbId(), runtime, LocalDateTime.now(clock));
        });
    }

    private void resolveSeason(Task task) {
        TmdbLookupResult<TmdbSeasonFullDetails> result = tmdb.getCalendarSeasonDetails(
                task.tmdbId(), task.seasonNumber(), LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE);
        if (result.isUnavailable()) {
            retry(task);
            return;
        }
        Map<Integer, Integer> minutes = result.toOptional().map(season -> seasonRuntimes(task, season))
                .orElseGet(Map::of);
        complete(task, () -> {
            if (!minutes.isEmpty()) {
                runtimes.fillSeasonRuntimes(task.tmdbId(), task.seasonNumber(), minutes, LocalDateTime.now(clock));
            }
        });
    }

    private Map<Integer, Integer> seasonRuntimes(Task task, TmdbSeasonFullDetails season) {
        if (!Objects.equals(season.seasonNumber(), task.seasonNumber()) || season.episodes() == null) return Map.of();
        Map<Integer, Integer> minutes = new HashMap<>();
        for (TmdbEpisodeSummary episode : season.episodes()) {
            if (episode == null || episode.episodeNumber() == null || episode.runtime() == null || episode.runtime() <= 0
                    || (episode.seasonNumber() != null && episode.seasonNumber() != task.seasonNumber())
                    || (episode.showId() != null && !task.tmdbId().equals(episode.showId().toString()))) continue;
            minutes.merge(episode.episodeNumber(), episode.runtime(), (first, next) -> first.equals(next) ? first : 0);
        }
        minutes.values().removeIf(runtime -> runtime == 0);
        return minutes;
    }

    private void complete(Task task, Runnable persistRuntimes) {
        transactions.executeWithoutResult(status -> {
            if (runtimes.removeClaim(task)) persistRuntimes.run();
        });
    }

    private void retry(Task task) {
        if (task.attempts() >= MAX_ATTEMPTS) {
            runtimes.removeClaim(task);
            log.warn("Discarding imported content runtime task for TMDB {} season {} after {} attempts",
                    task.tmdbId(), task.seasonNumber(), task.attempts());
            return;
        }
        long delayMinutes = Math.min(60, 1L << Math.min(Math.max(0, task.attempts() - 1), 6));
        runtimes.retry(task, LocalDateTime.now(clock).plusMinutes(delayMinutes));
    }

    private void waitForTasks(List<PendingTask> pending) {
        for (PendingTask item : pending) {
            try {
                item.future().get();
            } catch (InterruptedException interrupted) {
                releaseTasksThatDidNotStart(pending);
                Thread.currentThread().interrupt();
                return;
            } catch (ExecutionException | CancellationException failure) {
                log.warn("Imported content runtime task failed for TMDB {} season {}",
                        item.task().tmdbId(), item.task().seasonNumber(), failure);
            }
        }
    }

    private void releaseTasksThatDidNotStart(List<PendingTask> pending) {
        for (PendingTask item : pending) {
            if (!item.started().get() && item.future().cancel(false) && !item.started().get()) {
                runtimes.releaseOnShutdown(item.task(), LocalDateTime.now(clock));
            }
        }
    }

    private record PendingTask(Task task, AtomicBoolean started, Future<?> future) {
    }
}
