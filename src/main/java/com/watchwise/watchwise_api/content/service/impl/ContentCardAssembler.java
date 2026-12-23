package com.watchwise.watchwise_api.content.service.impl;

import com.watchwise.watchwise_api.common.concurrent.ShutdownAwareRunnable;
import com.watchwise.watchwise_api.common.tmdb.TmdbCardMetadata;
import com.watchwise.watchwise_api.common.tmdb.TmdbImagePathBuilder;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.content.dto.ContentCardDTO;
import com.watchwise.watchwise_api.content.dto.ContentCardFieldSet;
import com.watchwise.watchwise_api.content.dto.ContentCardStatsDTO;
import com.watchwise.watchwise_api.content.dto.ContentCardViewerStateDTO;
import com.watchwise.watchwise_api.content.dto.ContentPreviewStatus;
import com.watchwise.watchwise_api.content.dto.ContentStatsResponseDTO;
import com.watchwise.watchwise_api.content.dto.ContentViewerStateDTO;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.service.ContentCardContext;
import com.watchwise.watchwise_api.content.service.ContentCardSpec;
import com.watchwise.watchwise_api.content.service.ContentCoordinate;
import com.watchwise.watchwise_api.content.service.ContentStatsService;
import com.watchwise.watchwise_api.content.service.ContentViewerStateService;
import com.watchwise.watchwise_api.contentposter.service.UserContentPosterService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ContentCardAssembler {

    private static final int MAX_STATS_BATCH_SIZE = 100;

    private final ContentStatsService contentStatsService;
    private final ContentViewerStateService contentViewerStateService;
    private final TmdbCardMetadataResolver tmdbCardMetadataResolver;
    private final UserContentPosterService userContentPosterService;
    private final Executor metadataResolutionExecutor;

    @Autowired
    public ContentCardAssembler(
            ContentStatsService contentStatsService,
            ContentViewerStateService contentViewerStateService,
            TmdbCardMetadataResolver tmdbCardMetadataResolver,
            UserContentPosterService userContentPosterService,
            @Qualifier("contentCardMetadataResolutionExecutor") Executor metadataResolutionExecutor) {
        this.contentStatsService = contentStatsService;
        this.contentViewerStateService = contentViewerStateService;
        this.tmdbCardMetadataResolver = tmdbCardMetadataResolver;
        this.userContentPosterService = userContentPosterService;
        this.metadataResolutionExecutor = metadataResolutionExecutor;
    }

    public ContentCardAssembler(
            ContentStatsService contentStatsService,
            ContentViewerStateService contentViewerStateService,
            TmdbCardMetadataResolver tmdbCardMetadataResolver,
            UserContentPosterService userContentPosterService) {
        this(contentStatsService, contentViewerStateService, tmdbCardMetadataResolver,
                userContentPosterService, Runnable::run);
    }

    public Map<ContentCoordinate, ContentCardDTO> assemble(
            Collection<ContentCardSpec> specs,
            ContentCardContext context,
            ContentCardFieldSet field) {
        return assemble(specs, context, field == null ? Set.of() : Set.of(field));
    }

    public Map<ContentCoordinate, ContentCardDTO> assemble(
            Collection<ContentCardSpec> specs,
            ContentCardContext context,
            Set<ContentCardFieldSet> fields) {
        return assembleWithViewerStates(specs, context, fields).cardsByCoordinate();
    }

    public Map<ContentCoordinate, List<String>> resolveGenres(
            Collection<ContentCoordinate> coordinates, String language) {
        List<ContentCardSpec> specs = coordinates.stream()
                .map(coordinate -> new ContentCardSpec(coordinate, null, null, null, null))
                .toList();
        Map<ContentCoordinate, List<String>> genres = new LinkedHashMap<>();
        metadataByCoordinate(specs, new ContentCardContext(language, null, null, null),
                Set.of(ContentCardFieldSet.BASIC_METADATA), false)
                .forEach((coordinate, card) -> {
                    if (card.metadata() != null && card.metadata().genres() != null) {
                        genres.put(coordinate, card.metadata().genres());
                    }
                });
        return genres;
    }

    public Map<ContentCoordinate, ContentCardDTO> assembleBasicMetadataWithKnownIds(
            Collection<ContentCardSpec> specs, ContentCardContext context,
            Map<ContentCoordinate, UUID> knownContentIds) {
        Set<ContentCardFieldSet> fields = Set.of(ContentCardFieldSet.BASIC_METADATA);
        if (knownContentIds.isEmpty()) {
            return assemble(specs, context, fields);
        }
        Map<ContentCoordinate, UUID> contentIds = new LinkedHashMap<>(knownContentIds);
        List<ContentCoordinate> pending = distinctSpecs(specs).stream().map(ContentCardSpec::coordinate)
                .filter(coordinate -> !knownContentIds.containsKey(coordinate)).toList();
        if (!pending.isEmpty()) {
            contentIds.putAll(contentViewerStateService.resolve(null, pending, Map.of())
                    .existingContentIdsByCoordinate());
        }
        var resolution = new ContentViewerStateService.Resolution(Map.of(), contentIds);
        return assembleWithViewerStates(specs, context, fields, true, resolution, null).cardsByCoordinate();
    }

    AssemblyResult assembleWithViewerStates(
            Collection<ContentCardSpec> specs,
            ContentCardContext context,
            Set<ContentCardFieldSet> fields) {
        return assembleWithViewerStates(specs, context, fields, true);
    }

    AssemblyResult assembleWithViewerStates(
            Collection<ContentCardSpec> specs,
            ContentCardContext context,
            Set<ContentCardFieldSet> fields,
            boolean includeEpisodeBackdrops) {
        return assembleWithViewerStates(specs, context, fields, includeEpisodeBackdrops, null, null);
    }

    AssemblyResult assembleWithViewerStates(
            Collection<ContentCardSpec> specs,
            ContentCardContext context,
            Set<ContentCardFieldSet> fields,
            boolean includeEpisodeBackdrops,
            ContentViewerStateService.Resolution resolvedViewerState,
            Map<UUID, ContentStatsResponseDTO> resolvedStats) {
        return assembleWithViewerStates(
                specs, context, fields, includeEpisodeBackdrops, resolvedViewerState, resolvedStats, true);
    }

    AssemblyResult assembleWithViewerStates(
            Collection<ContentCardSpec> specs,
            ContentCardContext context,
            Set<ContentCardFieldSet> fields,
            boolean includeEpisodeBackdrops,
            ContentViewerStateService.Resolution resolvedViewerState,
            Map<UUID, ContentStatsResponseDTO> resolvedStats,
            boolean includeEpisodeProgress) {
        Objects.requireNonNull(context, "context is required");
        List<ContentCardSpec> distinctSpecs = distinctSpecs(specs);
        if (distinctSpecs.isEmpty()) {
            return new AssemblyResult(Map.of(), Map.of());
        }

        Set<ContentCardFieldSet> requestedFields = normalizedFields(fields);
        boolean viewerStateRequested = requestedFields.contains(ContentCardFieldSet.VIEWER_STATE)
                || requestedFields.contains(ContentCardFieldSet.WATCHLIST_MEMBERSHIP)
                || requestedFields.contains(ContentCardFieldSet.WATCHLIST_PROGRESS);
        UUID viewerId = viewerStateRequested ? context.viewerId() : null;
        List<ContentCoordinate> coordinates = distinctSpecs.stream()
                .map(ContentCardSpec::coordinate)
                .toList();
        boolean episodeProgressRequested = requestedFields.contains(ContentCardFieldSet.VIEWER_STATE)
                || requestedFields.contains(ContentCardFieldSet.WATCHLIST_PROGRESS);
        ContentViewerStateService.Resolution resolution = resolvedViewerState;
        if (resolution == null) {
            resolution = viewerId == null || episodeProgressRequested && includeEpisodeProgress
                    ? contentViewerStateService.resolve(viewerId, coordinates, Map.of())
                    : contentViewerStateService.resolve(viewerId, coordinates, Map.of(), false);
        }
        ContentViewerStateService.Resolution viewerResolution = resolution;
        List<UUID> existingContentIds = coordinates.stream()
                .map(viewerResolution.existingContentIdsByCoordinate()::get)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        Map<UUID, ContentStatsResponseDTO> statsByContentId = requestedFields.contains(ContentCardFieldSet.STATS)
                ? resolvedStats == null ? statsByContentId(existingContentIds) : resolvedStats
                : Map.of();
        Map<UUID, String> customPosterByContentId = requestedFields.contains(ContentCardFieldSet.SOCIAL_METADATA)
                && context.posterUserId() != null
                && !existingContentIds.isEmpty()
                ? userContentPosterService.findByUserAndContentIds(
                        context.posterUserId(), existingContentIds)
                : Map.of();

        Map<ContentCoordinate, CardMetadata> metadataByCoordinate = metadataByCoordinate(
                distinctSpecs, context, requestedFields, includeEpisodeBackdrops);

        Map<ContentCoordinate, CardData> cardDataByCoordinate = distinctSpecs.stream()
                .collect(Collectors.toMap(
                        ContentCardSpec::coordinate,
                        spec -> new CardData(
                                spec,
                                metadataByCoordinate.get(spec.coordinate()),
                                includeEpisodeBackdrops
                                        ? metadataByCoordinate.get(seriesCoordinateFor(spec))
                                        : null,
                                viewerResolution.existingContentIdsByCoordinate().get(spec.coordinate()),
                                viewerResolution.statesByCoordinate().get(spec.coordinate()),
                                statsByContentId,
                                customPosterByContentId),
                        (left, right) -> left,
                        LinkedHashMap::new));

        Map<ContentCoordinate, ContentCardDTO> cards = cardDataByCoordinate.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        entry -> toCard(entry.getValue(), requestedFields),
                        (left, right) -> left,
                        LinkedHashMap::new));
        Map<ContentCoordinate, ContentViewerStateDTO> fullViewerStates = viewerStateRequested
                ? new LinkedHashMap<>(viewerResolution.statesByCoordinate())
                : Map.of();
        return new AssemblyResult(cards, fullViewerStates);
    }

    private Map<ContentCoordinate, CardMetadata> metadataByCoordinate(
            List<ContentCardSpec> specs,
            ContentCardContext context,
            Set<ContentCardFieldSet> requestedFields,
            boolean includeEpisodeBackdrops) {
        Map<ContentCoordinate, CardMetadata> metadataByCoordinate = new LinkedHashMap<>();
        if (!requestedFields.contains(ContentCardFieldSet.BASIC_METADATA)) {
            specs.forEach(spec -> metadataByCoordinate.put(
                    spec.coordinate(), new CardMetadata(null, ContentPreviewStatus.AVAILABLE)));
            return metadataByCoordinate;
        }

        Set<ContentCoordinate> seriesBackdropCoordinates = includeEpisodeBackdrops ? specs.stream()
                .map(this::seriesCoordinateFor)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()) : Set.of();
        Map<ContentCoordinate, ContentCardSpec> specsByCoordinate = specs.stream()
                .collect(Collectors.toMap(
                        ContentCardSpec::coordinate,
                        Function.identity(),
                        (left, right) -> left,
                        LinkedHashMap::new));
        for (ContentCoordinate seriesCoordinate : seriesBackdropCoordinates) {
            specsByCoordinate.putIfAbsent(seriesCoordinate,
                    new ContentCardSpec(seriesCoordinate, null, null, null, null));
        }
        List<ContentCardSpec> metadataSpecs = List.copyOf(specsByCoordinate.values());

        List<CompletableFuture<CardMetadata>> futures = metadataSpecs.stream()
                .map(spec -> metadataAsync(
                        spec,
                        context,
                        requestedFields,
                        seriesBackdropCoordinates.contains(spec.coordinate())))
                .toList();
        for (int index = 0; index < metadataSpecs.size(); index++) {
            try {
                metadataByCoordinate.put(metadataSpecs.get(index).coordinate(), futures.get(index).join());
            } catch (CompletionException exception) {
                Throwable cause = exception.getCause();
                if (cause instanceof RuntimeException runtimeException) throw runtimeException;
                if (cause instanceof Error error) throw error;
                throw exception;
            }
        }
        return metadataByCoordinate;
    }

    private CompletableFuture<CardMetadata> metadataAsync(
            ContentCardSpec spec,
            ContentCardContext context,
            Set<ContentCardFieldSet> requestedFields,
            boolean forceTmdbLookup) {
        CompletableFuture<CardMetadata> future = new CompletableFuture<>();
        AtomicBoolean started = new AtomicBoolean();
        ShutdownAwareRunnable task = new ShutdownAwareRunnable() {
            @Override
            public void run() {
                started.set(true);
                try {
                    future.complete(metadata(spec, context, requestedFields, forceTmdbLookup));
                } catch (Throwable exception) {
                    future.completeExceptionally(exception);
                }
            }

            @Override
            public boolean hasStarted() {
                return started.get();
            }

            @Override
            public void onShutdownRejection() {
                future.complete(missingMetadata(spec));
            }
        };
        try {
            metadataResolutionExecutor.execute(task);
        } catch (RejectedExecutionException rejected) {
            future.completeExceptionally(rejected);
        }
        return future;
    }

    private List<ContentCardSpec> distinctSpecs(Collection<ContentCardSpec> specs) {
        if (specs == null || specs.isEmpty()) {
            return List.of();
        }
        return specs.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toMap(
                        ContentCardSpec::coordinate,
                        Function.identity(),
                        (left, right) -> left,
                        LinkedHashMap::new))
                .values().stream()
                .toList();
    }

    private Set<ContentCardFieldSet> normalizedFields(Set<ContentCardFieldSet> fields) {
        if (fields == null || fields.isEmpty()) {
            return Set.of();
        }
        Set<ContentCardFieldSet> normalized = fields.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(ContentCardFieldSet.class)));
        if (normalized.contains(ContentCardFieldSet.STATS)) {
            normalized.add(ContentCardFieldSet.TMDB_VOTE_AVERAGE);
        }
        if (normalized.contains(ContentCardFieldSet.TMDB_VOTE_AVERAGE)) {
            normalized.add(ContentCardFieldSet.BASIC_METADATA);
        }
        return Set.copyOf(normalized);
    }

    private Map<UUID, ContentStatsResponseDTO> statsByContentId(Collection<UUID> contentIds) {
        List<UUID> distinctContentIds = contentIds == null
                ? List.of()
                : contentIds.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctContentIds.isEmpty()) {
            return Map.of();
        }

        Map<UUID, ContentStatsResponseDTO> statsByContentId = new LinkedHashMap<>();
        for (int start = 0; start < distinctContentIds.size(); start += MAX_STATS_BATCH_SIZE) {
            int end = Math.min(start + MAX_STATS_BATCH_SIZE, distinctContentIds.size());
            List<ContentStatsResponseDTO> stats = contentStatsService.getCommunityStatsBatch(
                    distinctContentIds.subList(start, end));
            if (stats == null) {
                stats = contentStatsService.getStatsBatch(distinctContentIds.subList(start, end));
            }
            if (stats == null) {
                continue;
            }
            stats.stream()
                    .filter(Objects::nonNull)
                    .filter(stat -> stat.contentId() != null)
                    .forEach(stat -> statsByContentId.putIfAbsent(stat.contentId(), stat));
        }
        return statsByContentId;
    }

    private CardMetadata metadata(
            ContentCardSpec spec,
            ContentCardContext context,
            Set<ContentCardFieldSet> requestedFields,
            boolean forceTmdbLookup) {
        boolean voteAverageRequested = requestedFields.contains(ContentCardFieldSet.TMDB_VOTE_AVERAGE);
        if (!requestedFields.contains(ContentCardFieldSet.BASIC_METADATA)) {
            return new CardMetadata(null, ContentPreviewStatus.AVAILABLE);
        }
        if (voteAverageRequested && spec.tmdbVoteAverageResolved() && !forceTmdbLookup) {
            return missingMetadata(spec);
        }
        if (!forceTmdbLookup && !voteAverageRequested && hasAllKnownMetadata(spec)) {
            return new CardMetadata(null, ContentPreviewStatus.AVAILABLE);
        }

        TmdbLookupResult<TmdbCardMetadata> lookup = tmdbCardMetadataResolver.resolve(
                spec.coordinate(), context.language());
        if (lookup instanceof TmdbLookupResult.Found<TmdbCardMetadata> found) {
            TmdbCardMetadata value = found.value();
            return new CardMetadata(value, metadataStatus(spec, value));
        }
        return missingMetadata(spec);
    }

    private CardMetadata missingMetadata(ContentCardSpec spec) {
        return new CardMetadata(null, hasKnownMetadata(spec)
                ? ContentPreviewStatus.PARTIAL
                : ContentPreviewStatus.UNAVAILABLE);
    }

    private boolean hasAllKnownMetadata(ContentCardSpec spec) {
        return spec.title() != null
                && spec.posterPath() != null
                && spec.releaseDate() != null
                && spec.genres() != null
                && (spec.runtimeMinutes() != null || spec.coordinate().type() == ContentType.SEASON);
    }

    private boolean hasKnownMetadata(ContentCardSpec spec) {
        return spec.title() != null
                || spec.posterPath() != null
                || spec.releaseDate() != null
                || spec.runtimeMinutes() != null
                || spec.genres() != null;
    }

    private ContentPreviewStatus metadataStatus(ContentCardSpec spec, TmdbCardMetadata metadata) {
        if (metadata == null) {
            return hasKnownMetadata(spec) ? ContentPreviewStatus.PARTIAL : ContentPreviewStatus.UNAVAILABLE;
        }
        boolean hasTitle = spec.title() != null || metadata.title() != null;
        boolean hasPoster = spec.posterPath() != null || metadata.posterPath() != null;
        boolean hasReleaseDate = spec.releaseDate() != null || parseDate(metadata.releaseDate()) != null;
        boolean hasRuntime = spec.runtimeMinutes() != null || metadata.runtimeMinutes() != null;
        boolean runtimeOptional = spec.coordinate().type() == ContentType.SEASON;
        return hasTitle && hasPoster && hasReleaseDate && (hasRuntime || runtimeOptional)
                ? ContentPreviewStatus.AVAILABLE
                : ContentPreviewStatus.PARTIAL;
    }

    private ContentCardDTO toCard(CardData data, Set<ContentCardFieldSet> requestedFields) {
        ContentCardSpec spec = data.spec();
        ContentCoordinate coordinate = spec.coordinate();
        TmdbCardMetadata metadata = data.metadata().metadata();
        TmdbCardMetadata backdropMetadata = data.seriesMetadata() != null && data.seriesMetadata().metadata() != null
                ? data.seriesMetadata().metadata()
                : coordinate.type() == ContentType.EPISODE ? null : metadata;
        String title = spec.title() != null ? spec.title() : metadataValue(metadata, TmdbCardMetadata::title);
        String posterPath = spec.posterPath() != null
                ? spec.posterPath()
                : metadataValue(metadata, TmdbCardMetadata::posterPath);
        String backdropPath = TmdbImagePathBuilder.backdropPath(
                metadataValue(backdropMetadata, TmdbCardMetadata::backdropPath));
        LocalDate releaseDate = spec.releaseDate() != null
                ? spec.releaseDate()
                : parseDate(metadataValue(metadata, TmdbCardMetadata::releaseDate));
        Integer runtimeMinutes = spec.runtimeMinutes() != null
                ? spec.runtimeMinutes()
                : metadata == null ? null : metadata.runtimeMinutes();
        Integer numberOfSeasons = metadata == null ? null : metadata.numberOfSeasons();
        Integer numberOfEpisodes = coordinate.type() == ContentType.SERIES && metadata != null
                ? metadata.numberOfEpisodes()
                : null;
        List<String> genres = spec.genres() != null
                ? spec.genres()
                : metadata == null ? null : metadata.genres();
        Double tmdbVoteAverage = requestedFields.contains(ContentCardFieldSet.TMDB_VOTE_AVERAGE)
                ? spec.tmdbVoteAverageResolved()
                        ? spec.tmdbVoteAverage()
                        : metadata == null ? null : metadata.voteAverage()
                : null;
        ContentCardStatsDTO stats = requestedFields.contains(ContentCardFieldSet.STATS)
                ? toStats(data.contentId(), data.contentId() == null
                        ? null
                        : data.statsByContentId().get(data.contentId()))
                : null;
        ContentCardViewerStateDTO viewerState = requestedFields.contains(ContentCardFieldSet.VIEWER_STATE)
                || requestedFields.contains(ContentCardFieldSet.WATCHLIST_MEMBERSHIP)
                || requestedFields.contains(ContentCardFieldSet.WATCHLIST_PROGRESS)
                ? toViewerState(data.resolutionState(), requestedFields)
                : null;
        String customPosterUrl = requestedFields.contains(ContentCardFieldSet.SOCIAL_METADATA)
                ? data.contentId() == null ? null : data.customPosterByContentId().get(data.contentId())
                : null;
        return new ContentCardDTO(
                data.contentId(),
                coordinate.type(),
                coordinate.tmdbId(),
                coordinate.seriesTmdbId(),
                coordinate.seasonNumber(),
                coordinate.episodeNumber(),
                title,
                posterPath,
                backdropPath,
                customPosterUrl,
                releaseDate,
                releaseDate == null ? null : releaseDate.getYear(),
                tmdbVoteAverage,
                runtimeMinutes,
                null,
                numberOfSeasons,
                numberOfEpisodes,
                genres,
                stats,
                viewerState,
                data.metadata().status(),
                coordinate.type() == ContentType.EPISODE
                        ? TmdbImagePathBuilder.backdropPath(metadataValue(metadata, TmdbCardMetadata::posterPath)) : null);
    }

    private ContentCardStatsDTO toStats(UUID contentId, ContentStatsResponseDTO stats) {
        if (stats == null) {
            return new ContentCardStatsDTO(null, 0L, 0L, 0L);
        }
        return new ContentCardStatsDTO(
                stats.averageScore(), stats.playsCount(), stats.reviewsCount(), stats.commentsCount());
    }

    private ContentCardViewerStateDTO toViewerState(
            ContentViewerStateDTO state, Set<ContentCardFieldSet> requestedFields) {
        if (state == null) {
            return null;
        }
        boolean includeViewerState = requestedFields.contains(ContentCardFieldSet.VIEWER_STATE);
        boolean includeWatchlistMembership = includeViewerState
                || requestedFields.contains(ContentCardFieldSet.WATCHLIST_MEMBERSHIP);
        boolean includeWatchlistProgress = requestedFields.contains(ContentCardFieldSet.WATCHLIST_PROGRESS);
        return new ContentCardViewerStateDTO(
                includeViewerState || includeWatchlistProgress ? state.watchStatus() : null,
                includeViewerState ? state.myRating() : null,
                includeViewerState ? state.myReview() : null,
                includeViewerState ? state.lastWatchedDate() : null,
                includeViewerState ? state.lastWatchNumber() : null,
                includeViewerState ? state.watchedInTheater() : null,
                includeViewerState ? state.playsCount() : null,
                includeWatchlistMembership || includeWatchlistProgress ? state.inWatchlist() : null,
                includeWatchlistProgress ? state.dropped() : null,
                includeViewerState || includeWatchlistProgress ? state.watchedEpisodeCount() : null,
                includeViewerState || includeWatchlistProgress ? state.releasedEpisodeCount() : null,
                includeViewerState ? state.currentRatingVersion() : null,
                includeViewerState ? state.reviewsCount() : null,
                includeViewerState ? state.reviewIds() : List.of(),
                includeWatchlistMembership || includeWatchlistProgress ? state.watchlistEntryId() : null);
    }

    private String metadataValue(TmdbCardMetadata metadata, Function<TmdbCardMetadata, String> getter) {
        return metadata == null ? null : getter.apply(metadata);
    }

    private ContentCoordinate seriesCoordinateFor(ContentCardSpec spec) {
        ContentCoordinate coordinate = spec.coordinate();
        return (coordinate.type() == ContentType.EPISODE || coordinate.type() == ContentType.SEASON)
                && coordinate.seriesTmdbId() != null
                && !coordinate.seriesTmdbId().isBlank()
                ? new ContentCoordinate(ContentType.SERIES, coordinate.seriesTmdbId(), null, null, null)
                : null;
    }

    private LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    record AssemblyResult(
            Map<ContentCoordinate, ContentCardDTO> cardsByCoordinate,
            Map<ContentCoordinate, ContentViewerStateDTO> viewerStatesByCoordinate) {
    }

    private record CardData(
            ContentCardSpec spec,
            CardMetadata metadata,
            CardMetadata seriesMetadata,
            UUID contentId,
            ContentViewerStateDTO resolutionState,
            Map<UUID, ContentStatsResponseDTO> statsByContentId,
            Map<UUID, String> customPosterByContentId) {
    }

    private record CardMetadata(TmdbCardMetadata metadata, ContentPreviewStatus status) {
    }
}
