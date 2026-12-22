package com.watchwise.watchwise_api.platformimport.service.impl;

import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonFullDetails;
import com.watchwise.watchwise_api.platformimport.repository.ImportContentRuntimeRepository;
import com.watchwise.watchwise_api.platformimport.repository.ImportContentRuntimeRepository.Task;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import static com.watchwise.watchwise_api.common.tmdb.TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE;

@Component
public class ImportContentRuntimeWorker {
    private static final Logger log = LoggerFactory.getLogger(ImportContentRuntimeWorker.class);
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final int MAX_PER_PASS = 24;

    private final ImportContentRuntimeRepository runtimes;
    private final TmdbClient tmdb;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final boolean enabled;

    public ImportContentRuntimeWorker(ImportContentRuntimeRepository runtimes, TmdbClient tmdb,
                                      PlatformTransactionManager transactionManager, Clock clock,
                                      @Value("${app.import.worker.enabled:true}") boolean enabled) {
        this.runtimes = runtimes;
        this.tmdb = tmdb;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${app.import.worker.fixed-delay-ms:1000}", scheduler = "importRuntimeScheduler")
    public void runScheduled() {
        if (!enabled) return;
        for (int processed = 0; processed < MAX_PER_PASS; processed++) {
            if (!runNext()) return;
        }
    }

    public boolean runNext() {
        LocalDateTime now = LocalDateTime.now(clock);
        Task task = runtimes.claim(now, now.plus(LEASE));
        if (task == null) return false;
        try {
            if (task.movie()) resolveMovie(task);
            else resolveSeason(task);
        } catch (RuntimeException failure) {
            retry(task);
            log.warn("Could not store imported content runtimes for TMDB {} season {}",
                    task.tmdbId(), task.seasonNumber(), failure);
        }
        return true;
    }

    private void resolveMovie(Task task) {
        TmdbLookupResult<TmdbMovieFullDetails> result = tmdb.getMovieFullDetails(
                task.tmdbId(), LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE);
        if (result.isUnavailable()) {
            retry(task);
            return;
        }
        Integer runtime = result.toOptional().filter(movie -> task.tmdbId().equals(movie.id()))
                .map(TmdbMovieFullDetails::runtime).filter(minutes -> minutes > 0).orElse(null);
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
            // Delete and write together. An expired worker cannot consume a newer lease or write runtimes.
            if (runtimes.removeClaim(task)) persistRuntimes.run();
        });
    }

    private void retry(Task task) {
        long delayMinutes = Math.min(60, 1L << Math.min(task.attempts(), 6));
        runtimes.retry(task, LocalDateTime.now(clock).plusMinutes(delayMinutes));
    }
}
