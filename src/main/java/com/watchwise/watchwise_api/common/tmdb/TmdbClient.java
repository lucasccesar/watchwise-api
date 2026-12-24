package com.watchwise.watchwise_api.common.tmdb;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.watchwise.watchwise_api.common.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

@Slf4j
@Component
@RequiredArgsConstructor
public class TmdbClient {

    public static final String LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE = "en-US";

    private final RestClient tmdbRestClient;
    private TmdbImageTransport imageTransport;

    @Autowired
    void setImageTransport(TmdbImageTransport imageTransport) {
        this.imageTransport = imageTransport;
    }

    private Cache<String, TmdbLookupResult<TmdbContentImages>> tmdbContentImagesCache;

    @Autowired
    void setTmdbContentImagesCache(Cache<String, TmdbLookupResult<TmdbContentImages>> tmdbContentImagesCache) {
        this.tmdbContentImagesCache = tmdbContentImagesCache;
    }

    private Cache<String, TmdbLookupResult<TmdbMovieScheduleDetails>> tmdbMovieScheduleDetailsCache =
            Caffeine.newBuilder().maximumSize(1000).build();

    @Autowired
    void setTmdbMovieScheduleDetailsCache(
            Cache<String, TmdbLookupResult<TmdbMovieScheduleDetails>> tmdbMovieScheduleDetailsCache) {
        this.tmdbMovieScheduleDetailsCache = tmdbMovieScheduleDetailsCache;
    }

    public TmdbLookupResult<TmdbImageBytes> getImageBytes(String storedPath) {
        String path = normalizeImagePath(storedPath);
        return callWithRetry(() -> imageTransport.fetch(path), "image " + path);
    }

    public static String normalizeImagePath(String storedPath) {
        if (storedPath == null || storedPath.isBlank() || storedPath.chars().anyMatch(Character::isWhitespace)) {
            throw new BadRequestException("Invalid TMDB image path");
        }
        String path = storedPath.startsWith("/") ? storedPath : "/" + storedPath;
        if (storedPath.contains("://") || storedPath.startsWith("http:")) {
            URI uri;
            try {
                uri = URI.create(storedPath);
            } catch (IllegalArgumentException invalid) {
                throw new BadRequestException("Invalid TMDB image path");
            }
            if (!"https".equals(uri.getScheme()) || !"image.tmdb.org".equals(uri.getHost())
                    || uri.getPort() != -1 || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                throw new BadRequestException("Invalid TMDB image path");
            }
            path = uri.getRawPath();
            if (path == null || !path.startsWith("/t/p/")) {
                throw new BadRequestException("Invalid TMDB image path");
            }
        } else if (storedPath.startsWith("//") || storedPath.indexOf(':') >= 0) {
            throw new BadRequestException("Invalid TMDB image path");
        }
        if (!path.matches("/[A-Za-z0-9/_\\.-]+") || path.contains("..") || path.contains("//")
                || path.endsWith("/") || path.equals("/")) {
            throw new BadRequestException("Invalid TMDB image path");
        }
        return storedPath.startsWith("https://") ? storedPath : path;
    }

    private final Cache<String, TmdbLookupResult<TmdbMovieFullDetails>> tmdbMovieFullDetailsCache;
    private final Cache<String, TmdbLookupResult<TmdbTvFullDetails>> tmdbTvFullDetailsCache;
    private final Cache<String, TmdbLookupResult<TmdbTvDisplayDetails>> tmdbTvDisplayDetailsCache;
    private final Cache<String, TmdbLookupResult<TmdbSeasonFullDetails>> tmdbSeasonFullDetailsCache;
    private final Cache<String, TmdbLookupResult<TmdbEpisodeFullDetails>> tmdbEpisodeFullDetailsCache;
    private final Cache<String, TmdbLookupResult<TmdbEpisodeImages>> tmdbEpisodeImagesCache;
    private final Cache<String, TmdbLookupResult<TmdbMovieReleaseDates>> tmdbMovieReleaseDatesCache;
    private final Cache<String, TmdbLookupResult<TmdbSeasonFullDetails>> tmdbCalendarSeasonDetailsCache;
    private final Cache<TmdbSearchCacheKey, TmdbLookupResult<TmdbSearchPage<TmdbMovieSearchResult>>> tmdbMovieSearchCache;
    private final Cache<TmdbSearchCacheKey, TmdbLookupResult<TmdbSearchPage<TmdbTvSearchResult>>> tmdbTvSearchCache;
    private final Cache<TmdbSearchCacheKey, TmdbLookupResult<TmdbSearchPage<TmdbPersonSearchResult>>> tmdbPersonSearchCache;
    private final Cache<TmdbSearchCacheKey, TmdbLookupResult<TmdbSearchPage<TmdbMultiSearchResult>>> tmdbMultiSearchCache;
    private final Cache<String, TmdbLookupResult<TmdbSearchPage<TmdbMovieSearchResult>>> tmdbMovieDiscoveryCache;
    private final Cache<String, TmdbLookupResult<TmdbSearchPage<TmdbTvSearchResult>>> tmdbTvDiscoveryCache;
    private final Cache<String, TmdbLookupResult<TmdbTvContentRatings>> tmdbTvContentRatingsCache;
    private final Cache<String, TmdbLookupResult<TmdbPersonAggregate>> tmdbPersonAggregateCache;
    private final Cache<String, TmdbLookupResult<TmdbPersonDetails>> tmdbPersonDetailsCache;
    private final Cache<String, TmdbLookupResult<TmdbSearchPage<TmdbTrendingMovieResult>>> tmdbTrendingMovieCache;
    private final Cache<String, TmdbLookupResult<TmdbSearchPage<TmdbTrendingTvResult>>> tmdbTrendingTvCache;
    private final Cache<String, TmdbLookupResult<TmdbCardMetadata>> tmdbCardMetadataCache;
    private final ConcurrentMap<TmdbCardMetadataFlightKey,
            CardMetadataFlight> cardMetadataFlights = new ConcurrentHashMap<>();

