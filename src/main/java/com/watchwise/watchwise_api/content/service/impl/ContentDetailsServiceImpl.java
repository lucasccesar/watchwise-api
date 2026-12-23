package com.watchwise.watchwise_api.content.service.impl;

import com.watchwise.watchwise_api.calendar.service.CalendarEpisodeSchedule;
import com.watchwise.watchwise_api.calendar.service.CalendarMovieReleaseDateSelector;
import com.watchwise.watchwise_api.calendar.service.CalendarMovieSchedule;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleBatch;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleKey;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleSynchronizer;
import com.watchwise.watchwise_api.calendar.service.CalendarSeasonSchedule;
import com.watchwise.watchwise_api.calendar.service.CalendarSeriesSchedule;
import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.common.exception.TmdbUnavailableException;
import com.watchwise.watchwise_api.common.tmdb.TmdbAggregateCastMember;
import com.watchwise.watchwise_api.common.tmdb.TmdbAggregateCredits;
import com.watchwise.watchwise_api.common.tmdb.TmdbAggregateCrewJob;
import com.watchwise.watchwise_api.common.tmdb.TmdbAggregateCrewMember;
import com.watchwise.watchwise_api.common.tmdb.TmdbAlternativeTitleEntry;
import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbCreator;
import com.watchwise.watchwise_api.common.tmdb.TmdbCredits;
import com.watchwise.watchwise_api.common.tmdb.TmdbCrewMember;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbExternalIds;
import com.watchwise.watchwise_api.common.tmdb.TmdbGenre;
import com.watchwise.watchwise_api.common.tmdb.TmdbGuestStar;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieReleaseDates;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupOrigin;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbProductionCompany;
import com.watchwise.watchwise_api.common.tmdb.TmdbProductionCountry;
import com.watchwise.watchwise_api.common.tmdb.TmdbProvider;
import com.watchwise.watchwise_api.common.tmdb.TmdbRegionProviders;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbVideo;
import com.watchwise.watchwise_api.common.tmdb.TmdbVideos;
import com.watchwise.watchwise_api.common.tmdb.TmdbWatchProviders;
import com.watchwise.watchwise_api.common.transaction.RefreshGenerationSequence;
import com.watchwise.watchwise_api.content.dto.CastMemberDTO;
import com.watchwise.watchwise_api.content.dto.ContentDetailsDTO;
import com.watchwise.watchwise_api.content.dto.CreatorDTO;
import com.watchwise.watchwise_api.content.dto.CrewMemberDTO;
import com.watchwise.watchwise_api.content.dto.EpisodeSummaryDTO;
import com.watchwise.watchwise_api.content.dto.ProductionCompanyDTO;
import com.watchwise.watchwise_api.content.dto.SeasonSummaryDTO;
import com.watchwise.watchwise_api.content.dto.VideoDTO;
import com.watchwise.watchwise_api.content.dto.WatchProviderDTO;
import com.watchwise.watchwise_api.content.service.ContentPageDetails;
import com.watchwise.watchwise_api.content.service.ContentPageMetadataService;
import com.watchwise.watchwise_api.content.service.EpisodeNavigationContext;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.content.service.ContentDetailsService;
import com.watchwise.watchwise_api.content.service.ContentService;
import com.watchwise.watchwise_api.content.service.SeriesRuntimeAggregate;
import com.watchwise.watchwise_api.content.service.SeriesRuntimeAggregateService;
import com.watchwise.watchwise_api.content.service.SeriesRuntimeResolution;
import com.watchwise.watchwise_api.contentposter.service.UserContentPosterService;
import com.watchwise.watchwise_api.notification.service.ContentTrackingService;
import com.watchwise.watchwise_api.notification.tracking.ContentChangeDetector;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.user.service.UserVisibilityService;
import com.watchwise.watchwise_api.userblock.service.UserBlockAccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ContentDetailsServiceImpl implements ContentDetailsService {

    static final int MAX_BATCH_IDS = 100;
    private static final int RECENT_EPISODES_LIMIT = 4;
    private static final int RECENT_SEASONS_LIMIT_WHEN_FROZEN = 2;
    private static final Set<String> ALLOWED_CREW_JOBS = Set.of(
            "Director", "Screenplay", "Executive Producer", "Production Manager",
            "First Assistant Director", "Director of Photography", "Supervising Art Director");
    private static final String YOUTUBE_SITE = "YouTube";
    private static final String YOUTUBE_WATCH_URL_PREFIX = "https://www.youtube.com/watch?v=";

    private final ContentRepository contentRepository;
    private final UserRepository userRepository;
    private final TmdbClient tmdbClient;
    private final ExecutorService tmdbSeasonFetchExecutor;
    private final ContentTrackingService contentTrackingService;
    private final ContentPageMetadataService contentPageMetadataService;
    private final RefreshGenerationSequence refreshGenerationSequence;
    private final SeriesRuntimeAggregateService seriesRuntimeAggregateService;
    private final CalendarScheduleSynchronizer calendarScheduleSynchronizer;
    private final UserContentPosterService userContentPosterService;
    private final UserVisibilityService userVisibilityService;
    private final UserBlockAccessService userBlockAccessService;
    private final ContentService contentService;

    @Override
    public ContentDetailsDTO getDetails(UUID contentId, UUID requestingUserId) {
        return getDetails(contentId, requestingUserId, requestingUserId);
    }

    @Override
    public ContentDetailsDTO getDetails(UUID contentId, UUID requestingUserId, UUID posterUserId) {
        User user = userRepository.findById(requestingUserId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        UUID resolvedPosterUserId = resolvePosterUserId(requestingUserId, posterUserId);
        Content content = contentRepository.findById(contentId)
                .orElseThrow(() -> new NotFoundException("Content not found"));
        String customPosterUrl = userContentPosterService
                .findByUserAndContentIds(resolvedPosterUserId, List.of(contentId))
                .get(contentId);
        return buildDetails(content, user.getPreferredLanguage(), user.getPreferredRegion(), customPosterUrl);
    }

    @Override
    public ContentPageDetails getPageDetails(
            UUID contentId, UUID requestingUserId, String preferredLanguage, String preferredRegion) {
        Content content = contentRepository.findById(contentId)
                .orElseThrow(() -> new NotFoundException("Content not found"));
        return getPageDetails(content, requestingUserId, preferredLanguage, preferredRegion);
    }

    @Override
    public ContentPageDetails getPageDetails(
            Content content, UUID requestingUserId, String preferredLanguage, String preferredRegion) {
        return getPageDetails(content, requestingUserId, preferredLanguage, preferredRegion, true);
    }

    @Override
    public ContentPageDetails getPageDetailsWithoutWriting(
            Content content, UUID requestingUserId, String preferredLanguage, String preferredRegion) {
        return getPageDetails(content, requestingUserId, preferredLanguage, preferredRegion, false);
    }

    private ContentPageDetails getPageDetails(
            Content content, UUID requester, String language, String region, boolean writeBack) {
        UUID resolvedPosterUserId = resolvePosterUserId(requester, requester);
        String customPosterUrl = content.getId() == null ? null : userContentPosterService
                .findByUserAndContentIds(resolvedPosterUserId, List.of(content.getId())).get(content.getId());
        return switch (content.getType()) {
            case MOVIE -> buildMoviePageDetails(content, language, region, customPosterUrl, true, writeBack);
            case SEASON -> buildSeasonPageDetails(content, language, region, customPosterUrl, writeBack);
            case EPISODE -> buildEpisodePageDetails(content, language, region, customPosterUrl, writeBack);
            case SERIES -> buildSeriesPageDetails(content, language, region, customPosterUrl, writeBack);
        };
    }

    @Override
    public List<ContentDetailsDTO> getDetailsBatch(List<UUID> contentIds, UUID requestingUserId) {
        return getDetailsBatch(contentIds, requestingUserId, requestingUserId);
    }

    @Override
    public List<ContentDetailsDTO> getDetailsBatch(
            List<UUID> contentIds, UUID requestingUserId, UUID posterUserId) {
        if (contentIds == null || contentIds.isEmpty()) {
            throw new BadRequestException("ids must not be empty");
        }
        if (contentIds.size() > MAX_BATCH_IDS) {
            throw new BadRequestException("Cannot request details for more than " + MAX_BATCH_IDS + " contents at once");
        }

        User user = userRepository.findById(requestingUserId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        UUID resolvedPosterUserId = resolvePosterUserId(requestingUserId, posterUserId);
        String language = user.getPreferredLanguage();
        String region = user.getPreferredRegion();

        List<Content> loadedContents = contentRepository.findAllById(contentIds);
        if (loadedContents == null) {
            throw new NotFoundException("Content not found");
        }

        Set<UUID> requestedContentIds = new HashSet<>(contentIds);
        Map<UUID, Content> contentById = new HashMap<>();
        for (Content content : loadedContents) {
            if (content == null || content.getId() == null || !requestedContentIds.contains(content.getId())) {
                throw new NotFoundException("Content not found");
            }
            contentById.putIfAbsent(content.getId(), content);
        }
        if (!contentById.keySet().equals(requestedContentIds)) {
            throw new NotFoundException("Content not found");
        }

        Map<UUID, String> customPosterUrls = userContentPosterService
                .findByUserAndContentIds(resolvedPosterUserId, contentById.keySet());

        return contentIds.stream()
                .map(contentId -> buildDetails(
                        contentById.get(contentId), language, region, customPosterUrls.get(contentId)))
                .toList();
    }

    private UUID resolvePosterUserId(UUID requestingUserId, UUID posterUserId) {
        UUID resolvedPosterUserId = posterUserId == null ? requestingUserId : posterUserId;
        userBlockAccessService.assertContentVisible(requestingUserId, resolvedPosterUserId);
        userVisibilityService.assertCanView(requestingUserId, resolvedPosterUserId);
        return resolvedPosterUserId;
    }

    private ContentDetailsDTO buildDetails(Content content, String language, String region, String customPosterUrl) {
        return switch (content.getType()) {
            case MOVIE -> buildMoviePageDetails(content, language, region, customPosterUrl, false, true).details();
            case SERIES -> buildSeriesPageDetails(content, language, region, customPosterUrl, true).details();
            case SEASON -> buildSeasonPageDetails(content, language, region, customPosterUrl, true).details();
            case EPISODE -> buildEpisodeDetails(content, language, region, customPosterUrl);
        };
    }

    private ContentPageDetails buildMoviePageDetails(Content content, String language, String region,
            String customPosterUrl, boolean reconcileReference, boolean writeBack) {
        Instant checkedAt = Instant.now();
        TmdbLookupResult<TmdbMovieFullDetails> lookup = tmdbClient.getMovieFullDetails(content.getTmdbId(), language);
        TmdbMovieFullDetails details = requireDetails(lookup, writeBack);
        TmdbExternalIds externalIds = details.externalIds();
        if (writeBack) {
            if (reconcileReference) {
                contentService.reconcileMoviePageReference(content, details, language);
            } else {
                persistUnitRuntime(content, details.runtime());
            }
            TmdbLookupResult<TmdbMovieReleaseDates> releaseDatesLookup = lookup instanceof TmdbLookupResult.Found<TmdbMovieFullDetails> found
                    && found.origin() == TmdbLookupOrigin.REMOTE
                    ? tmdbClient.getMovieReleaseDates(content.getTmdbId(), language)
                    : null;
            synchronizeMovieSchedule(content, language, region, lookup, releaseDatesLookup, details, checkedAt);
        }

        ContentDetailsDTO pageDetails = new ContentDetailsDTO(
                content.getId(),
                ContentType.MOVIE,
                resolveMovieTitle(details, region),
                details.overview(),
                details.posterPath(),
                details.backdropPath(),
                parseDate(details.releaseDate()),
                details.runtime(),
                null,
                null,
                null,
                genreNames(details.genres()),
                countryCodes(details.productionCountries()),
                castFromCredits(details.credits()),
                null,
                null,
                watchProviders(details.watchProviders(), region),
                null,
                null,
                null,
                nullIfZero(details.budget()),
                nullIfZero(details.revenue()),
                productionCompanies(details.productionCompanies()),
                crewFromCredits(details.credits()),
                videos(details.videos()),
                externalIds == null ? null : externalIds.imdbId(),
                externalIds == null ? null : externalIds.facebookId(),
                externalIds == null ? null : externalIds.instagramId(),
                externalIds == null ? null : externalIds.twitterId(),
                customPosterUrl,
                null,
                null,
                details.voteAverage());
        return new ContentPageDetails(pageDetails, List.of(), null, writeBack ? null
                : contentPageMetadataService.getMovieMetadata(content, language, region, details));
    }

    private ContentPageDetails buildSeriesPageDetails(
            Content content, String language, String region, String customPosterUrl, boolean writeBack) {
        Instant checkedAt = Instant.now();
        long refreshGeneration = writeBack ? refreshGenerationSequence.next() : 0;
        TmdbLookupResult<TmdbTvFullDetails> lookup = tmdbClient.getTvFullDetails(content.getTmdbId(), language);
        TmdbTvFullDetails details = requireDetails(lookup, writeBack);
        TmdbExternalIds externalIds = details.externalIds();

        SeriesRuntimeResolution runtimeResolution = writeBack
                ? seriesRuntimeAggregateService.resolve(content, details, language, refreshGeneration)
                : seriesRuntimeAggregateService.resolveWithoutWriting(content, details, language);
        SeriesRuntimeAggregate runtime = runtimeResolution.aggregate();
        List<TmdbSeasonFullDetails> allSeasons = runtimeResolution.seasonsFetchedForAggregate();
        Map<Integer, TmdbLookupOrigin> seasonOrigins = originsBySeason(runtimeResolution.seasonsFetchedWithOrigin());
        if (allSeasons.isEmpty() && !runtimeResolution.seasonFetchAttempted()) {
            List<TmdbSeasonSummary> seasonsForDetails = isTerminalSeriesStatus(details.status())
                    ? latestSeasons(details.seasons(), RECENT_SEASONS_LIMIT_WHEN_FROZEN)
                    : details.seasons();
            List<SeriesRuntimeResolution.LoadedSeason> loadedSeasons =
                    fetchAllSeasonsInParallel(content.getTmdbId(), seasonsForDetails, language);
            allSeasons = loadedSeasons.stream().map(SeriesRuntimeResolution.LoadedSeason::details).toList();
            seasonOrigins = originsBySeason(loadedSeasons);
        }
        if (writeBack) {
            if (!isTerminalSeriesStatus(details.status())) {
                contentTrackingService.reactivateAfterRevival(content, details.status(), refreshGeneration);
            }
            synchronizeSeriesSchedule(content, language, region, lookup, details, allSeasons, seasonOrigins, checkedAt);
        }

        ContentDetailsDTO pageDetails = new ContentDetailsDTO(
                content.getId(),
                ContentType.SERIES,
                resolveTvTitle(details, region),
                details.overview(),
                details.posterPath(),
                details.backdropPath(),
                parseDate(details.firstAirDate()),
                runtime.averageRuntimeMinutes(),
                runtime.totalRuntimeMinutes(),
                details.numberOfSeasons(),
                details.numberOfEpisodes(),
                genreNames(details.genres()),
                countryCodes(details.productionCountries()),
                castFromAggregateCredits(details.aggregateCredits()),
                null,
                creators(details.createdBy()),
                watchProviders(details.watchProviders(), region),
                seasonSummaries(details.seasons(), allSeasons),
                null,
                recentlyAiredEpisodes(allSeasons),
                null,
                null,
                productionCompanies(details.productionCompanies()),
                crewFromAggregateCredits(details.aggregateCredits()),
                videos(details.videos()),
                externalIds == null ? null : externalIds.imdbId(),
                externalIds == null ? null : externalIds.facebookId(),
                externalIds == null ? null : externalIds.instagramId(),
                externalIds == null ? null : externalIds.twitterId(),
                customPosterUrl,
                null,
                null,
                details.voteAverage());
        return new ContentPageDetails(pageDetails, List.of(), null, writeBack ? null
                : contentPageMetadataService.getSeriesMetadata(content, language, region, details));
    }

    private ContentPageDetails buildSeasonPageDetails(
            Content content, String language, String region, String customPosterUrl, boolean writeBack) {
        Instant checkedAt = Instant.now();
        TmdbLookupResult<TmdbSeasonFullDetails> seasonLookup = tmdbClient
                .getSeasonFullDetails(content.getSeriesTmdbId(), content.getSeasonNumber(), language);
        TmdbSeasonFullDetails season = requireDetails(seasonLookup, writeBack);
        TmdbTvFullDetails series = requireDetails(tmdbClient.getTvFullDetails(content.getSeriesTmdbId(), language), writeBack);
        List<Integer> episodeRuntimes = runtimesOf(season.episodes());
        if (writeBack) {
            synchronizeSeasonSchedule(content, language, region, seasonLookup, season, series, checkedAt);
        }

        ContentDetailsDTO details = new ContentDetailsDTO(
                content.getId(),
                ContentType.SEASON,
                season.name(),
                season.overview(),
                season.posterPath(),
                series.backdropPath(),
                parseDate(season.airDate()),
                averageRuntime(episodeRuntimes),
                totalRuntimeMinutes(episodeRuntimes),
                null,
                numberOfEpisodes(season.episodes()),
                genreNames(series.genres()),
                countryCodes(series.productionCountries()),
                castFromAggregateCredits(season.aggregateCredits()),
                seasonGuestStars(season.episodes()),
                creators(series.createdBy()),
                watchProviders(season.watchProviders(), region),
                null,
                episodeSummaries(season.seasonNumber(), season.episodes()),
                null,
                null,
                null,
                productionCompanies(series.productionCompanies()),
                crewFromAggregateCredits(series.aggregateCredits()),
                videos(series.videos()),
                null,
                null,
                null,
                null,
                customPosterUrl,
                resolveTvTitle(series, region),
                releaseYearOf(series.firstAirDate()),
                season.voteAverage());
        List<SeasonSummaryDTO> siblingSeasons = seasonSummaries(series.seasons(), List.of()).stream()
                .map(summary -> Objects.equals(summary.seasonNumber(), season.seasonNumber())
                        ? new SeasonSummaryDTO(
                                summary.seasonNumber(), summary.name(), summary.posterPath(), summary.airDate(),
                                summary.episodeCount(), airedEpisodeCount(season, LocalDate.now()),
                                summary.tmdbVoteAverage())
                        : summary)
                .toList();
        return new ContentPageDetails(details, siblingSeasons, null, writeBack ? null
                : contentPageMetadataService.getSeasonMetadata(content, language, region, season, series));
    }

    private ContentDetailsDTO buildEpisodeDetails(
            Content content, String language, String region, String customPosterUrl) {
        return resolveEpisodeDetails(content, language, region, customPosterUrl, true).details();
    }

    private ContentPageDetails buildEpisodePageDetails(
            Content content, String language, String region, String customPosterUrl, boolean writeBack) {
        EpisodeDetailsData episodeDetails = resolveEpisodeDetails(content, language, region, customPosterUrl, writeBack);
        return new ContentPageDetails(
                episodeDetails.details(),
                List.of(),
                episodeNavigationContext(content, episodeDetails.season(), episodeDetails.series(), language),
                contentPageMetadataService.getEpisodeMetadata(
                        content, language, region, episodeDetails.episode(), episodeDetails.series()));
    }

    private EpisodeDetailsData resolveEpisodeDetails(
            Content content, String language, String region, String customPosterUrl, boolean writeBack) {
        TmdbEpisodeFullDetails episode = requireDetails(tmdbClient.getEpisodeFullDetails(
                content.getSeriesTmdbId(), content.getSeasonNumber(), content.getEpisodeNumber(), language), writeBack);
        TmdbSeasonFullDetails season = tmdbClient
                .getSeasonEpisodeDetails(content.getSeriesTmdbId(), content.getSeasonNumber(), language)
                .toOptional()
                .orElse(null);
        TmdbTvFullDetails series = requireDetails(tmdbClient.getTvFullDetails(content.getSeriesTmdbId(), language), writeBack);
        if (writeBack) {
            persistUnitRuntime(content, episode.runtime());
        }

        ContentDetailsDTO details = new ContentDetailsDTO(
                content.getId(),
                ContentType.EPISODE,
                episode.name(),
                episode.overview(),
                season == null ? null : season.posterPath(),
                episode.stillPath(),
                parseDate(episode.airDate()),
                episode.runtime(),
                null,
                null,
                null,
                genreNames(series.genres()),
                countryCodes(series.productionCountries()),
                castFromAggregateCredits(series.aggregateCredits()),
                guestStars(episode.guestStars()),
                null,
                List.of(),
                null,
                null,
                null,
                null,
                null,
                productionCompanies(series.productionCompanies()),
                crewFromAggregateCredits(series.aggregateCredits()),
                videos(series.videos()),
                episode.externalIds() == null ? null : episode.externalIds().imdbId(),
                null,
                null,
                null,
                customPosterUrl,
                resolveTvTitle(series, region),
                releaseYearOf(series.firstAirDate()),
                episode.voteAverage());
        return new EpisodeDetailsData(details, episode, season, series);
    }

    private EpisodeNavigationContext episodeNavigationContext(
            Content content,
            TmdbSeasonFullDetails currentSeason,
            TmdbTvFullDetails series,
            String language) {
        if (currentSeason == null || currentSeason.episodes() == null) {
            return null;
        }

        int episodeCount = 0;
        TmdbEpisodeSummary lowerEpisode = null;
        TmdbEpisodeSummary higherEpisode = null;
        boolean currentEpisodeFound = false;
        for (TmdbEpisodeSummary episode : currentSeason.episodes()) {
            if (episode == null || episode.episodeNumber() == null || episode.episodeNumber() <= 0) {
                continue;
            }
            int episodeNumber = episode.episodeNumber();
            episodeCount++;
            if (episodeNumber == content.getEpisodeNumber()) {
                currentEpisodeFound = true;
            } else if (episodeNumber < content.getEpisodeNumber()
                    && (lowerEpisode == null || episodeNumber > lowerEpisode.episodeNumber())) {
                lowerEpisode = episode;
            } else if (episodeNumber > content.getEpisodeNumber()
                    && (higherEpisode == null || episodeNumber < higherEpisode.episodeNumber())) {
                higherEpisode = episode;
            }
        }
        if (!currentEpisodeFound) {
            return null;
        }

        EpisodeSummaryDTO previousEpisode = lowerEpisode != null
                ? toEpisodeSummaryDto(content.getSeasonNumber(), lowerEpisode)
                : adjacentSeasonEpisode(
                        content.getSeriesTmdbId(), content.getSeasonNumber(), series.seasons(), language, true);
        EpisodeSummaryDTO nextEpisode = higherEpisode != null
                ? toEpisodeSummaryDto(content.getSeasonNumber(), higherEpisode)
                : adjacentSeasonEpisode(
                        content.getSeriesTmdbId(), content.getSeasonNumber(), series.seasons(), language, false);
        return new EpisodeNavigationContext(episodeCount, previousEpisode, nextEpisode);
    }

    private EpisodeSummaryDTO adjacentSeasonEpisode(
            String seriesTmdbId,
            Integer currentSeasonNumber,
            List<TmdbSeasonSummary> seasons,
            String language,
            boolean previous) {
        if (currentSeasonNumber == null || currentSeasonNumber <= 0 || seasons == null) {
            return null;
        }

        TmdbSeasonSummary candidate = null;
        for (TmdbSeasonSummary season : seasons) {
            if (season == null || season.seasonNumber() == null || season.seasonNumber() <= 0
                    || season.episodeCount() != null && season.episodeCount() <= 0) {
                continue;
            }
            int seasonNumber = season.seasonNumber();
            boolean closer = previous
                    ? seasonNumber < currentSeasonNumber
                            && (candidate == null || seasonNumber > candidate.seasonNumber())
                    : seasonNumber > currentSeasonNumber
                            && (candidate == null || seasonNumber < candidate.seasonNumber());
            if (closer) {
                candidate = season;
            }
        }
        if (candidate == null) {
            return null;
        }

        TmdbLookupResult<TmdbSeasonFullDetails> lookup = tmdbClient.getSeasonEpisodeDetails(
                seriesTmdbId, candidate.seasonNumber(), language);
        if (!(lookup instanceof TmdbLookupResult.Found<TmdbSeasonFullDetails> found)) {
            return null;
        }
        List<TmdbEpisodeSummary> episodes = found.value().episodes();
        if (episodes == null || episodes.isEmpty()) {
            return null;
        }
        TmdbEpisodeSummary boundaryEpisode = null;
        for (TmdbEpisodeSummary episode : episodes) {
            if (episode == null || episode.episodeNumber() == null || episode.episodeNumber() <= 0) {
                continue;
            }
            boundaryEpisode = boundaryEpisode == null
                    ? episode
                    : isCloserBoundaryEpisode(episode.episodeNumber(), boundaryEpisode.episodeNumber(), previous)
                            ? episode
                            : boundaryEpisode;
        }
        return boundaryEpisode == null ? null : toEpisodeSummaryDto(candidate.seasonNumber(), boundaryEpisode);
    }

    private boolean isCloserBoundaryEpisode(int candidate, int current, boolean previous) {
        return previous ? candidate > current : candidate < current;
    }

    private String resolveMovieTitle(TmdbMovieFullDetails details, String region) {
        if (details.title() != null && !details.title().isBlank()) {
            return details.title();
        }
        Optional<String> alternative = alternativeTitleForRegion(
                details.alternativeTitles() == null ? null : details.alternativeTitles().titles(), region);
        return alternative.orElse(details.originalTitle());
    }

    private String resolveTvTitle(TmdbTvFullDetails details, String region) {
        if (details.name() != null && !details.name().isBlank()) {
            return details.name();
        }
        Optional<String> alternative = alternativeTitleForRegion(
                details.alternativeTitles() == null ? null : details.alternativeTitles().results(), region);
        return alternative.orElse(details.originalName());
    }

    private Optional<String> alternativeTitleForRegion(List<TmdbAlternativeTitleEntry> entries, String region) {
        if (entries == null) {
            return Optional.empty();
        }
        return entries.stream()
                .filter(entry -> region.equals(entry.isoCode()))
                .map(TmdbAlternativeTitleEntry::title)
                .findFirst();
    }

    private List<String> genreNames(List<TmdbGenre> genres) {
        if (genres == null) {
            return List.of();
        }
        return genres.stream().map(TmdbGenre::name).toList();
    }

    private List<String> countryCodes(List<TmdbProductionCountry> countries) {
        if (countries == null) {
            return List.of();
        }
        return countries.stream().map(TmdbProductionCountry::isoCode).toList();
    }

    private List<CastMemberDTO> castFromCredits(TmdbCredits credits) {
        if (credits == null || credits.cast() == null) {
            return List.of();
        }
        return credits.cast().stream()
                .map(member -> new CastMemberDTO(member.id(), member.name(), member.character(), member.profilePath(), null))
                .toList();
    }

    private List<CastMemberDTO> castFromAggregateCredits(TmdbAggregateCredits credits) {
        if (credits == null || credits.cast() == null) {
            return List.of();
        }
        return credits.cast().stream()
                .map(member -> toAggregateCastMemberDto(member, member.totalEpisodeCount()))
                .toList();
    }

    private CastMemberDTO toAggregateCastMemberDto(TmdbAggregateCastMember member, Integer episodeCount) {
        String character = member.roles() == null || member.roles().isEmpty()
                ? null
                : member.roles().get(0).character();
        return new CastMemberDTO(member.id(), member.name(), character, member.profilePath(), episodeCount);
    }

    private List<CastMemberDTO> guestStars(List<TmdbGuestStar> guestStars) {
        if (guestStars == null) {
            return List.of();
        }
        return guestStars.stream()
                .map(guest -> new CastMemberDTO(guest.id(), guest.name(), guest.character(), guest.profilePath(), null))
                .toList();
    }

    private List<CastMemberDTO> seasonGuestStars(List<TmdbEpisodeSummary> episodes) {
        if (episodes == null) {
            return List.of();
        }
        Map<Integer, TmdbGuestStar> firstAppearanceById = new LinkedHashMap<>();
        Map<Integer, Integer> episodeCountById = new HashMap<>();
        for (TmdbEpisodeSummary episode : episodes) {
            if (episode.guestStars() == null) {
                continue;
            }
            for (TmdbGuestStar guest : episode.guestStars()) {
                firstAppearanceById.putIfAbsent(guest.id(), guest);
                episodeCountById.merge(guest.id(), 1, Integer::sum);
            }
        }
        return firstAppearanceById.values().stream()
                .map(guest -> new CastMemberDTO(
                        guest.id(), guest.name(), guest.character(), guest.profilePath(), episodeCountById.get(guest.id())))
                .toList();
    }

    private List<CreatorDTO> creators(List<TmdbCreator> creators) {
        if (creators == null) {
            return List.of();
        }
        return creators.stream()
                .map(creator -> new CreatorDTO(creator.name(), creator.profilePath()))
                .toList();
    }

    private List<CrewMemberDTO> crewFromCredits(TmdbCredits credits) {
        if (credits == null || credits.crew() == null) {
            return List.of();
        }
        Map<Integer, CrewAccumulator> accumulators = new LinkedHashMap<>();
        for (TmdbCrewMember member : credits.crew()) {
            if (member.job() == null || !ALLOWED_CREW_JOBS.contains(member.job())) {
                continue;
            }
            accumulators.computeIfAbsent(member.id(), id -> new CrewAccumulator(id, member.name(), member.profilePath()))
                    .jobs.add(member.job());
        }
        return accumulators.values().stream()
                .map(accumulator -> new CrewMemberDTO(accumulator.id, accumulator.name, accumulator.profilePath, accumulator.jobs))
                .toList();
    }

    private List<CrewMemberDTO> crewFromAggregateCredits(TmdbAggregateCredits credits) {
        if (credits == null || credits.crew() == null) {
            return List.of();
        }
        List<CrewMemberDTO> result = new ArrayList<>();
        for (TmdbAggregateCrewMember member : credits.crew()) {
            List<String> matchingJobs = member.jobs() == null
                    ? List.of()
                    : member.jobs().stream().map(TmdbAggregateCrewJob::job)
                            .filter(Objects::nonNull).filter(ALLOWED_CREW_JOBS::contains).toList();
            if (!matchingJobs.isEmpty()) {
                result.add(new CrewMemberDTO(member.id(), member.name(), member.profilePath(), matchingJobs));
            }
        }
        return result;
    }

    private List<ProductionCompanyDTO> productionCompanies(List<TmdbProductionCompany> companies) {
        if (companies == null) {
            return List.of();
        }
        return companies.stream()
                .map(company -> new ProductionCompanyDTO(company.id(), company.name(), company.logoPath(), company.originCountry()))
                .toList();
    }

    private List<VideoDTO> videos(TmdbVideos videos) {
        if (videos == null || videos.results() == null) {
            return List.of();
        }
        return videos.results().stream()
                .filter(video -> YOUTUBE_SITE.equalsIgnoreCase(video.site()))
                .map(video -> new VideoDTO(
                        video.key(), video.name(), video.site(), video.type(), video.official(),
                        video.isoCode639_1(), parseInstant(video.publishedAt()), YOUTUBE_WATCH_URL_PREFIX + video.key()))
                .toList();
    }

    private Instant parseInstant(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private Long nullIfZero(Long value) {
        return value == null || value == 0L ? null : value;
    }

    private List<SeasonSummaryDTO> seasonSummaries(List<TmdbSeasonSummary> seasons, List<TmdbSeasonFullDetails> allSeasons) {
        if (seasons == null) {
            return List.of();
        }
        Map<Integer, TmdbSeasonFullDetails> fullDetailsBySeasonNumber = allSeasons.stream()
                .filter(season -> season.seasonNumber() != null)
                .collect(Collectors.toMap(TmdbSeasonFullDetails::seasonNumber, Function.identity(), (a, b) -> a));
        LocalDate today = LocalDate.now();
        return seasons.stream()
                .map(season -> new SeasonSummaryDTO(
                        season.seasonNumber(), season.name(), season.posterPath(),
                        parseDate(season.airDate()), season.episodeCount(),
                        airedEpisodeCount(fullDetailsBySeasonNumber.get(season.seasonNumber()), today),
                        season.voteAverage()))
                .toList();
    }

    private Integer airedEpisodeCount(TmdbSeasonFullDetails season, LocalDate today) {
        if (season == null || season.episodes() == null) {
            return null;
        }
        return (int) season.episodes().stream()
                .map(TmdbEpisodeSummary::airDate)
                .map(this::parseDate)
                .filter(airDate -> airDate != null && !airDate.isAfter(today))
                .count();
    }

    private List<EpisodeSummaryDTO> episodeSummaries(Integer seasonNumber, List<TmdbEpisodeSummary> episodes) {
        if (episodes == null) {
            return List.of();
        }
        return episodes.stream()
                .map(episode -> toEpisodeSummaryDto(seasonNumber, episode))
                .toList();
    }

    private EpisodeSummaryDTO toEpisodeSummaryDto(Integer seasonNumber, TmdbEpisodeSummary episode) {
        return new EpisodeSummaryDTO(
                seasonNumber, episode.episodeNumber(), episode.name(), episode.overview(),
                parseDate(episode.airDate()), episode.runtime(), episode.stillPath(), episode.voteAverage());
    }

    private List<SeriesRuntimeResolution.LoadedSeason> fetchAllSeasonsInParallel(
            String seriesTmdbId, List<TmdbSeasonSummary> seasons, String language) {
        if (seasons == null || seasons.isEmpty()) {
            return List.of();
        }
        List<CompletableFuture<Optional<SeriesRuntimeResolution.LoadedSeason>>> futures = seasons.stream()
                .filter(Objects::nonNull)
                .filter(season -> season.seasonNumber() != null && season.seasonNumber() > 0)
                .map(season -> CompletableFuture.supplyAsync(
                        () -> loadedSeason(tmdbClient.getSeasonFullDetails(
                                seriesTmdbId, season.seasonNumber(), language)),
                        tmdbSeasonFetchExecutor))
                .toList();
        return futures.stream()
                .map(CompletableFuture::join)
                .flatMap(Optional::stream)
                .toList();
    }

    private Optional<SeriesRuntimeResolution.LoadedSeason> loadedSeason(
            TmdbLookupResult<TmdbSeasonFullDetails> lookup) {
        if (!(lookup instanceof TmdbLookupResult.Found<TmdbSeasonFullDetails> found)) {
            return Optional.empty();
        }
        return Optional.of(new SeriesRuntimeResolution.LoadedSeason(found.value(), found.origin()));
    }

    private List<Integer> runtimesOf(List<TmdbEpisodeSummary> episodes) {
        if (episodes == null) {
            return List.of();
        }
        return episodes.stream()
                .map(TmdbEpisodeSummary::runtime)
                .filter(Objects::nonNull)
                .toList();
    }

    private void synchronizeMovieSchedule(
            Content content,
            String language,
            String region,
            TmdbLookupResult<TmdbMovieFullDetails> lookup,
            TmdbLookupResult<TmdbMovieReleaseDates> releaseDatesLookup,
            TmdbMovieFullDetails details,
            Instant checkedAt) {
        if (!(lookup instanceof TmdbLookupResult.Found<TmdbMovieFullDetails> found)
                || found.origin() != TmdbLookupOrigin.REMOTE
                || !(releaseDatesLookup instanceof TmdbLookupResult.Found<TmdbMovieReleaseDates> releaseDates)
                || releaseDates.origin() != TmdbLookupOrigin.REMOTE) {
            return;
        }
        LocalDate releaseDate = CalendarMovieReleaseDateSelector.select(releaseDates.value(), region).orElse(null);
        CalendarMovieSchedule schedule = new CalendarMovieSchedule(
                content.getTmdbId(),
                region,
                language,
                releaseDate,
                nonBlankOr(resolveMovieTitle(details, region), content.getTmdbId()),
                details.posterPath(),
                null,
                null);
        calendarScheduleSynchronizer.synchronize(
                new CalendarScheduleBatch(
                        new CalendarScheduleKey(ContentType.MOVIE, content.getTmdbId(), language, region),
                        TmdbLookupOrigin.REMOTE,
                        checkedAt,
                        schedule,
                        null),
                checkedAt);
    }

    private void synchronizeSeasonSchedule(
            Content content,
            String language,
            String region,
            TmdbLookupResult<TmdbSeasonFullDetails> seasonLookup,
            TmdbSeasonFullDetails season,
            TmdbTvFullDetails series,
            Instant checkedAt) {
        if (!(seasonLookup instanceof TmdbLookupResult.Found<TmdbSeasonFullDetails> found)
                || found.origin() != TmdbLookupOrigin.REMOTE
                || content.getSeasonNumber() == null
                || content.getSeasonNumber() <= 0) {
            return;
        }
        CalendarSeasonSchedule schedule = new CalendarSeasonSchedule(
                content.getSeriesTmdbId(),
                content.getSeasonNumber(),
                region,
                language,
                nonBlankOr(resolveTvTitle(series, region), content.getSeriesTmdbId()),
                series.posterPath(),
                Optional.ofNullable(season.episodes()).orElseGet(List::of).stream()
                        .map(this::toCalendarEpisodeSchedule)
                        .toList());
        calendarScheduleSynchronizer.synchronize(
                new CalendarScheduleBatch(
                        new CalendarScheduleKey(ContentType.SERIES, content.getSeriesTmdbId(), language, region),
                        TmdbLookupOrigin.REMOTE,
                        checkedAt,
                        null,
                        schedule),
                checkedAt);
    }

    private void synchronizeSeriesSchedule(
            Content content,
            String language,
            String region,
            TmdbLookupResult<TmdbTvFullDetails> lookup,
            TmdbTvFullDetails details,
            List<TmdbSeasonFullDetails> loadedSeasons,
            Map<Integer, TmdbLookupOrigin> seasonOrigins,
            Instant checkedAt) {
        if (!(lookup instanceof TmdbLookupResult.Found<TmdbTvFullDetails> found)
                || found.origin() != TmdbLookupOrigin.REMOTE
                || loadedSeasons == null
                || loadedSeasons.isEmpty()) {
            return;
        }

        List<TmdbSeasonSummary> regularSeasonSummaries = Optional.ofNullable(details.seasons()).orElseGet(List::of).stream()
                .filter(Objects::nonNull)
                .filter(summary -> summary.seasonNumber() != null && summary.seasonNumber() > 0)
                .toList();
        if (regularSeasonSummaries.stream().anyMatch(summary -> summary.episodeCount() == null || summary.episodeCount() < 0)) {
            return;
        }
        Map<Integer, Integer> expectedCounts = regularSeasonSummaries.stream()
                .filter(summary -> summary.episodeCount() != null && summary.episodeCount() >= 0)
                .collect(Collectors.toMap(
                        TmdbSeasonSummary::seasonNumber,
                        TmdbSeasonSummary::episodeCount,
                        (first, ignored) -> first,
                        LinkedHashMap::new));
        if (expectedCounts.isEmpty()) {
            return;
        }

        List<CalendarSeriesSchedule.Season> seasons = loadedSeasons.stream()
                .filter(Objects::nonNull)
                .filter(season -> season.seasonNumber() != null && season.seasonNumber() > 0)
                .filter(season -> expectedCounts.containsKey(season.seasonNumber()))
                .collect(Collectors.toMap(
                        TmdbSeasonFullDetails::seasonNumber,
                        season -> new CalendarSeriesSchedule.Season(
                                toCalendarSeasonSchedule(content, language, region, details, season),
                                expectedCounts.get(season.seasonNumber()),
                                seasonOrigins.getOrDefault(season.seasonNumber(), TmdbLookupOrigin.CACHE)),
                        (first, ignored) -> first,
                        LinkedHashMap::new))
                .values().stream().toList();
        if (seasons.isEmpty() || seasons.stream().noneMatch(season -> season.origin() == TmdbLookupOrigin.REMOTE)) {
            return;
        }

        boolean completeSchedule = regularSeasonSummaries.stream()
                .map(TmdbSeasonSummary::seasonNumber)
                .distinct()
                .count() == regularSeasonSummaries.size()
                && expectedCounts.keySet().equals(seasons.stream()
                        .map(season -> season.schedule().seasonNumber())
                        .collect(Collectors.toSet()))
                && seasons.stream().allMatch(season -> season.origin() == TmdbLookupOrigin.REMOTE
                        && season.isFullyRepresented());
        CalendarSeriesSchedule schedule = new CalendarSeriesSchedule(
                new CalendarScheduleKey(ContentType.SERIES, content.getTmdbId(), language, region),
                seasons,
                expectedCounts,
                expectedCounts.values().stream().mapToInt(Integer::intValue).sum(),
                completeSchedule);
        calendarScheduleSynchronizer.synchronizeSeries(schedule, checkedAt);
    }

    private Map<Integer, TmdbLookupOrigin> originsBySeason(
            List<SeriesRuntimeResolution.LoadedSeason> loadedSeasons) {
        return loadedSeasons.stream()
                .filter(Objects::nonNull)
                .filter(loaded -> loaded.details().seasonNumber() != null)
                .collect(Collectors.toMap(
                        loaded -> loaded.details().seasonNumber(),
                        SeriesRuntimeResolution.LoadedSeason::origin,
                        (first, ignored) -> first,
                        LinkedHashMap::new));
    }

    private CalendarSeasonSchedule toCalendarSeasonSchedule(
            Content content,
            String language,
            String region,
            TmdbTvFullDetails series,
            TmdbSeasonFullDetails season) {
        return new CalendarSeasonSchedule(
                content.getTmdbId(),
                season.seasonNumber(),
                region,
                language,
                nonBlankOr(resolveTvTitle(series, region), content.getTmdbId()),
                series.posterPath(),
                Optional.ofNullable(season.episodes()).orElseGet(List::of).stream()
                        .map(this::toCalendarEpisodeSchedule)
                        .toList());
    }

    private CalendarEpisodeSchedule toCalendarEpisodeSchedule(TmdbEpisodeSummary episode) {
        String fallbackTitle = episode.episodeNumber() == null
                ? "Episode"
                : "Episode " + episode.episodeNumber();
        return new CalendarEpisodeSchedule(
                episode.episodeNumber(),
                nonBlankOr(episode.name(), fallbackTitle),
                parseDate(episode.airDate()),
                episode.stillPath(),
                null,
                null);
    }

    private String nonBlankOr(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private Integer numberOfEpisodes(List<TmdbEpisodeSummary> episodes) {
        return episodes == null ? null : episodes.size();
    }

    private Integer totalRuntimeMinutes(List<Integer> episodeRuntimes) {
        if (episodeRuntimes.isEmpty()) {
            return null;
        }
        return episodeRuntimes.stream().mapToInt(Integer::intValue).sum();
    }

    private boolean isTerminalSeriesStatus(String status) {
        return ContentChangeDetector.ENDED_STATUS.equals(status) || ContentChangeDetector.CANCELED_STATUS.equals(status);
    }

    private List<TmdbSeasonSummary> latestSeasons(List<TmdbSeasonSummary> seasons, int limit) {
        if (seasons == null) {
            return List.of();
        }
        return seasons.stream()
                .filter(season -> season.seasonNumber() != null)
                .sorted(Comparator.comparing(TmdbSeasonSummary::seasonNumber).reversed())
                .limit(limit)
                .toList();
    }

    private void persistUnitRuntime(Content content, Integer runtime) {
        if (runtime == null || content.getRuntimeMinutes() != null) {
            return;
        }
        content.setRuntimeMinutes(runtime);
        content.setUpdatedAt(LocalDateTime.now());
        contentRepository.save(content);
    }

    private <T> T requireDetails(TmdbLookupResult<T> result, boolean legacyLookup) {
        if (!legacyLookup && result instanceof TmdbLookupResult.NotFound<T>) {
            throw new NotFoundException("Content not found on TMDB");
        }
        return result.toOptional().orElseThrow(this::tmdbUnavailable);
    }

    private List<EpisodeSummaryDTO> recentlyAiredEpisodes(List<TmdbSeasonFullDetails> seasons) {
        LocalDate today = LocalDate.now();
        return seasons.stream()
                .filter(season -> season.episodes() != null)
                .flatMap(season -> season.episodes().stream()
                        .map(episode -> toEpisodeSummaryDto(season.seasonNumber(), episode)))
                .filter(episode -> episode.airDate() != null && !episode.airDate().isAfter(today))
                .sorted(Comparator.comparing(EpisodeSummaryDTO::airDate)
                        .thenComparing(EpisodeSummaryDTO::seasonNumber)
                        .thenComparing(EpisodeSummaryDTO::episodeNumber)
                        .reversed())
                .limit(RECENT_EPISODES_LIMIT)
                .toList();
    }

    private List<WatchProviderDTO> watchProviders(TmdbWatchProviders watchProviders, String region) {
        if (watchProviders == null || watchProviders.results() == null) {
            return List.of();
        }
        TmdbRegionProviders regionProviders = watchProviders.results().get(region);
        if (regionProviders == null) {
            return List.of();
        }

        List<WatchProviderDTO> result = new ArrayList<>();
        appendProviders(result, regionProviders.flatrate(), "flatrate");
        appendProviders(result, regionProviders.rent(), "rent");
        appendProviders(result, regionProviders.buy(), "buy");
        return result;
    }

    private void appendProviders(List<WatchProviderDTO> target, List<TmdbProvider> providers, String type) {
        if (providers == null) {
            return;
        }
        providers.forEach(provider ->
                target.add(new WatchProviderDTO(provider.providerName(), provider.logoPath(), type)));
    }

    private Integer averageRuntime(List<Integer> episodeRunTime) {
        if (episodeRunTime == null || episodeRunTime.isEmpty()) {
            return null;
        }
        return (int) Math.round(episodeRunTime.stream().mapToInt(Integer::intValue).average().orElse(0));
    }

    private LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private Integer releaseYearOf(String value) {
        LocalDate date = parseDate(value);
        return date == null ? null : date.getYear();
    }

    private TmdbUnavailableException tmdbUnavailable() {
        return new TmdbUnavailableException("TMDB is currently unavailable");
    }

    private static final class CrewAccumulator {
        private final Integer id;
        private final String name;
        private final String profilePath;
        private final List<String> jobs = new ArrayList<>();

        private CrewAccumulator(Integer id, String name, String profilePath) {
            this.id = id;
            this.name = name;
            this.profilePath = profilePath;
        }
    }

    private record EpisodeDetailsData(
            ContentDetailsDTO details,
            TmdbEpisodeFullDetails episode,
            TmdbSeasonFullDetails season,
            TmdbTvFullDetails series) {
    }

}
