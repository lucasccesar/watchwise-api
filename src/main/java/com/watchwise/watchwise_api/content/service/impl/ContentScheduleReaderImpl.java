package com.watchwise.watchwise_api.content.service.impl;

import com.watchwise.watchwise_api.calendar.service.CalendarMovieReleaseDateSelector;
import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupOrigin;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieScheduleDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieReleaseDates;
import com.watchwise.watchwise_api.common.tmdb.TmdbNetwork;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvDisplayDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvFullDetails;
import com.watchwise.watchwise_api.content.service.ContentSchedule;
import com.watchwise.watchwise_api.content.service.ContentScheduleEpisode;
import com.watchwise.watchwise_api.content.service.ContentScheduleKey;
import com.watchwise.watchwise_api.content.service.ContentScheduleLookup;
import com.watchwise.watchwise_api.content.service.ContentScheduleReader;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@Service
public class ContentScheduleReaderImpl implements ContentScheduleReader {

    private final TmdbClient tmdbClient;
    private final Executor tmdbSeasonFetchExecutor;

    public ContentScheduleReaderImpl(
            TmdbClient tmdbClient,
            @Qualifier("tmdbSeasonFetchExecutor") Executor tmdbSeasonFetchExecutor) {
        this.tmdbClient = tmdbClient;
        this.tmdbSeasonFetchExecutor = tmdbSeasonFetchExecutor;
    }

    @Override
    public ContentScheduleLookup readMovie(String tmdbId, String region, String language) {
        TmdbLookupResult<TmdbMovieScheduleDetails> detailsLookup = tmdbClient.getMovieScheduleDetails(tmdbId, language);
        if (!(detailsLookup instanceof TmdbLookupResult.Found<TmdbMovieScheduleDetails> details)
                || details.value() == null) {
            return mapFailure(detailsLookup);
        }

        TmdbMovieReleaseDates embeddedReleaseDates = details.value().releaseDates();
        if (embeddedReleaseDates != null) {
            return new ContentScheduleLookup.Found(
                    movieSchedule(tmdbId, region, details.value(), embeddedReleaseDates, false),
                    details.origin());
        }

        TmdbLookupResult<TmdbMovieReleaseDates> releaseLookup = tmdbClient.getMovieReleaseDates(tmdbId, language);
        if (releaseLookup instanceof TmdbLookupResult.Found<TmdbMovieReleaseDates> found) {
            return new ContentScheduleLookup.Found(
                    movieSchedule(tmdbId, region, details.value(), found.value(), false),
                    details.origin());
        }
        return new ContentScheduleLookup.Found(
                movieSchedule(tmdbId, region, details.value(), null, true),
                details.origin());
    }

    @Override
    public ContentScheduleLookup readSeason(String seriesTmdbId, Integer seasonNumber, String region, String language) {
        return readSeason(seriesTmdbId, seasonNumber, region, language,
                tmdbClient::getSeasonEpisodeDetails, this::readDisplaySeriesSummary);
    }

    @Override
    public ContentScheduleLookup readCalendarSeason(String seriesTmdbId, Integer seasonNumber, String region, String language) {
        return readSeason(seriesTmdbId, seasonNumber, region, language,
                tmdbClient::getCalendarSeasonDetails, this::readFullSeriesSummary);
    }

    @Override
    public ContentScheduleLookup readCalendarSeasonFresh(
            String seriesTmdbId, Integer seasonNumber, String region, String language) {
        return readSeason(seriesTmdbId, seasonNumber, region, language,
                tmdbClient::refreshCalendarSeasonDetails, this::refreshFullSeriesSummary);
    }