    static record TmdbCardMetadataFlightKey(TmdbCardMetadataKey key, String language) {
    }

    static final class CardMetadataFlight {

        private final CompletableFuture<TmdbLookupResult<TmdbCardMetadata>> result = new CompletableFuture<>();
        private final AtomicInteger references = new AtomicInteger(1);
        private final AtomicBoolean acceptingWaiters = new AtomicBoolean(true);
        private final ConcurrentMap<TmdbCardMetadataFlightKey, CardMetadataFlight> flights;

        CardMetadataFlight(ConcurrentMap<TmdbCardMetadataFlightKey, CardMetadataFlight> flights) {
            this.flights = flights;
        }

        boolean tryAcquireWaiter(TmdbCardMetadataFlightKey key) {
            while (acceptingWaiters.get()) {
                int currentReferences = references.get();
                if (references.compareAndSet(currentReferences, currentReferences + 1)) {
                    if (acceptingWaiters.get()) {
                        return true;
                    }
                    release(key);
                    return false;
                }
            }
            return false;
        }

        void stopAcceptingWaiters() {
            acceptingWaiters.set(false);
        }

        void release(TmdbCardMetadataFlightKey key) {
            if (references.decrementAndGet() == 0 && !acceptingWaiters.get()) {
                flights.remove(key, this);
            }
        }

        void complete(TmdbLookupResult<TmdbCardMetadata> value) {
            result.complete(value);
        }

        void completeExceptionally(Throwable failure) {
            result.completeExceptionally(failure);
        }

        TmdbLookupResult<TmdbCardMetadata> awaitResult() {
            return result.join();
        }
    }

    public TmdbLookupResult<TmdbSearchPage<TmdbMovieSearchResult>> searchMovies(
            String query, String language, int page) {
        return searchMovies(query, language, null, page);
    }

    public TmdbLookupResult<TmdbSearchPage<TmdbMovieSearchResult>> searchMovies(
            String query, String language, String region, int page) {
        String trimmedQuery = query.trim();
        TmdbSearchCacheKey key = TmdbSearchCacheKey.of(trimmedQuery, TmdbSearchType.MOVIE, language, region, page);
        return cachedLookup(tmdbMovieSearchCache, key, () -> callWithRetry(() -> tmdbRestClient.get()
                        .uri(uriBuilder -> {
                            var builder = uriBuilder.path("/search/movie")
                                    .queryParam("query", "{query}")
                                    .queryParam("language", language)
                                    .queryParam("page", page)
                                    .queryParam("include_adult", false);
                            if (region != null && !region.isBlank()) {
                                builder.queryParam("region", region);
                            }
                            return builder.build(trimmedQuery);
                        })
                        .retrieve()
                        .body(new ParameterizedTypeReference<TmdbSearchPage<TmdbMovieSearchResult>>() {}),
                "movie search"));
    }

    public TmdbLookupResult<TmdbSearchPage<TmdbTvSearchResult>> searchTv(
            String query, String language, int page) {
        String trimmedQuery = query.trim();
        TmdbSearchCacheKey key = TmdbSearchCacheKey.of(trimmedQuery, TmdbSearchType.TV, language, page);
        return cachedLookup(tmdbTvSearchCache, key, () -> callWithRetry(() -> tmdbRestClient.get()
                        .uri(uriBuilder -> uriBuilder.path("/search/tv")
                                .queryParam("query", "{query}")
                                .queryParam("language", language)
                                .queryParam("page", page)
                                .queryParam("include_adult", false)
                                .build(trimmedQuery))
                        .retrieve()
                        .body(new ParameterizedTypeReference<TmdbSearchPage<TmdbTvSearchResult>>() {}),
                "tv search"));
    }

    public TmdbLookupResult<TmdbSearchPage<TmdbPersonSearchResult>> searchPeople(
            String query, String language, int page) {
        String trimmedQuery = query.trim();
        TmdbSearchCacheKey key = TmdbSearchCacheKey.of(trimmedQuery, TmdbSearchType.PERSON, language, page);
        return cachedLookup(tmdbPersonSearchCache, key, () -> callWithRetry(() -> tmdbRestClient.get()
                        .uri(uriBuilder -> uriBuilder.path("/search/person")
                                .queryParam("query", "{query}")
                                .queryParam("language", language)
                                .queryParam("page", page)
                                .queryParam("include_adult", false)
                                .build(trimmedQuery))
                        .retrieve()
                        .body(new ParameterizedTypeReference<TmdbSearchPage<TmdbPersonSearchResult>>() {}),
                "person search"));
    }

    public TmdbLookupResult<TmdbSearchPage<TmdbMultiSearchResult>> searchMulti(
            String query, String language, int page) {
        String trimmedQuery = query.trim();
        TmdbSearchCacheKey key = TmdbSearchCacheKey.of(trimmedQuery, TmdbSearchType.MULTI, language, page);
        return cachedLookup(tmdbMultiSearchCache, key, () -> callWithRetry(() -> tmdbRestClient.get()
                        .uri(uriBuilder -> uriBuilder.path("/search/multi")
                                .queryParam("query", "{query}")
                                .queryParam("language", language)
                                .queryParam("page", page)
                                .queryParam("include_adult", false)
                                .build(trimmedQuery))
                        .retrieve()
                        .body(new ParameterizedTypeReference<TmdbSearchPage<TmdbMultiSearchResult>>() {}),
                "multi search"));
    }

