package com.watchwise.watchwise_api.summary.service.impl;

import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.exception.ForbiddenException;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.content.dto.ContentCardDTO;
import com.watchwise.watchwise_api.content.dto.ContentCardFieldSet;
import com.watchwise.watchwise_api.content.dto.ContentCardViewerStateDTO;
import com.watchwise.watchwise_api.content.dto.ContentPreviewStatus;
import com.watchwise.watchwise_api.content.dto.ContentRefDTO;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.service.ContentCardContext;
import com.watchwise.watchwise_api.content.service.ContentCardSpec;
import com.watchwise.watchwise_api.content.service.ContentCoordinate;
import com.watchwise.watchwise_api.content.service.impl.ContentCardAssembler;
import com.watchwise.watchwise_api.diarycompletion.service.DiaryCompletionService;
import com.watchwise.watchwise_api.follower.entity.FollowStatus;
import com.watchwise.watchwise_api.follower.repository.FollowerRepository;
import com.watchwise.watchwise_api.summary.dto.ProfileHighlightsDTO;
import com.watchwise.watchwise_api.summary.dto.ProfileDiaryPreviewDTO;
import com.watchwise.watchwise_api.summary.dto.ProfileLongestWatchDTO;
import com.watchwise.watchwise_api.summary.dto.ProfileRewatchHighlightDTO;
import com.watchwise.watchwise_api.summary.dto.ProfileTop5EntryDTO;
import com.watchwise.watchwise_api.summary.dto.RatingCountDTO;
import com.watchwise.watchwise_api.summary.dto.RatingsSummaryDTO;
import com.watchwise.watchwise_api.summary.dto.RecentActivityItemDTO;
import com.watchwise.watchwise_api.summary.dto.SummaryResponseDTO;
import com.watchwise.watchwise_api.summary.service.ProfileDisplayMetadataResolver;
import com.watchwise.watchwise_api.summary.service.ProfileSummaryDataReader;
import com.watchwise.watchwise_api.summary.service.ProfileSummaryReader;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.watchlist.entity.WatchlistEntry;
import com.watchwise.watchwise_api.watchlist.repository.WatchlistEntryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
public class ProfileSummaryReaderImpl implements ProfileSummaryReader {

    private static final Set<ContentType> ALLOWED_TYPES = Set.of(ContentType.MOVIE, ContentType.SERIES);
    private static final Set<ContentCardFieldSet> PROFILE_CARD_FIELDS = Set.of(
            ContentCardFieldSet.BASIC_METADATA, ContentCardFieldSet.SOCIAL_METADATA);

    private final UserRepository userRepository;
    private final FollowerRepository followerRepository;
    private final ProfileSummaryDataReader dataReader;
    private final ProfileDisplayMetadataResolver displayMetadataResolver;
    private final ContentCardAssembler contentCardAssembler;
    private final WatchlistEntryRepository watchlistEntryRepository;

    @Autowired
    private DiaryCompletionService diaryCompletionService;

    @Override
    public SummaryResponseDTO read(UUID viewerId, UUID userId, ContentType type) {
        User target = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        assertCanView(viewerId, userId, target);
        validateType(type);

        if (diaryCompletionService != null) {
            diaryCompletionService.refreshStaleScopes(userId, Instant.now());
        }

        ProfileSummaryDataReader.Snapshot snapshot = dataReader.read(viewerId, userId, type);
        snapshot = enrichVisualCards(viewerId, userId, target, snapshot);
        ProfileHighlightsDTO highlights = resolveHighlights(userId, snapshot);
        RatingsSummaryDTO ratingsSummary = buildRatingsSummary(snapshot.ratingsDistribution());
        String heroBackdrop = Stream.of(snapshot.recentActivity().stream().map(RecentActivityItemDTO::card),
                        snapshot.recentEpisodes().stream().map(ProfileDiaryPreviewDTO::card),
                        snapshot.recentReviews().stream().map(ProfileDiaryPreviewDTO::card))
                .flatMap(stream -> stream).filter(Objects::nonNull).map(ContentCardDTO::backdropPath)
                .filter(Objects::nonNull).findFirst().orElse(null);

        return new SummaryResponseDTO(snapshot.watchTime(), highlights, snapshot.genreCounts(), ratingsSummary,
                snapshot.ratingsDistribution(), snapshot.recentEpisodes(), snapshot.recentReviews(),
                snapshot.recentActivity(), snapshot.top5(), snapshot.episodeRatings(), heroBackdrop);
    }