    private ContentScheduleLookup readSeason(
            String seriesTmdbId,
            Integer seasonNumber,
            String region,
            String language,
            SeasonDetailsReader seasonDetailsReader,
            SeriesSummaryReader tvDetailsReader) {
        if (seasonNumber == null || seasonNumber <= 0) {
            return new ContentScheduleLookup.NotFound(seasonNumber);
        }

        TmdbLookupResult<TmdbSeasonFullDetails> seasonLookup =
                seasonDetailsReader.read(seriesTmdbId, seasonNumber, language);
        if (!(seasonLookup instanceof TmdbLookupResult.Found<TmdbSeasonFullDetails> season)
                || season.value() == null) {
            return mapFailure(seasonLookup, seasonNumber);
        }

        TmdbLookupResult<SeriesSummary> seriesLookup = tvDetailsReader.read(seriesTmdbId, language);
        return mapSeasonLookups(seriesTmdbId, seasonNumber, seasonLookup, seriesLookup);
    }

    @Override
    public ContentScheduleLookup readCalendarSeason(
            String seriesTmdbId,
            Integer seasonNumber,
            String region,
            String language,
            TmdbLookupResult<TmdbSeasonFullDetails> seasonLookup,
            TmdbLookupResult<TmdbTvFullDetails> seriesLookup) {
        if (seasonNumber == null || seasonNumber <= 0) {
            return new ContentScheduleLookup.NotFound(seasonNumber);
        }
        return mapSeasonLookups(seriesTmdbId, seasonNumber, seasonLookup,
                seriesLookup == null ? null : mapSeriesSummary(seriesLookup, this::fromFullDetails));
    }

    private ContentScheduleLookup mapSeasonLookups(
            String seriesTmdbId,
            Integer seasonNumber,
            TmdbLookupResult<TmdbSeasonFullDetails> seasonLookup,
            TmdbLookupResult<SeriesSummary> seriesLookup) {
        if (!(seasonLookup instanceof TmdbLookupResult.Found<TmdbSeasonFullDetails> season)
                || season.value() == null) {
            return mapFailure(seasonLookup, seasonNumber);
        }
        if (!(seriesLookup instanceof TmdbLookupResult.Found<SeriesSummary> series)
                || series.value() == null) {
            return mapFailure(seriesLookup);
        }

        List<TmdbEpisodeSummary> tmdbEpisodes = season.value().episodes();
        List<ContentScheduleEpisode> episodes = toEpisodes(seriesTmdbId, seasonNumber, tmdbEpisodes);
        Integer expectedEpisodeCount = expectedEpisodeCount(series.value(), seasonNumber);
        Map<Integer, Integer> expectedCounts = expectedEpisodeCount == null
                ? Map.of()
                : Map.of(seasonNumber, expectedEpisodeCount);
        ContentSchedule schedule = new ContentSchedule(
                ContentScheduleKey.season(seriesTmdbId, seasonNumber),
                parseDate(season.value().airDate()),
                series.value().status(),
                episodes,
                isTrustedEpisodeList(tmdbEpisodes),
                false,
                nonBlankOr(series.value().name(), seriesTmdbId),
                series.value().posterPath(),
                null,
                networkName(series.value().networks()),
                expectedCounts);
        return new ContentScheduleLookup.Found(
                schedule,
                season.origin(),
                Map.of(seasonNumber, season.origin()),
                series.origin());
    }

    @Override
    public ContentScheduleLookup readSeries(String seriesTmdbId, String region, String language) {
        return readSeries(seriesTmdbId, region, language,
                this::readDisplaySeriesSummary, tmdbClient::getSeasonEpisodeDetails);
    }

    @Override
    public ContentScheduleLookup readSeriesSummary(String seriesTmdbId, String language) {
        TmdbLookupResult<SeriesSummary> summaryLookup = readDisplaySeriesSummary(seriesTmdbId, language);
        if (!(summaryLookup instanceof TmdbLookupResult.Found<SeriesSummary> series) || series.value() == null) {
            return mapFailure(summaryLookup);
        }
        SeriesSummary details = series.value();
        ContentSchedule schedule = new ContentSchedule(
                ContentScheduleKey.series(seriesTmdbId),
                parseDate(details.firstAirDate()),
                details.status(),
                List.of(),
                false,
                false,
                nonBlankOr(details.name(), seriesTmdbId),
                details.posterPath(),
                null,
                networkName(details.networks()),
                Map.of());
        return new ContentScheduleLookup.Found(schedule, series.origin());
    }