    public TmdbLookupResult<TmdbSearchPage<TmdbMovieSearchResult>> getPopularMovies(int page, String language) {
        return cachedLookup(tmdbMovieDiscoveryCache, discoveryCacheKey("movie-popular", page, language),
                () -> loadDiscoveryPage("/movie/popular", page, language,
                        new ParameterizedTypeReference<TmdbSearchPage<TmdbMovieSearchResult>>() {},
                        "popular movies"));
    }

    public TmdbLookupResult<TmdbSearchPage<TmdbMovieSearchResult>> getTopRatedMovies(int page, String language) {
        return cachedLookup(tmdbMovieDiscoveryCache, discoveryCacheKey("movie-top-rated", page, language),
                () -> loadDiscoveryPage("/movie/top_rated", page, language,
                        new ParameterizedTypeReference<TmdbSearchPage<TmdbMovieSearchResult>>() {},
                        "top rated movies"));
    }

    public TmdbLookupResult<TmdbSearchPage<TmdbTvSearchResult>> getPopularSeries(int page, String language) {
        return cachedLookup(tmdbTvDiscoveryCache, discoveryCacheKey("tv-popular", page, language),
                () -> loadDiscoveryPage("/tv/popular", page, language,
                        new ParameterizedTypeReference<TmdbSearchPage<TmdbTvSearchResult>>() {},
                        "popular series"));
    }

    public TmdbLookupResult<TmdbSearchPage<TmdbTvSearchResult>> getTopRatedSeries(int page, String language) {
        return cachedLookup(tmdbTvDiscoveryCache, discoveryCacheKey("tv-top-rated", page, language),
                () -> loadDiscoveryPage("/tv/top_rated", page, language,
                        new ParameterizedTypeReference<TmdbSearchPage<TmdbTvSearchResult>>() {},
                        "top rated series"));
    }

    public TmdbLookupResult<TmdbSearchPage<TmdbTrendingMovieResult>> getTrendingMovies(
            String timeWindow, String language) {
        return getTrendingMovies(timeWindow, language, 1);
    }

    public TmdbLookupResult<TmdbSearchPage<TmdbTrendingMovieResult>> getTrendingMovies(
            String timeWindow, String language, int page) {
        return cachedLookup(tmdbTrendingMovieCache, trendingCacheKey(timeWindow, page, language),
                () -> callWithRetry(() -> tmdbRestClient.get()
                                .uri(uriBuilder -> uriBuilder.path("/trending/movie/{timeWindow}")
                                        .queryParam("language", language)
                                        .queryParam("page", page)
                                        .build(timeWindow))
                                .retrieve()
                                .body(new ParameterizedTypeReference<TmdbSearchPage<TmdbTrendingMovieResult>>() {}),
                        "trending movies " + timeWindow + " page " + page));
    }

    public TmdbLookupResult<TmdbSearchPage<TmdbTrendingTvResult>> getTrendingSeries(
            String timeWindow, String language) {
        return getTrendingSeries(timeWindow, language, 1);
    }

    public TmdbLookupResult<TmdbSearchPage<TmdbTrendingTvResult>> getTrendingSeries(
            String timeWindow, String language, int page) {
        return cachedLookup(tmdbTrendingTvCache, trendingCacheKey(timeWindow, page, language),
                () -> callWithRetry(() -> tmdbRestClient.get()
                                .uri(uriBuilder -> uriBuilder.path("/trending/tv/{timeWindow}")
                                        .queryParam("language", language)
                                        .queryParam("page", page)
                                        .build(timeWindow))
                                .retrieve()
                                .body(new ParameterizedTypeReference<TmdbSearchPage<TmdbTrendingTvResult>>() {}),
                        "trending series " + timeWindow + " page " + page));
    }

    public TmdbLookupResult<TmdbTvContentRatings> getTvContentRatings(String tmdbId, String language) {
        return cachedLookup(tmdbTvContentRatingsCache, "tv-content-ratings|" + tmdbId + "|" + language,
                () -> callWithRetry(() -> tmdbRestClient.get()
                                .uri(uriBuilder -> uriBuilder.path("/tv/{id}/content_ratings")
                                        .build(tmdbId))
                                .retrieve()
                                .body(TmdbTvContentRatings.class),
                        "tv content ratings " + tmdbId));
    }

    public TmdbLookupResult<TmdbTvDisplayDetails> getTvDisplayDetails(String tmdbId, String language) {
        String key = tmdbId + "|" + language;
        TmdbCardMetadataKey cardKey = new TmdbCardMetadataKey(
                TmdbCardMetadataKey.Type.SERIES, tmdbId, null, null, null);
        TmdbLookupResult<TmdbTvFullDetails> fullDetails = tmdbTvFullDetailsCache.getIfPresent(key);
        if (fullDetails instanceof TmdbLookupResult.Found<TmdbTvFullDetails> found && found.value() != null) {
            TmdbLookupResult<TmdbTvDisplayDetails> mapped = new TmdbLookupResult.Found<>(
                    toTvDisplayDetails(found.value()), TmdbLookupOrigin.CACHE);
            return cacheCardMetadata(cardKey, language, mapped, this::tvDisplayCardMetadata);
        }
        if (fullDetails instanceof TmdbLookupResult.NotFound<TmdbTvFullDetails>) {
            return new TmdbLookupResult.NotFound<>();
        }
        TmdbLookupResult<TmdbTvDisplayDetails> result = cachedLookup(tmdbTvDisplayDetailsCache, key,
                () -> callWithRetry(() -> tmdbRestClient.get()
                                .uri(uriBuilder -> uriBuilder.path("/tv/{id}")
                                        .queryParam("language", language)
                                        .build(tmdbId))
                                .retrieve()
                                .body(TmdbTvDisplayDetails.class),
                        "tv display details " + tmdbId));
        return cacheCardMetadata(cardKey, language, result, this::tvDisplayCardMetadata);
    }