    private ProfileSummaryDataReader.Snapshot enrichVisualCards(
            UUID viewerId, UUID ownerId, User owner, ProfileSummaryDataReader.Snapshot snapshot) {
        List<ContentRefDTO> contentRefs = Stream.of(
                        snapshot.recentEpisodes().stream().map(ProfileDiaryPreviewDTO::content),
                        snapshot.recentReviews().stream().map(ProfileDiaryPreviewDTO::content),
                        snapshot.recentActivity().stream().map(item -> item.content()),
                        snapshot.top5().stream().map(ProfileTop5EntryDTO::content))
                .flatMap(stream -> stream)
                .filter(content -> content != null && content.type() != null)
                .toList();
        if (contentRefs.isEmpty()) {
            return snapshot;
        }

        List<ContentCardSpec> contentSpecs = contentRefs.stream()
                .map(content -> new ContentCardSpec(toCoordinate(content), null, null, null, null))
                .toList();
        List<ContentCardSpec> reviewSeriesSpecs = snapshot.recentReviews().stream()
                .map(ProfileDiaryPreviewDTO::content)
                .map(this::seriesCoordinateForReview)
                .filter(Objects::nonNull)
                .distinct()
                .map(coordinate -> new ContentCardSpec(coordinate, null, null, null, null))
                .toList();
        List<ContentCardSpec> specs = Stream.concat(contentSpecs.stream(), reviewSeriesSpecs.stream()).toList();
        Map<ContentCoordinate, ContentCardDTO> assembledCards = contentCardAssembler.assemble(
                specs,
                new ContentCardContext(owner.getPreferredLanguage(), owner.getPreferredRegion(), ownerId, null),
                PROFILE_CARD_FIELDS);
        Map<ContentCoordinate, ContentCardDTO> cards = assembledCards == null
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(assembledCards);
        if (!snapshot.seriesRatings().isEmpty()) {
            Map<ContentCoordinate, UUID> ratingContentIdsByCoordinate = Stream.of(
                            snapshot.recentReviews().stream().map(ProfileDiaryPreviewDTO::content),
                            snapshot.recentActivity().stream().map(RecentActivityItemDTO::content),
                            snapshot.top5().stream().map(ProfileTop5EntryDTO::content))
                    .flatMap(stream -> stream)
                    .filter(content -> content != null && content.type() == ContentType.SERIES
                            && content.id() != null && snapshot.seriesRatings().containsKey(content.id()))
                    .collect(Collectors.toMap(this::toCoordinate, ContentRefDTO::id,
                            (first, ignored) -> first, LinkedHashMap::new));
            ratingContentIdsByCoordinate.forEach((coordinate, contentId) -> {
                ContentCardDTO card = cards.get(coordinate);
                if (card != null) {
                    var rating = snapshot.seriesRatings().get(contentId);
                    cards.put(coordinate, card.withViewerState(new ContentCardViewerStateDTO(
                            null, rating.score(), null, null, null, null, null, null, null, null,
                            rating.version(), null, null)));
                }
            });
        }

        List<UUID> watchlistContentIds = contentRefs.stream()
                .filter(content -> ALLOWED_TYPES.contains(content.type()))
                .map(ContentRefDTO::id).filter(Objects::nonNull).distinct().toList();
        if (viewerId != null && !watchlistContentIds.isEmpty()) {
            watchlistEntryRepository.findByUserIdAndContentIdInWithContent(viewerId, watchlistContentIds)
                    .forEach(entry -> addWatchlistMembership(cards, entry));
        }

        return new ProfileSummaryDataReader.Snapshot(
                snapshot.watchTime(), snapshot.genreCounts(), snapshot.ratingsDistribution(),
                addCardsToPreviews(snapshot.recentEpisodes(), cards),
                addCardsToReviewPreviews(snapshot.recentReviews(), cards),
                addCardsToActivity(snapshot.recentActivity(), cards),
                snapshot.rewatch(), snapshot.longestWatch(),
                snapshot.top5().stream().map(item -> item.withCard(cardFor(item.content(), cards))).toList(),
                snapshot.seriesRatings(), snapshot.episodeRatings());
    }