    @Override
    public ContentScheduleLookup readCalendarSeries(String seriesTmdbId, String region, String language) {
        return readSeries(seriesTmdbId, region, language,
                this::readFullSeriesSummary, tmdbClient::getCalendarSeasonDetails);
    }

    @Override
    public ContentScheduleLookup readCalendarSeries(
            String seriesTmdbId,
            String region,
            String language,
            TmdbLookupResult<TmdbTvFullDetails> seriesLookup,
            Map<Integer, TmdbLookupResult<TmdbSeasonFullDetails>> preparedSeasonLookups) {
        return readSeries(seriesTmdbId, region, language,
                this::readFullSeriesSummary, tmdbClient::getCalendarSeasonDetails,
                seriesLookup == null ? null : mapSeriesSummary(seriesLookup, this::fromFullDetails),
                preparedSeasonLookups == null ? Map.of() : preparedSeasonLookups);
    }

    @Override
    public ContentScheduleLookup readCalendarSeriesFresh(String seriesTmdbId, String region, String language) {
        return readSeries(seriesTmdbId, region, language,
                this::refreshFullSeriesSummary, tmdbClient::refreshCalendarSeasonDetails);
    }

    private ContentScheduleLookup readSeries(
            String seriesTmdbId,
            String region,
            String language,
            SeriesSummaryReader tvDetailsReader,
            SeasonDetailsReader seasonDetailsReader) {
        return readSeries(seriesTmdbId, region, language, tvDetailsReader, seasonDetailsReader, null, Map.of());
    }

    private ContentScheduleLookup readSeries(
            String seriesTmdbId,
            String region,
            String language,
            SeriesSummaryReader tvDetailsReader,
            SeasonDetailsReader seasonDetailsReader,
            TmdbLookupResult<SeriesSummary> preparedSeriesLookup,
            Map<Integer, TmdbLookupResult<TmdbSeasonFullDetails>> preparedSeasonLookups) {
        TmdbLookupResult<SeriesSummary> seriesLookup = preparedSeriesLookup == null
                ? tvDetailsReader.read(seriesTmdbId, language)
                : preparedSeriesLookup;
        if (!(seriesLookup instanceof TmdbLookupResult.Found<SeriesSummary> series)
                || series.value() == null) {
            return mapFailure(seriesLookup);
        }

        SeriesSummary details = series.value();
        Map<Integer, Integer> expectedCounts = regularSeasonCounts(details);
        boolean complete = details.seasons() != null
                && regularSeasonSummariesAreTrustworthy(details);
        List<CompletableFuture<TmdbLookupResult<TmdbSeasonFullDetails>>> seasonFutures = expectedCounts.entrySet().stream()
                .map(entry -> preparedSeasonLookups.containsKey(entry.getKey())
                        ? CompletableFuture.completedFuture(preparedSeasonLookups.get(entry.getKey()))
                        : CompletableFuture.supplyAsync(
                                () -> seasonDetailsReader.read(seriesTmdbId, entry.getKey(), language),
                                tmdbSeasonFetchExecutor))
                .toList();
        List<TmdbLookupResult<TmdbSeasonFullDetails>> seasonLookups = seasonFutures.stream()
                .map(CompletableFuture::join)
                .toList();

        List<ContentScheduleEpisode> episodes = new ArrayList<>();
        Map<Integer, TmdbLookupOrigin> seasonOrigins = new LinkedHashMap<>();
        List<Integer> seasonNumbers = new ArrayList<>(expectedCounts.keySet());
        for (int index = 0; index < seasonLookups.size(); index++) {
            Integer seasonNumber = seasonNumbers.get(index);
            TmdbLookupResult<TmdbSeasonFullDetails> lookup = seasonLookups.get(index);
            if (lookup instanceof TmdbLookupResult.NotFound<?>) {
                return new ContentScheduleLookup.NotFound(seasonNumber);
            }
            if (!(lookup instanceof TmdbLookupResult.Found<TmdbSeasonFullDetails> found)
                    || found.value() == null) {
                return new ContentScheduleLookup.Unavailable();
            }

            List<TmdbEpisodeSummary> tmdbEpisodes = found.value().episodes();
            episodes.addAll(toEpisodes(seriesTmdbId, seasonNumber, tmdbEpisodes));
            seasonOrigins.put(seasonNumber, found.origin());
            if (!isTrustedEpisodeList(tmdbEpisodes) || tmdbEpisodes.size() != expectedCounts.get(seasonNumber)) {
                complete = false;
            }
        }

        ContentSchedule schedule = new ContentSchedule(
                ContentScheduleKey.series(seriesTmdbId),
                parseDate(details.firstAirDate()),
                details.status(),
                episodes,
                complete,
                false,
                nonBlankOr(details.name(), seriesTmdbId),
                details.posterPath(),
                null,
                networkName(details.networks()),
                expectedCounts);
        return new ContentScheduleLookup.Found(schedule, series.origin(), seasonOrigins);
    }

