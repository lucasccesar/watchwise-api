package com.watchwise.watchwise_api.seriesprogress.service;

import com.watchwise.watchwise_api.common.concurrent.ShutdownAwareRunnable;
import com.watchwise.watchwise_api.common.exception.TmdbUnavailableException;
import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbImagePathBuilder;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvDisplayDetails;
import com.watchwise.watchwise_api.diaryentry.dto.SeasonProgressDTO;
import com.watchwise.watchwise_api.diaryentry.repository.WatchedEpisodeCoordinate;
import com.watchwise.watchwise_api.seriesprogress.dto.ProgressEpisodeDTO;
import com.watchwise.watchwise_api.seriesprogress.repository.SeriesProgressReadRepository;
import com.watchwise.watchwise_api.user.entity.User;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Component
public class SeriesProgressPresentationEnricher {

    private static final Enrichment UNAVAILABLE = new Enrichment(null, null, null, null, null);

    private final TmdbClient tmdbClient;
    private final SeriesProgressNextEpisodeResolver nextEpisodeResolver;
    private final Executor metadataExecutor;
    private final Clock clock;

    public SeriesProgressPresentationEnricher(
            TmdbClient tmdbClient, SeriesProgressNextEpisodeResolver nextEpisodeResolver,
            @Qualifier("homeNextEpisodeExecutor") Executor metadataExecutor,
            Clock clock) {
        this.tmdbClient = tmdbClient;
        this.nextEpisodeResolver = nextEpisodeResolver;
        this.metadataExecutor = metadataExecutor;
        this.clock = clock;
    }

    public Map<String, Enrichment> enrich(
            User targetUser,
            List<SeriesProgressReadRepository.SeriesProgressCandidate> pageRows,
            Map<String, List<SeasonProgressDTO>> seasonProgressBySeries,
            Set<WatchedEpisodeCoordinate> watchedCoordinates,
            boolean includeLastWatchedTitle) {
        String language = targetUser.getPreferredLanguage();
        LocalDate today = LocalDate.now(clock);
        Map<String, Set<WatchedEpisodeCoordinate>> coordinatesBySeries = watchedCoordinates == null
                ? Map.of()
                : watchedCoordinates.stream().collect(Collectors.groupingBy(
                        WatchedEpisodeCoordinate::seriesTmdbId,
                        Collectors.toUnmodifiableSet()));

        Map<String, SeriesProgressReadRepository.SeriesProgressCandidate> uniqueRows = new LinkedHashMap<>();
        for (SeriesProgressReadRepository.SeriesProgressCandidate row : pageRows) {
            uniqueRows.putIfAbsent(row.getSeriesTmdbId(), row);
        }
        Map<String, CompletableFuture<Enrichment>> pending = new LinkedHashMap<>();
        uniqueRows.forEach((seriesTmdbId, row) -> pending.put(seriesTmdbId,
                resolveAsync(() -> enrichOne(
                        row, language, today, seasonProgressBySeries, coordinatesBySeries, includeLastWatchedTitle))));
        try {
            Map<String, Enrichment> result = new LinkedHashMap<>();
            pending.forEach((seriesTmdbId, future) -> result.put(seriesTmdbId, future.join()));
            return Map.copyOf(result);
        } catch (CompletionException failed) {
            cancelPending(pending);
            if (failed.getCause() instanceof Error fatal) throw fatal;
            if (failed.getCause() instanceof RuntimeException cause) throw cause;
            throw failed;
        } catch (RuntimeException | Error failed) {
            cancelPending(pending);
            throw failed;
        }
    }

    private void cancelPending(Map<String, CompletableFuture<Enrichment>> pending) {
        pending.values().forEach(future -> future.cancel(true));
    }

    private CompletableFuture<Enrichment> resolveAsync(Supplier<Enrichment> lookup) {
        var result = new CompletableFuture<Enrichment>();
        AtomicBoolean started = new AtomicBoolean();
        var task = new ShutdownAwareRunnable() {
            @Override
            public void run() {
                if (result.isCancelled()) return;
                started.set(true);
                if (result.isCancelled()) return;
                try {
                    result.complete(lookup.get());
                } catch (RuntimeException | Error failed) {
                    result.completeExceptionally(failed);
                }
            }

            @Override
            public boolean hasStarted() {
                return started.get();
            }

            @Override
            public void onShutdownRejection() {
                result.complete(UNAVAILABLE);
            }
        };
        try {
            metadataExecutor.execute(task);
        } catch (RejectedExecutionException rejected) {
            task.onShutdownRejection();
        }
        return result;
    }

    private Enrichment enrichOne(
            SeriesProgressReadRepository.SeriesProgressCandidate row,
            String language,
            LocalDate today,
            Map<String, List<SeasonProgressDTO>> seasonProgressBySeries,
            Map<String, Set<WatchedEpisodeCoordinate>> coordinatesBySeries,
            boolean includeLastWatchedTitle) {
        String seriesTmdbId = row.getSeriesTmdbId();
        TmdbLookupResult<TmdbTvDisplayDetails> seriesLookup = tmdbClient.getTvDisplayDetails(seriesTmdbId, language);
        if (!(seriesLookup instanceof TmdbLookupResult.Found<TmdbTvDisplayDetails> found)) {
            return UNAVAILABLE;
        }

        TmdbTvDisplayDetails series = found.value();
        String lastEpisodeTitle = includeLastWatchedTitle ? resolveLastEpisodeTitle(row, language) : null;
        ProgressEpisodeDTO nextEpisode = null;
        try {
            nextEpisode = nextEpisodeResolver.resolveNext(
                    series,
                    language,
                    seasonProgressBySeries.getOrDefault(seriesTmdbId, List.of()),
                    coordinatesBySeries.getOrDefault(seriesTmdbId, Set.of()),
                    today);
        } catch (TmdbUnavailableException ignored) {
            // Presentation enrichment is optional; the numeric progress row remains usable.
        }

        return new Enrichment(
                series.name(), series.posterPath(), TmdbImagePathBuilder.backdropPath(series.backdropPath()),
                lastEpisodeTitle, nextEpisode);
    }

    private String resolveLastEpisodeTitle(
            SeriesProgressReadRepository.SeriesProgressCandidate row,
            String language) {
        Integer seasonNumber = row.getLastWatchedSeasonNumber();
        Integer episodeNumber = row.getLastWatchedEpisodeNumber();
        if (seasonNumber == null || episodeNumber == null) {
            return null;
        }

        TmdbLookupResult<TmdbEpisodeFullDetails> lookup = tmdbClient.getEpisodeFullDetails(
                row.getSeriesTmdbId(), seasonNumber, episodeNumber, language);
        return lookup instanceof TmdbLookupResult.Found<TmdbEpisodeFullDetails> found
                ? found.value().name()
                : null;
    }

    public record Enrichment(
            String seriesTitle,
            String seriesPosterPath,
            String seriesBackdropPath,
            String lastWatchedEpisodeTitle,
            ProgressEpisodeDTO nextEpisode) {

        public Enrichment(
                String seriesTitle,
                String seriesPosterPath,
                String lastWatchedEpisodeTitle,
                ProgressEpisodeDTO nextEpisode) {
            this(seriesTitle, seriesPosterPath, null, lastWatchedEpisodeTitle, nextEpisode);
        }
    }
}