    private void addWatchlistMembership(Map<ContentCoordinate, ContentCardDTO> cards, WatchlistEntry entry) {
        cards.computeIfPresent(ContentCoordinate.from(entry.getContent()), (coordinate, card) -> {
            ContentCardViewerStateDTO state = card.viewerState();
            if (state == null) {
                state = new ContentCardViewerStateDTO(null, null, null, null, null, null, null, null, null, null);
            }
            return card.withViewerState(state.withWatchlistEntryId(entry.getId()));
        });
    }

    private ContentCoordinate seriesCoordinateForReview(ContentRefDTO content) {
        if (content == null || (content.type() != ContentType.EPISODE && content.type() != ContentType.SEASON)
                || content.seriesTmdbId() == null || content.seriesTmdbId().isBlank()) {
            return null;
        }
        return new ContentCoordinate(ContentType.SERIES, content.seriesTmdbId(), null, null, null);
    }

    private List<ProfileDiaryPreviewDTO> addCardsToPreviews(
            List<ProfileDiaryPreviewDTO> previews, Map<ContentCoordinate, ContentCardDTO> cards) {
        return previews.stream()
                .map(preview -> {
                    ContentCardDTO card = cardFor(preview.content(), cards);
                    return new ProfileDiaryPreviewDTO(
                            preview.id(), preview.source(), preview.content(), preview.score(),
                            preview.watchedDate(), preview.activityDate(), preview.watchNumber(),
                            card == null ? preview.customPosterUrl() : card.customPosterUrl(),
                            preview.watchedWith(), card, preview.likesCount(), preview.likedByMe(),
                            preview.seriesTitle());
                })
                .toList();
    }

    private List<ProfileDiaryPreviewDTO> addCardsToReviewPreviews(
            List<ProfileDiaryPreviewDTO> previews, Map<ContentCoordinate, ContentCardDTO> cards) {
        return previews.stream()
                .map(preview -> {
                    ContentCardDTO card = cardFor(preview.content(), cards);
                    ContentCoordinate seriesCoordinate = seriesCoordinateForReview(preview.content());
                    ContentCardDTO seriesCard = seriesCoordinate == null ? null : cards.get(seriesCoordinate);
                    if (card != null && seriesCoordinate != null) {
                        card = withPosterPath(card, seriesCard == null ? null : seriesCard.posterPath());
                    }
                    return new ProfileDiaryPreviewDTO(
                            preview.id(), preview.source(), preview.content(), preview.score(),
                            preview.watchedDate(), preview.activityDate(), preview.watchNumber(),
                            card == null ? preview.customPosterUrl() : card.customPosterUrl(),
                            preview.watchedWith(), card, preview.likesCount(), preview.likedByMe(),
                            seriesCard == null ? preview.seriesTitle() : seriesCard.title(), preview.comment());
                })
                .toList();
    }