    private Map<Integer, Integer> regularSeasonCounts(SeriesSummary series) {
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        Optional.ofNullable(series.seasons()).orElseGet(List::of).stream()
                .filter(Objects::nonNull)
                .filter(summary -> summary.seasonNumber() != null && summary.seasonNumber() > 0)
                .sorted(Comparator.comparing(TmdbSeasonSummary::seasonNumber))
                .forEach(summary -> {
                    Integer episodeCount = summary.episodeCount();
                    if (episodeCount != null && episodeCount >= 0) {
                        counts.putIfAbsent(summary.seasonNumber(), episodeCount);
                    }
                });
        return counts;
    }

    private Integer expectedEpisodeCount(SeriesSummary series, Integer seasonNumber) {
        List<TmdbSeasonSummary> matchingSeasons = Optional.ofNullable(series.seasons()).orElseGet(List::of).stream()
                .filter(Objects::nonNull)
                .filter(summary -> Objects.equals(summary.seasonNumber(), seasonNumber))
                .toList();
        if (matchingSeasons.size() != 1) {
            return null;
        }
        Integer expectedCount = matchingSeasons.getFirst().episodeCount();
        return expectedCount != null && expectedCount >= 0 ? expectedCount : null;
    }

    private boolean regularSeasonSummariesAreTrustworthy(SeriesSummary series) {
        List<TmdbSeasonSummary> regularSeasons = Optional.ofNullable(series.seasons()).orElseGet(List::of).stream()
                .filter(Objects::nonNull)
                .filter(summary -> summary.seasonNumber() != null && summary.seasonNumber() > 0)
                .toList();
        return regularSeasons.stream()
                .allMatch(summary -> summary.episodeCount() != null && summary.episodeCount() >= 0)
                && regularSeasons.stream().map(TmdbSeasonSummary::seasonNumber).distinct().count() == regularSeasons.size();
    }

    private List<ContentScheduleEpisode> toEpisodes(
            String seriesTmdbId,
            Integer seasonNumber,
            List<TmdbEpisodeSummary> tmdbEpisodes) {
        if (tmdbEpisodes == null) {
            return List.of();
        }
        return tmdbEpisodes.stream()
                .filter(Objects::nonNull)
                .map(episode -> new ContentScheduleEpisode(
                        seriesTmdbId,
                        seasonNumber,
                        episode.episodeNumber(),
                        parseDate(episode.airDate()),
                        nonBlankOr(episode.name(), fallbackEpisodeTitle(episode.episodeNumber())),
                        episode.stillPath()))
                .toList();
    }

    private boolean isTrustedEpisodeList(List<TmdbEpisodeSummary> episodes) {
        return episodes != null
                && episodes.stream().allMatch(episode -> episode != null
                && episode.episodeNumber() != null
                && episode.episodeNumber() > 0)
                && episodes.stream().map(TmdbEpisodeSummary::episodeNumber).distinct().count() == episodes.size();
    }

    private ContentScheduleLookup mapFailure(TmdbLookupResult<?> lookup) {
        return mapFailure(lookup, null);
    }