    public Optional<TmdbMovieDetails> getMovieDetails(String tmdbId) {
        return callWithRetry(() -> tmdbRestClient.get()
                        .uri("/movie/{id}", tmdbId)
                        .retrieve()
                        .body(TmdbMovieDetails.class),
                "movie " + tmdbId).toOptional();
    }

    public Optional<TmdbTvDetails> getTvDetails(String tmdbId) {
        return callWithRetry(() -> tmdbRestClient.get()
                        .uri("/tv/{id}", tmdbId)
                        .retrieve()
                        .body(TmdbTvDetails.class),
                "tv " + tmdbId).toOptional();
    }

    public Optional<TmdbPersonCredits> getPersonCombinedCredits(String personTmdbId) {
        return callWithRetry(() -> tmdbRestClient.get()
                        .uri("/person/{id}/combined_credits", personTmdbId)
                        .retrieve()
                        .body(TmdbPersonCredits.class),
                "person " + personTmdbId).toOptional();
    }

    public TmdbLookupResult<TmdbPersonDetails> getPersonDetails(String personTmdbId) {
        return cachedLookup(tmdbPersonDetailsCache, personTmdbId, () -> callWithRetry(() -> tmdbRestClient.get()
                        .uri("/person/{id}", personTmdbId)
                        .retrieve()
                        .body(TmdbPersonDetails.class),
                "person details " + personTmdbId));
    }

    public TmdbLookupResult<TmdbPersonAggregate> getPersonAggregate(String personTmdbId, String language) {
        TmdbLookupResult<TmdbPersonAggregate> result = cachedLookup(
                tmdbPersonAggregateCache, personTmdbId + "|" + language,
                () -> loadPersonAggregate(personTmdbId, language));
        if (result instanceof TmdbLookupResult.Found<TmdbPersonAggregate> found) {
            TmdbPersonDetails details = new TmdbPersonDetails(
                    found.value().id(), found.value().name(), found.value().profilePath(), found.value().birthday());
            tmdbPersonDetailsCache.put(personTmdbId,
                    new TmdbLookupResult.Found<>(details, found.origin()));
        }
        return result;
    }

    private TmdbLookupResult<TmdbPersonAggregate> loadPersonAggregate(String personTmdbId, String language) {
        TmdbLookupResult<Optional<TmdbPersonAggregate>> lookup = callWithRetry(() -> Optional.ofNullable(tmdbRestClient.get()
                        .uri(uriBuilder -> uriBuilder.path("/person/{id}")
                                .queryParam("language", language)
                                .queryParam("append_to_response", "combined_credits")
                                .build(personTmdbId))
                        .retrieve()
                        .body(TmdbPersonAggregate.class)),
                "person aggregate " + personTmdbId);
        if (lookup instanceof TmdbLookupResult.Found<Optional<TmdbPersonAggregate>> found) {
            return found.value()
                    .filter(TmdbClient::isUsablePersonAggregate)
                    .<TmdbLookupResult<TmdbPersonAggregate>>map(value -> new TmdbLookupResult.Found<>(value, found.origin()))
                    .orElseGet(TmdbLookupResult.Unavailable::new);
        }
        return lookup.isNotFound() ? new TmdbLookupResult.NotFound<>() : new TmdbLookupResult.Unavailable<>();
    }

    private static boolean isUsablePersonAggregate(TmdbPersonAggregate aggregate) {
        return aggregate.id() != null && aggregate.id().matches("\\d+");
    }

    public TmdbLookupResult<TmdbCardMetadata> getCardMetadata(TmdbCardMetadataKey key, String language) {
        return cachedCardMetadataLookup(key, language, () -> loadCardMetadata(key, language));
    }

    private TmdbLookupResult<TmdbCardMetadata> loadCardMetadata(TmdbCardMetadataKey key, String language) {
        return switch (key.type()) {
            case MOVIE -> mapLookup(callWithRetry(() -> tmdbRestClient.get()
                            .uri(uriBuilder -> uriBuilder.path("/movie/{id}")
                                    .queryParam("language", language).build(key.tmdbId()))
                            .retrieve().body(TmdbMovieFullDetails.class), "movie card metadata " + key.tmdbId()),
                    this::movieCardMetadata);
            case SERIES -> mapLookup(callWithRetry(() -> tmdbRestClient.get()
                            .uri(uriBuilder -> uriBuilder.path("/tv/{id}")
                                    .queryParam("language", language).build(key.tmdbId()))
                            .retrieve().body(TmdbTvFullDetails.class), "series card metadata " + key.tmdbId()),
                    this::tvCardMetadata);
            case SEASON -> mapLookup(callWithRetry(() -> tmdbRestClient.get()
                            .uri(uriBuilder -> uriBuilder.path("/tv/{seriesId}/season/{seasonNumber}")
                                    .queryParam("language", language)
                                    .build(key.seriesTmdbId(), key.seasonNumber()))
                            .retrieve().body(TmdbSeasonFullDetails.class), "season card metadata "
                            + key.seriesTmdbId() + "/" + key.seasonNumber()), this::seasonCardMetadata);
            case EPISODE -> mapLookup(callWithRetry(() -> tmdbRestClient.get()
                            .uri(uriBuilder -> uriBuilder.path(
                                            "/tv/{seriesId}/season/{seasonNumber}/episode/{episodeNumber}")
                                    .queryParam("language", language)
                                    .build(key.seriesTmdbId(), key.seasonNumber(), key.episodeNumber()))
                            .retrieve().body(TmdbEpisodeFullDetails.class), "episode card metadata "
                            + key.seriesTmdbId() + "/" + key.seasonNumber() + "/" + key.episodeNumber()),
                    this::episodeCardMetadata);
        };
    }

    private TmdbCardMetadata movieCardMetadata(TmdbMovieFullDetails details) {
        return movieScheduleCardMetadata(toMovieScheduleDetails(details));
    }