    private ContentCardDTO withPosterPath(ContentCardDTO card, String posterPath) {
        ContentPreviewStatus previewStatus = card.previewStatus();
        if (posterPath == null && previewStatus == ContentPreviewStatus.AVAILABLE) {
            previewStatus = ContentPreviewStatus.PARTIAL;
        }
        return new ContentCardDTO(
                card.contentId(), card.type(), card.tmdbId(), card.seriesTmdbId(),
                card.seasonNumber(), card.episodeNumber(), card.title(), posterPath, card.backdropPath(),
                card.customPosterUrl(), card.releaseDate(), card.releaseYear(), card.tmdbVoteAverage(),
                card.runtimeMinutes(), card.totalRuntimeMinutes(), card.numberOfSeasons(),
                card.numberOfEpisodes(), card.genres(), card.stats(), card.viewerState(), previewStatus, card.stillPath());
    }

    private List<RecentActivityItemDTO> addCardsToActivity(
            List<RecentActivityItemDTO> activity, Map<ContentCoordinate, ContentCardDTO> cards) {
        return activity.stream()
                .map(item -> new RecentActivityItemDTO(item.id(), item.source(), item.content(), item.status(), item.score(),
                        item.timesWatched(), item.comment(), item.activityDate(), cardFor(item.content(), cards),
                        item.watchedEpisodeCount()))
                .toList();
    }

    private ContentCardDTO cardFor(ContentRefDTO content, Map<ContentCoordinate, ContentCardDTO> cards) {
        return content == null || content.type() == null ? null : cards.get(toCoordinate(content));
    }

    private ContentCoordinate toCoordinate(ContentRefDTO content) {
        return new ContentCoordinate(content.type(), content.tmdbId(), content.seriesTmdbId(),
                content.seasonNumber(), content.episodeNumber());
    }

    private void validateType(ContentType type) {
        if (type == null || !ALLOWED_TYPES.contains(type)) {
            throw new BadRequestException("type must be one of: MOVIE, SERIES");
        }
    }

    private void assertCanView(UUID viewerId, UUID targetUserId, User target) {
        if (Boolean.TRUE.equals(target.getIsProfilePublic()) || viewerId.equals(targetUserId)) {
            return;
        }

        if (!followerRepository.existsByFollowerIdAndFollowedIdAndStatus(
                viewerId, targetUserId, FollowStatus.ACCEPTED)) {
            throw new ForbiddenException("This user profile is private");
        }
    }

    private ProfileHighlightsDTO resolveHighlights(UUID ownerId, ProfileSummaryDataReader.Snapshot snapshot) {
        ProfileRewatchHighlightDTO rewatch = null;
        if (snapshot.rewatch() != null) {
            var content = displayMetadataResolver.resolveStoredContent(ownerId, snapshot.rewatch().content());
            if (content != null) {
                rewatch = new ProfileRewatchHighlightDTO(
                        snapshot.rewatch().kind(), content, snapshot.rewatch().count());
            }
        }

        ProfileLongestWatchDTO longestWatch = null;
        if (snapshot.longestWatch() != null) {
            var content = snapshot.longestWatch().content() != null
                    ? displayMetadataResolver.resolveStoredContent(ownerId, snapshot.longestWatch().content())
                    : displayMetadataResolver.resolveSeries(ownerId, snapshot.longestWatch().seriesTmdbId());
            if (content != null) {
                longestWatch = new ProfileLongestWatchDTO(
                        content, snapshot.longestWatch().totalMinutesWatched(),
                        snapshot.longestWatch().watchedEpisodeCount());
            }
        }
        return new ProfileHighlightsDTO(rewatch, longestWatch);
    }

    private RatingsSummaryDTO buildRatingsSummary(List<RatingCountDTO> distribution) {
        long totalRatings = distribution.stream().mapToLong(RatingCountDTO::count).sum();
        if (totalRatings == 0) {
            return new RatingsSummaryDTO(0L, null);
        }
        double average = distribution.stream()
                .mapToDouble(row -> row.score() * (double) row.count())
                .sum() / totalRatings;
        return new RatingsSummaryDTO(totalRatings, average);
    }
}