    private ContentScheduleLookup mapFailure(TmdbLookupResult<?> lookup, Integer seasonNumber) {
        if (lookup instanceof TmdbLookupResult.NotFound<?>) {
            return new ContentScheduleLookup.NotFound(seasonNumber);
        }
        return new ContentScheduleLookup.Unavailable();
    }

    private LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.substring(0, 10));
        } catch (DateTimeParseException | IndexOutOfBoundsException ignored) {
            return null;
        }
    }

    private String fallbackEpisodeTitle(Integer episodeNumber) {
        return episodeNumber == null ? "Episode" : "Episode " + episodeNumber;
    }

    private ContentSchedule movieSchedule(
            String tmdbId,
            String region,
            TmdbMovieScheduleDetails details,
            TmdbMovieReleaseDates releaseDates,
            boolean releaseDateLookupUnavailable) {
        CalendarMovieReleaseDateSelector.SelectedRelease selected =
                CalendarMovieReleaseDateSelector.selectRelease(releaseDates, region)
                        .orElse(new CalendarMovieReleaseDateSelector.SelectedRelease(null, null));
        return new ContentSchedule(
                ContentScheduleKey.movie(tmdbId),
                selected.date(),
                details.status(),
                List.of(),
                true,
                releaseDateLookupUnavailable,
                nonBlankOr(details.title(), tmdbId),
                details.posterPath(),
                selected.time(),
                null,
                Map.of());
    }

    private String networkName(List<TmdbNetwork> networks) {
        if (networks == null) {
            return null;
        }
        List<String> distinctNames = networks.stream()
                .filter(Objects::nonNull)
                .map(TmdbNetwork::name)
                .filter(value -> value != null && !value.isBlank())
                .distinct()
                .toList();
        return distinctNames.size() == 1 ? distinctNames.get(0) : null;
    }

    private String nonBlankOr(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private record SeriesSummary(
            String name,
            String firstAirDate,
            String status,
            String posterPath,
            List<TmdbSeasonSummary> seasons,
            List<TmdbNetwork> networks) {
    }

    private TmdbLookupResult<SeriesSummary> readDisplaySeriesSummary(String seriesTmdbId, String language) {
        return mapSeriesSummary(tmdbClient.getTvDisplayDetails(seriesTmdbId, language), this::fromDisplayDetails);
    }

    private TmdbLookupResult<SeriesSummary> readFullSeriesSummary(String seriesTmdbId, String language) {
        return mapSeriesSummary(tmdbClient.getTvFullDetails(seriesTmdbId, language), this::fromFullDetails);
    }

    private TmdbLookupResult<SeriesSummary> refreshFullSeriesSummary(String seriesTmdbId, String language) {
        return mapSeriesSummary(tmdbClient.refreshTvFullDetails(seriesTmdbId, language), this::fromFullDetails);
    }

    private <T> TmdbLookupResult<SeriesSummary> mapSeriesSummary(
            TmdbLookupResult<T> lookup, Function<T, SeriesSummary> mapper) {
        if (lookup instanceof TmdbLookupResult.Found<T> found && found.value() != null) {
            return new TmdbLookupResult.Found<>(mapper.apply(found.value()), found.origin());
        }
        return lookup != null && lookup.isNotFound()
                ? new TmdbLookupResult.NotFound<>()
                : new TmdbLookupResult.Unavailable<>();
    }

    private SeriesSummary fromDisplayDetails(TmdbTvDisplayDetails details) {
        return new SeriesSummary(details.name(), details.firstAirDate(), details.status(),
                details.posterPath(), details.seasons(), details.networks());
    }

    private SeriesSummary fromFullDetails(TmdbTvFullDetails details) {
        return new SeriesSummary(details.name(), details.firstAirDate(), details.status(),
                details.posterPath(), details.seasons(), details.networks());
    }

    @FunctionalInterface
    private interface SeasonDetailsReader {

        TmdbLookupResult<TmdbSeasonFullDetails> read(String seriesTmdbId, Integer seasonNumber, String language);
    }

    @FunctionalInterface
    private interface SeriesSummaryReader {

        TmdbLookupResult<SeriesSummary> read(String seriesTmdbId, String language);
    }
}