    private TmdbCardMetadata tvCardMetadata(TmdbTvFullDetails details) {
        return tvDisplayCardMetadata(toTvDisplayDetails(details));
    }

    private TmdbMovieScheduleDetails toMovieScheduleDetails(TmdbMovieFullDetails details) {
        return new TmdbMovieScheduleDetails(
                details.id(), details.title(), details.posterPath(), details.backdropPath(), details.releaseDate(),
                details.runtime(), details.genres(), details.status(), details.releaseDates(), details.voteAverage());
    }

    private TmdbTvDisplayDetails toTvDisplayDetails(TmdbTvFullDetails details) {
        return new TmdbTvDisplayDetails(
                details.id(), details.name(), details.firstAirDate(), details.posterPath(), details.backdropPath(),
                details.seasons(), details.voteAverage(), details.status(), details.networks(),
                details.episodeRunTime(), details.genres(), details.numberOfSeasons(), details.numberOfEpisodes());
    }

    private TmdbCardMetadata movieScheduleCardMetadata(TmdbMovieScheduleDetails details) {
        return new TmdbCardMetadata(
                details.title(), details.posterPath(), details.releaseDate(), details.runtime(),
                genreNames(details.genres()), null, details.backdropPath(), details.voteAverage());
    }

    private TmdbCardMetadata tvDisplayCardMetadata(TmdbTvDisplayDetails details) {
        Integer runtime = details.episodeRunTime() == null || details.episodeRunTime().isEmpty()
                ? null
                : (int) Math.round(details.episodeRunTime().stream().mapToInt(Integer::intValue).average().orElse(0));
        return new TmdbCardMetadata(
                details.name(), details.posterPath(), details.firstAirDate(), runtime,
                genreNames(details.genres()), details.numberOfSeasons(), details.backdropPath(),
                details.voteAverage(), details.numberOfEpisodes());
    }

    private TmdbCardMetadata episodeSummaryCardMetadata(TmdbEpisodeSummary episode) {
        return new TmdbCardMetadata(
                episode.name(), episode.stillPath(), episode.airDate(), episode.runtime(),
                null, null, episode.stillPath(), episode.voteAverage());
    }

    private TmdbLookupResult<TmdbSeasonFullDetails> cacheSeasonAndEpisodeCardMetadata(
            String seriesTmdbId, Integer seasonNumber, String language, TmdbLookupResult<TmdbSeasonFullDetails> result) {
        TmdbCardMetadataKey seasonKey = new TmdbCardMetadataKey(
                TmdbCardMetadataKey.Type.SEASON, null, seriesTmdbId, seasonNumber, null);
        cacheCardMetadata(seasonKey, language, result, this::seasonCardMetadata);
        if (result instanceof TmdbLookupResult.Found<TmdbSeasonFullDetails> found
                && found.value() != null && found.value().episodes() != null) {
            for (TmdbEpisodeSummary episode : found.value().episodes()) {
                if (episode == null || episode.episodeNumber() == null || episode.episodeNumber() <= 0) {
                    continue;
                }
                if (episode.seasonNumber() != null && !Objects.equals(seasonNumber, episode.seasonNumber())) {
                    continue;
                }
                TmdbCardMetadataKey episodeKey = new TmdbCardMetadataKey(
                        TmdbCardMetadataKey.Type.EPISODE, null, seriesTmdbId, seasonNumber, episode.episodeNumber());
                tmdbCardMetadataCache.put(episodeKey.cacheKey(language),
                        new TmdbLookupResult.Found<>(episodeSummaryCardMetadata(episode), found.origin()));
            }
        }
        return result;
    }

    private TmdbCardMetadata seasonCardMetadata(TmdbSeasonFullDetails details) {
        return new TmdbCardMetadata(
                details.name(), details.posterPath(), details.airDate(), null, null, null, null, details.voteAverage());
    }

    private TmdbCardMetadata episodeCardMetadata(TmdbEpisodeFullDetails details) {
        return new TmdbCardMetadata(
                details.name(), details.stillPath(), details.airDate(), details.runtime(), null, null,
                details.stillPath(), details.voteAverage());
    }

    private List<String> genreNames(List<TmdbGenre> genres) {
        if (genres == null) {
            return null;
        }
        return genres.stream()
                .filter(Objects::nonNull)
                .map(TmdbGenre::name)
                .filter(Objects::nonNull)
                .toList();
    }

    private <T> TmdbLookupResult<TmdbCardMetadata> mapLookup(
            TmdbLookupResult<T> result, Function<T, TmdbCardMetadata> mapper) {
        if (result instanceof TmdbLookupResult.Found<T> found) {
            return new TmdbLookupResult.Found<>(mapper.apply(found.value()), found.origin());
        }
        return result.isNotFound()
                ? new TmdbLookupResult.NotFound<>()
                : new TmdbLookupResult.Unavailable<>();
    }

    private <T> TmdbLookupResult<T> cacheCardMetadata(
            TmdbCardMetadataKey key,
            String language,
            TmdbLookupResult<T> result,
            Function<T, TmdbCardMetadata> mapper) {
        if (result instanceof TmdbLookupResult.Found<T> found) {
            tmdbCardMetadataCache.put(key.cacheKey(language), new TmdbLookupResult.Found<>(
                    mapper.apply(found.value()), found.origin()));
        }
        return result;
    }

