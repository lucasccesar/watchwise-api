package com.watchwise.watchwise_api.content.service.impl;

import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.content.dto.ContentDetailsDTO;
import com.watchwise.watchwise_api.content.dto.ContentNavigationDTO;
import com.watchwise.watchwise_api.content.dto.ContentPageDTO;
import com.watchwise.watchwise_api.content.dto.ContentPageMetadataDTO;
import com.watchwise.watchwise_api.content.dto.ContentPageStatsDTO;
import com.watchwise.watchwise_api.content.dto.ContentPageSectionsDTO;
import com.watchwise.watchwise_api.content.dto.ContentViewerStateDTO;
import com.watchwise.watchwise_api.content.dto.EpisodeSummaryDTO;
import com.watchwise.watchwise_api.content.dto.SeasonSummaryDTO;
import com.watchwise.watchwise_api.content.dto.WatchStatus;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.content.service.ContentCoordinate;
import com.watchwise.watchwise_api.content.service.ContentStateResolver;
import com.watchwise.watchwise_api.content.service.ContentDetailsService;
import com.watchwise.watchwise_api.content.service.ContentPageDetails;
import com.watchwise.watchwise_api.content.service.ContentPageMetadataService;
import com.watchwise.watchwise_api.content.service.ContentPageService;
import com.watchwise.watchwise_api.content.service.ContentPageStatsService;
import com.watchwise.watchwise_api.content.service.ContentViewerStateService;
import com.watchwise.watchwise_api.contentreview.entity.ContentReview;
import com.watchwise.watchwise_api.contentreview.repository.ContentReviewRepository;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryRepository;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressReader;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ContentPageServiceImpl implements ContentPageService {

    private final ContentRepository contentRepository;
    private final UserRepository userRepository;
    private final DiaryEntryRepository diaryEntryRepository;
    private final ContentDetailsService contentDetailsService;
    private final ContentPageMetadataService contentPageMetadataService;
    private final ContentPageStatsService contentPageStatsService;
    private final ContentViewerStateService contentViewerStateService;
    private final ContentChildCardAssembler contentChildCardAssembler;
    private final ContentReviewRepository contentReviewRepository;
    private final SeriesProgressReader seriesProgressReader;

    @Override
    public ContentPageDTO getPage(UUID contentId, UUID viewerId) {
        Content content = contentRepository.findById(contentId)
                .orElseThrow(() -> new NotFoundException("Content not found"));
        return assemblePage(content, viewerId, false);
    }

    @Override
    @Transactional(readOnly = true)
    public ContentPageDTO getPageByTmdb(ContentCoordinate coordinate, UUID viewerId) {
        String id = coordinate.tmdbId() == null ? coordinate.seriesTmdbId() : coordinate.tmdbId();
        if (id == null || !id.matches("[0-9]{1,20}")
                || coordinate.seasonNumber() != null && coordinate.seasonNumber() < 0
                || coordinate.episodeNumber() != null && coordinate.episodeNumber() < 1) {
            throw new BadRequestException("Invalid TMDB coordinates");
        }
        Optional<Content> existing = switch (coordinate.type()) {
            case MOVIE, SERIES -> contentRepository.findByTmdbIdAndType(id, coordinate.type());
            case SEASON, EPISODE -> contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType(
                    id, coordinate.seasonNumber(), coordinate.episodeNumber(), coordinate.type());
        };
        Content content = existing.orElseGet(() -> Content.builder()
                .type(coordinate.type()).tmdbId(coordinate.tmdbId()).seriesTmdbId(coordinate.seriesTmdbId())
                .seasonNumber(coordinate.seasonNumber()).episodeNumber(coordinate.episodeNumber()).build());
        return assemblePage(content, viewerId, true);
    }

    private ContentPageDTO assemblePage(Content content, UUID viewerId, boolean readOnly) {
        UUID contentId = content.getId();
        User viewer = userRepository.findById(viewerId)
                .orElseThrow(() -> new NotFoundException("User not found"));

        ContentPageDetails pageDetails = readOnly
                ? contentDetailsService.getPageDetailsWithoutWriting(
                        content, viewerId, viewer.getPreferredLanguage(), viewer.getPreferredRegion())
                : contentDetailsService.getPageDetails(
                        content, viewerId, viewer.getPreferredLanguage(), viewer.getPreferredRegion());
        boolean pageDetailsAvailable = pageDetails != null;
        if (pageDetails == null) {
            pageDetails = new ContentPageDetails(contentDetailsService.getDetails(contentId, viewerId), List.of());
        }
        ContentDetailsDTO details = pageDetails.details();
        ContentCoordinate rootCoordinate = ContentCoordinate.from(content);
        boolean resolveSeasonRootFromSection = content.getType() == ContentType.SEASON && pageDetailsAvailable;
        ContentViewerStateService.Resolution episodePageState = null;
        ContentPageStatsService.Resolution episodePageStats = null;
        ContentViewerStateDTO viewerState;
        if (content.getType() == ContentType.EPISODE && pageDetailsAvailable) {
            List<ContentCoordinate> pageCoordinates = episodePageCoordinates(rootCoordinate, pageDetails);
            episodePageState = contentViewerStateService.resolve(viewerId, pageCoordinates, Map.of());
            viewerState = episodePageState.statesByCoordinate().get(rootCoordinate);
            List<UUID> pageContentIds = episodePageState.existingContentIdsByCoordinate().values().stream()
                    .distinct()
                    .toList();
            episodePageStats = contentPageStatsService.resolveStats(contentId, content.getType(), pageContentIds);
        } else if (resolveSeasonRootFromSection) {
            viewerState = null;
        } else {
            viewerState = contentViewerStateService.resolve(viewerId, List.of(rootCoordinate), Map.of())
                    .statesByCoordinate()
                    .get(rootCoordinate);
        }

        ContentPageMetadataDTO metadata = pageDetails.metadata() == null
                ? contentPageMetadataService.getMetadata(
                        content, viewer.getPreferredLanguage(), viewer.getPreferredRegion())
                : pageDetails.metadata();
        if (content.getType() == ContentType.EPISODE) {
            String presentationPosterPath = details.posterPath() != null
                    ? details.posterPath()
                    : details.backdropPath();
            metadata = metadata.withPresentation(presentationPosterPath, details.crew(), true);
        }
        ContentPageSectionsDTO sections = assembleSections(
                pageDetails, rootCoordinate, viewer, viewerId, readOnly);
        if (resolveSeasonRootFromSection) {
            viewerState = sections.seasons().stream()
                    .filter(card -> card.type() == ContentType.SEASON)
                    .filter(card -> java.util.Objects.equals(rootCoordinate.seasonNumber(), card.seasonNumber()))
                    .map(com.watchwise.watchwise_api.content.dto.ContentChildCardDTO::viewerState)
                    .filter(java.util.Objects::nonNull)
                    .findFirst()
                    .orElseGet(() -> contentViewerStateService.resolve(
                                    viewerId, List.of(rootCoordinate), Map.of())
                            .statesByCoordinate()
                            .get(rootCoordinate));
        }
        ContentNavigationDTO navigation = content.getType() == ContentType.EPISODE && pageDetailsAvailable
                ? contentChildCardAssembler.assembleNavigation(
                        pageDetails.episodeNavigation(), rootCoordinate, viewerId,
                        episodePageState, episodePageStats.statsByContentId())
                : contentChildCardAssembler.assembleNavigation(details, null, rootCoordinate, viewerId);

        ContentPageStatsDTO stats = episodePageStats == null
                ? contentPageStatsService.getStats(contentId, content.getType())
                : episodePageStats.pageStats();
        if (contentId == null) {
            viewerState = new ContentViewerStateDTO(WatchStatus.UNWATCHED, null, null, null, null,
                    null, 0, null, false, null, false, null, List.of(), null, null);
        } else if (content.getType() == ContentType.SERIES) {
            viewerState = aggregateSeriesWatchState(viewerState, details.seasons(), sections.seasons());
        }
        if (contentId != null && viewerState != null
                && (content.getType() == ContentType.SERIES || content.getType() == ContentType.SEASON)) {
            ContentReview review = contentReviewRepository.findOwnedWrittenReview(
                    viewerId, contentId, viewerState.lastWatchNumber()).orElse(null);
            var progress = content.getType() == ContentType.SERIES
                    ? seriesProgressReader.readStartedSeriesForPage(viewerId, content.getTmdbId(), details.seasons()).orElse(null)
                    : null;
            viewerState = viewerState.withPageState(progress, review == null ? null : review.getId(),
                    review == null ? null : review.getComment());
        }

        return new ContentPageDTO(
                details.withTmdbCoordinates(content.getTmdbId(), content.getSeriesTmdbId(),
                        content.getSeasonNumber(), content.getEpisodeNumber()),
                metadata,
                stats.withTmdbVoteAverage(details.tmdbVoteAverage()),
                contentId == null ? 0 : visibleReviewsCount(contentId, viewerId),
                viewerState,
                navigation,
                sections);
    }

    private ContentPageSectionsDTO assembleSections(ContentPageDetails pageDetails, ContentCoordinate coordinate,
            User viewer, UUID viewerId, boolean readOnly) {
        ContentDetailsDTO details = pageDetails.details();
        if (coordinate.type() != ContentType.SERIES && coordinate.type() != ContentType.SEASON) {
            return contentChildCardAssembler.assembleSections(details, coordinate, viewerId);
        }
        List<SeasonSummaryDTO> seasons = coordinate.type() == ContentType.SERIES
                ? details.seasons() : pageDetails.siblingSeasons();
        return readOnly
                ? contentChildCardAssembler.assembleSectionsWithSeasonSummaries(
                        details, seasons, coordinate, viewerId, viewer.getPreferredRegion(), viewer.getPreferredLanguage(), false)
                : contentChildCardAssembler.assembleSectionsWithSeasonSummaries(
                        details, seasons, coordinate, viewerId, viewer.getPreferredRegion(), viewer.getPreferredLanguage());
    }

    private ContentViewerStateDTO aggregateSeriesWatchState(
            ContentViewerStateDTO base,
            List<SeasonSummaryDTO> seasonSummaries,
            List<com.watchwise.watchwise_api.content.dto.ContentChildCardDTO> seasonCards) {
        List<SeasonSummaryDTO> regularSeasons = seasonSummaries.stream()
                .filter(season -> season.seasonNumber() != null && season.seasonNumber() > 0)
                .toList();
        if (regularSeasons.isEmpty()) {
            return base;
        }

        int watchedCount = 0;
        int releasedCount = 0;
        for (SeasonSummaryDTO season : regularSeasons) {
            var card = seasonCards.stream()
                    .filter(candidate -> candidate.type() == ContentType.SEASON)
                    .filter(candidate -> java.util.Objects.equals(
                            candidate.seasonNumber(), season.seasonNumber()))
                    .findFirst()
                    .orElse(null);
            if (card == null || card.viewerState() == null) {
                return base;
            }
            ContentViewerStateDTO state = card.viewerState();
            Integer released = state.releasedEpisodeCount();
            Integer watched = state.watchedEpisodeCount();
            if (released == null || watched == null) {
                return base;
            }
            watchedCount += watched;
            releasedCount += released;
        }

        WatchStatus watchStatus = ContentStateResolver.resolveWatchProgress(watchedCount, releasedCount).status();
        return new ContentViewerStateDTO(
                watchStatus,
                base.myRating(),
                base.myReview(),
                base.lastWatchedDate(),
                base.lastWatchNumber(),
                base.watchedInTheater(),
                base.playsCount(),
                base.latestDiaryEntryId(),
                base.inWatchlist(),
                base.watchlistEntryId(),
                base.dropped(),
                base.droppedEntryId(),
                base.lists(),
                watchedCount,
                releasedCount,
                base.currentRatingVersion(),
                base.reviewsCount(),
                base.reviewIds());
    }

    private long visibleReviewsCount(UUID contentId, UUID viewerId) {
        return diaryEntryRepository.countVisibleContentReviews(contentId, viewerId);
    }

    private List<ContentCoordinate> episodePageCoordinates(
            ContentCoordinate rootCoordinate, ContentPageDetails pageDetails) {
        List<ContentCoordinate> coordinates = new ArrayList<>(3);
        coordinates.add(rootCoordinate);
        if (pageDetails.episodeNavigation() != null) {
            addEpisodeCoordinate(coordinates, rootCoordinate.seriesTmdbId(),
                    pageDetails.episodeNavigation().previousEpisode());
            addEpisodeCoordinate(coordinates, rootCoordinate.seriesTmdbId(),
                    pageDetails.episodeNavigation().nextEpisode());
        }
        return coordinates;
    }

    private void addEpisodeCoordinate(
            List<ContentCoordinate> coordinates, String seriesTmdbId, EpisodeSummaryDTO episode) {
        if (episode == null || episode.seasonNumber() == null || episode.episodeNumber() == null) {
            return;
        }
        coordinates.add(new ContentCoordinate(
                ContentType.EPISODE, null, seriesTmdbId, episode.seasonNumber(), episode.episodeNumber()));
    }
}