    private TmdbLookupResult<TmdbCardMetadata> cachedCardMetadataLookup(
            TmdbCardMetadataKey key,
            String language,
            Supplier<TmdbLookupResult<TmdbCardMetadata>> loader) {
        String cacheKey = key.cacheKey(language);
        TmdbLookupResult<TmdbCardMetadata> cached = tmdbCardMetadataCache.getIfPresent(cacheKey);
        if (cached instanceof TmdbLookupResult.Found<TmdbCardMetadata> found) {
            return new TmdbLookupResult.Found<>(found.value(), TmdbLookupOrigin.CACHE);
        }

        TmdbCardMetadataFlightKey flightKey = new TmdbCardMetadataFlightKey(key, language);
        CardMetadataFlight newFlight = new CardMetadataFlight(cardMetadataFlights);
        CardMetadataFlight activeFlight =
                cardMetadataFlights.putIfAbsent(flightKey, newFlight);
        if (activeFlight != null) {
            if (activeFlight.tryAcquireWaiter(flightKey)) {
                return awaitCardMetadataFlight(flightKey, activeFlight, true);
            }
            return awaitCardMetadataFlight(flightKey, activeFlight, false);
        }

        try {
            TmdbLookupResult<TmdbCardMetadata> result = loader.get();
            if (result instanceof TmdbLookupResult.Found<TmdbCardMetadata>) {
                tmdbCardMetadataCache.put(cacheKey, result);
            }
            newFlight.complete(result);
            return result;
        } catch (RuntimeException | Error failure) {
            newFlight.completeExceptionally(failure);
            throw failure;
        } finally {
            newFlight.stopAcceptingWaiters();
            newFlight.release(flightKey);
        }
    }

    private TmdbLookupResult<TmdbCardMetadata> awaitCardMetadataFlight(
            TmdbCardMetadataFlightKey key,
            CardMetadataFlight flight,
            boolean releaseReference) {
        try {
            return flight.awaitResult();
        } catch (CompletionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw failure;
        } finally {
            if (releaseReference) {
                flight.release(key);
            }
        }
    }

    public TmdbLookupResult<TmdbMovieFullDetails> getMovieFullDetails(String tmdbId, String language) {
        TmdbCardMetadataKey key = new TmdbCardMetadataKey(
                TmdbCardMetadataKey.Type.MOVIE, tmdbId, null, null, null);
        TmdbLookupResult<TmdbMovieFullDetails> result = cachedLookup(tmdbMovieFullDetailsCache, tmdbId + "|" + language, () -> callWithRetry(() -> tmdbRestClient.get()
                        .uri(uriBuilder -> uriBuilder
                                .path("/movie/{id}")
                                .queryParam("append_to_response", "credits,watch/providers,alternative_titles,videos,external_ids,release_dates")
                                .queryParam("language", language)
                                .build(tmdbId))
                        .retrieve()
                        .body(TmdbMovieFullDetails.class),
                "movie full details " + tmdbId));
        return cacheCardMetadata(key, language, result, this::movieCardMetadata);
    }

    public TmdbLookupResult<TmdbMovieRuntimeDetails> getMovieRuntimeDetails(String tmdbId, String language) {
        String key = tmdbId + "|" + language;
        TmdbLookupResult<TmdbMovieFullDetails> fullDetails = tmdbMovieFullDetailsCache.getIfPresent(key);
        if (fullDetails instanceof TmdbLookupResult.Found<TmdbMovieFullDetails> found) {
            return new TmdbLookupResult.Found<>(
                    new TmdbMovieRuntimeDetails(found.value().id(), found.value().runtime()),
                    TmdbLookupOrigin.CACHE);
        }
        if (fullDetails instanceof TmdbLookupResult.NotFound<TmdbMovieFullDetails>) {
            return new TmdbLookupResult.NotFound<>();
        }
        return callWithRetry(() -> tmdbRestClient.get()
                        .uri(uriBuilder -> uriBuilder.path("/movie/{id}")
                                .queryParam("language", language)
                                .build(tmdbId))
                        .retrieve()
                        .body(TmdbMovieRuntimeDetails.class),
                "movie runtime details " + tmdbId);
    }

    public TmdbLookupResult<TmdbTvFullDetails> getTvFullDetails(String tmdbId, String language) {
        TmdbCardMetadataKey key = new TmdbCardMetadataKey(
                TmdbCardMetadataKey.Type.SERIES, tmdbId, null, null, null);
        TmdbLookupResult<TmdbTvFullDetails> result = cachedLookup(tmdbTvFullDetailsCache, tmdbId + "|" + language, () -> callWithRetry(() -> tmdbRestClient.get()
                        .uri(uriBuilder -> uriBuilder
                                .path("/tv/{id}")
                                .queryParam("append_to_response", "aggregate_credits,watch/providers,alternative_titles,videos,external_ids")
                                .queryParam("language", language)
                                .build(tmdbId))
                        .retrieve()
                        .body(TmdbTvFullDetails.class),
                "tv full details " + tmdbId));
        return cacheCardMetadata(key, language, result, this::tvCardMetadata);
    }

    public TmdbLookupResult<TmdbTvFullDetails> refreshTvFullDetails(String tmdbId, String language) {
        tmdbTvFullDetailsCache.invalidate(tmdbId + "|" + language);
        return getTvFullDetails(tmdbId, language);
    }

    public TmdbLookupResult<TmdbSeasonFullDetails> getSeasonFullDetails(String seriesTmdbId, Integer seasonNumber, String language) {
        TmdbLookupResult<TmdbSeasonFullDetails> result = cachedLookup(tmdbSeasonFullDetailsCache, seriesTmdbId + "|" + seasonNumber + "|" + language,
                () -> callWithRetry(() -> tmdbRestClient.get()
                                .uri(uriBuilder -> uriBuilder
                                        .path("/tv/{seriesId}/season/{seasonNumber}")
                                        .queryParam("append_to_response", "aggregate_credits,watch/providers")
                                        .queryParam("language", language)
                                        .build(seriesTmdbId, seasonNumber))
                                .retrieve()
                                .body(TmdbSeasonFullDetails.class),
                        "season full details " + seriesTmdbId + "/" + seasonNumber));
        return cacheSeasonAndEpisodeCardMetadata(seriesTmdbId, seasonNumber, language, result);
    }

    public TmdbLookupResult<TmdbMovieScheduleDetails> getMovieScheduleDetails(String tmdbId, String language) {
        String key = tmdbId + "|" + language;
        TmdbCardMetadataKey cardKey = new TmdbCardMetadataKey(
                TmdbCardMetadataKey.Type.MOVIE, tmdbId, null, null, null);
        TmdbLookupResult<TmdbMovieFullDetails> fullDetails = tmdbMovieFullDetailsCache.getIfPresent(key);
        if (fullDetails instanceof TmdbLookupResult.Found<TmdbMovieFullDetails> found && found.value() != null) {
            TmdbLookupResult<TmdbMovieScheduleDetails> mapped = new TmdbLookupResult.Found<>(
                    toMovieScheduleDetails(found.value()), TmdbLookupOrigin.CACHE);
            return cacheCardMetadata(cardKey, language, mapped, this::movieScheduleCardMetadata);
        }
        if (fullDetails instanceof TmdbLookupResult.NotFound<TmdbMovieFullDetails>) {
            return new TmdbLookupResult.NotFound<>();
        }
        TmdbLookupResult<TmdbMovieScheduleDetails> result = cachedLookup(tmdbMovieScheduleDetailsCache, key,
                () -> callWithRetry(() -> tmdbRestClient.get()
                                .uri(uriBuilder -> uriBuilder
                                        .path("/movie/{id}")
                                        .queryParam("append_to_response", "release_dates")
                                        .queryParam("language", language)
                                        .build(tmdbId))
                                .retrieve()
                                .body(TmdbMovieScheduleDetails.class),
                        "movie schedule details " + tmdbId));
        return cacheCardMetadata(cardKey, language, result, this::movieScheduleCardMetadata);
    }

    public TmdbLookupResult<TmdbMovieReleaseDates> getMovieReleaseDates(String tmdbId, String language) {
        return cachedLookup(tmdbMovieReleaseDatesCache, tmdbId + "|" + language,
                () -> callWithRetry(() -> tmdbRestClient.get()
                                .uri(uriBuilder -> uriBuilder.path("/movie/{id}/release_dates")
                                        .queryParam("language", language)
                                        .build(tmdbId))
                                .retrieve()
                                .body(TmdbMovieReleaseDates.class),
                        "movie release dates " + tmdbId));
    }

    public TmdbLookupResult<TmdbSeasonFullDetails> getCalendarSeasonDetails(
            String seriesTmdbId, Integer seasonNumber, String language) {
        TmdbLookupResult<TmdbSeasonFullDetails> result = cachedLookup(tmdbCalendarSeasonDetailsCache, seriesTmdbId + "|" + seasonNumber + "|" + language,
                () -> callWithRetry(() -> tmdbRestClient.get()
                                .uri(uriBuilder -> uriBuilder.path("/tv/{seriesId}/season/{seasonNumber}")
                                        .queryParam("language", language)
                                        .build(seriesTmdbId, seasonNumber))
                                .retrieve()
                                .body(TmdbSeasonFullDetails.class),
                        "calendar season details " + seriesTmdbId + "/" + seasonNumber));
        return cacheSeasonAndEpisodeCardMetadata(seriesTmdbId, seasonNumber, language, result);
    }

    public TmdbLookupResult<TmdbSeasonFullDetails> refreshCalendarSeasonDetails(
            String seriesTmdbId, Integer seasonNumber, String language) {
        tmdbCalendarSeasonDetailsCache.invalidate(seriesTmdbId + "|" + seasonNumber + "|" + language);
        return getCalendarSeasonDetails(seriesTmdbId, seasonNumber, language);
    }

    public TmdbLookupResult<TmdbSeasonFullDetails> getSeasonEpisodeDetails(
            String seriesTmdbId, Integer seasonNumber, String language) {
        String key = seriesTmdbId + "|" + seasonNumber + "|" + language;
        TmdbLookupResult<TmdbSeasonFullDetails> fullDetails = tmdbSeasonFullDetailsCache.getIfPresent(key);
        if (fullDetails instanceof TmdbLookupResult.Found<TmdbSeasonFullDetails> found) {
            return new TmdbLookupResult.Found<>(found.value(), TmdbLookupOrigin.CACHE);
        }
        if (fullDetails instanceof TmdbLookupResult.NotFound<TmdbSeasonFullDetails>) {
            return fullDetails;
        }
        return getCalendarSeasonDetails(seriesTmdbId, seasonNumber, language);
    }

    public TmdbLookupResult<TmdbEpisodeFullDetails> getEpisodeFullDetails(
            String seriesTmdbId, Integer seasonNumber, Integer episodeNumber, String language) {
        TmdbCardMetadataKey key = new TmdbCardMetadataKey(
                TmdbCardMetadataKey.Type.EPISODE, null, seriesTmdbId, seasonNumber, episodeNumber);
        TmdbLookupResult<TmdbEpisodeFullDetails> result = cachedLookup(tmdbEpisodeFullDetailsCache,
                seriesTmdbId + "|" + seasonNumber + "|" + episodeNumber + "|" + language,
                () -> callWithRetry(() -> tmdbRestClient.get()
                                .uri(uriBuilder -> uriBuilder
                                        .path("/tv/{seriesId}/season/{seasonNumber}/episode/{episodeNumber}")
                                        .queryParam("append_to_response", "external_ids")
                                        .queryParam("language", language)
                                        .build(seriesTmdbId, seasonNumber, episodeNumber))
                                .retrieve()
                                .body(TmdbEpisodeFullDetails.class),
                        "episode full details " + seriesTmdbId + "/" + seasonNumber + "/" + episodeNumber));
        return cacheCardMetadata(key, language, result, this::episodeCardMetadata);
    }

    public TmdbLookupResult<TmdbEpisodeImages> getEpisodeImages(
            String seriesTmdbId, Integer seasonNumber, Integer episodeNumber) {
        return cachedLookup(tmdbEpisodeImagesCache,
                seriesTmdbId + "|" + seasonNumber + "|" + episodeNumber,
                () -> callWithRetry(() -> tmdbRestClient.get()
                                .uri("/tv/{seriesId}/season/{seasonNumber}/episode/{episodeNumber}/images",
                                        seriesTmdbId, seasonNumber, episodeNumber)
                                .retrieve()
                                .body(TmdbEpisodeImages.class),
                        "episode images " + seriesTmdbId + "/" + seasonNumber + "/" + episodeNumber));
    }

    public TmdbLookupResult<TmdbContentImages> getMovieImages(String tmdbId) {
        return getMovieImages(tmdbId, null);
    }

    public TmdbLookupResult<TmdbContentImages> getMovieImages(String tmdbId, String includeImageLanguage) {
        String languageFilter = normalizeImageLanguageFilter(includeImageLanguage);
        return cachedLookup(tmdbContentImagesCache, imageCacheKey("movie", tmdbId, languageFilter),
                () -> callWithRetry(() -> requireContentImagesBody(tmdbRestClient.get()
                                .uri(uriBuilder -> uriBuilder.path("/movie/{id}/images")
                                        .queryParamIfPresent("include_image_language", Optional.ofNullable(languageFilter))
                                        .build(tmdbId))
                                .retrieve()
                                .body(TmdbContentImages.class)),
                        "movie images " + tmdbId));
    }

    public TmdbLookupResult<TmdbContentImages> getTvImages(String tmdbId) {
        return getTvImages(tmdbId, null);
    }

    public TmdbLookupResult<TmdbContentImages> getTvImages(String tmdbId, String includeImageLanguage) {
        String languageFilter = normalizeImageLanguageFilter(includeImageLanguage);
        return cachedLookup(tmdbContentImagesCache, imageCacheKey("tv", tmdbId, languageFilter),
                () -> callWithRetry(() -> requireContentImagesBody(tmdbRestClient.get()
                                .uri(uriBuilder -> uriBuilder.path("/tv/{id}/images")
                                        .queryParamIfPresent("include_image_language", Optional.ofNullable(languageFilter))
                                        .build(tmdbId))
                                .retrieve()
                                .body(TmdbContentImages.class)),
                        "tv images " + tmdbId));
    }

    private String imageCacheKey(String type, String tmdbId, String includeImageLanguage) {
        return includeImageLanguage == null
                ? type + "|" + tmdbId
                : type + "|" + tmdbId + "|" + includeImageLanguage;
    }

    private String normalizeImageLanguageFilter(String includeImageLanguage) {
        return includeImageLanguage == null || includeImageLanguage.isBlank()
                ? null
                : includeImageLanguage.trim();
    }

    private TmdbContentImages requireContentImagesBody(TmdbContentImages images) {
        if (images == null) {
            throw new RestClientException("TMDB images response has no body");
        }
        return images;
    }

    private <T> TmdbLookupResult<TmdbSearchPage<T>> loadDiscoveryPage(
            String path,
            int page,
            String language,
            ParameterizedTypeReference<TmdbSearchPage<T>> responseType,
            String description) {
        return callWithRetry(() -> tmdbRestClient.get()
                        .uri(uriBuilder -> uriBuilder.path(path)
                                .queryParam("page", page)
                                .queryParam("language", language)
                                .build())
                        .retrieve()
                        .body(responseType),
                description);
    }

    private static String discoveryCacheKey(String endpointFamily, int page, String language) {
        return endpointFamily + "|" + page + "|" + language;
    }

    private static String trendingCacheKey(String timeWindow, int page, String language) {
        return timeWindow + "|" + page + "|" + language;
    }

    private <K, T> TmdbLookupResult<T> cachedLookup(
            Cache<K, TmdbLookupResult<T>> cache, K key, Supplier<TmdbLookupResult<T>> loader) {
        AtomicBoolean loadedFromRemote = new AtomicBoolean(false);
        TmdbLookupResult<T> cached = cache.get(key, ignoredKey -> {
            loadedFromRemote.set(true);
            TmdbLookupResult<T> result = loader.get();
            return result.isUnavailable() ? null : result;
        });
        if (cached == null) {
            return new TmdbLookupResult.Unavailable<>();
        }
        if (cached instanceof TmdbLookupResult.Found<T> found) {
            TmdbLookupOrigin origin = loadedFromRemote.get() ? TmdbLookupOrigin.REMOTE : TmdbLookupOrigin.CACHE;
            return new TmdbLookupResult.Found<>(found.value(), origin);
        }
        return cached;
    }

    private <T> TmdbLookupResult<T> callWithRetry(Supplier<T> call, String description) {
        try {
            return attempt(call);
        } catch (HttpClientErrorException.NotFound notFound) {
            return new TmdbLookupResult.NotFound<>();
        } catch (RestClientException firstFailure) {
            log.warn("TMDB call failed for {}, retrying once: {}", description, firstFailure.getMessage());
            try {
                return attempt(call);
            } catch (HttpClientErrorException.NotFound notFound) {
                return new TmdbLookupResult.NotFound<>();
            } catch (RestClientException secondFailure) {
                log.warn("TMDB call failed for {} after retry, skipping this cycle: {}", description, secondFailure.getMessage());
                return new TmdbLookupResult.Unavailable<>();
            }
        }
    }

    private <T> TmdbLookupResult<T> attempt(Supplier<T> call) {
        T result = call.get();
        return result == null ? new TmdbLookupResult.NotFound<>() : new TmdbLookupResult.Found<>(result);
    }
}
