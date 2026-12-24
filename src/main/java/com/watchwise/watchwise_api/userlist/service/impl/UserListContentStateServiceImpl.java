package com.watchwise.watchwise_api.userlist.service.impl;

import com.watchwise.watchwise_api.common.concurrent.ShutdownAwareRunnable;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.content.dto.ContentStateDTO;
import com.watchwise.watchwise_api.content.dto.WatchStatus;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.repository.ContentWatchProgressRepository;
import com.watchwise.watchwise_api.content.service.ContentCoordinate;
import com.watchwise.watchwise_api.content.service.ContentSchedule;
import com.watchwise.watchwise_api.content.service.ContentScheduleLookup;
import com.watchwise.watchwise_api.content.service.ContentScheduleReader;
import com.watchwise.watchwise_api.content.service.ContentStateResolver;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryRepository;
import com.watchwise.watchwise_api.diaryentry.repository.WatchedEpisodeCoordinate;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.userlist.entity.UserListItem;
import com.watchwise.watchwise_api.userlist.service.UserListContentStateResult;
import com.watchwise.watchwise_api.userlist.service.UserListContentStateService;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class UserListContentStateServiceImpl implements UserListContentStateService {

    private final UserRepository userRepository;
    private final DiaryEntryRepository diaryEntryRepository;
    private final ContentScheduleReader contentScheduleReader;
    private final ContentWatchProgressRepository watchProgressRepository;
    private final ContentStateResolver contentStateResolver;
    private final Executor scheduleFetchExecutor;
    private final Clock clock;

    @Autowired
    public UserListContentStateServiceImpl(
            UserRepository userRepository,
            DiaryEntryRepository diaryEntryRepository,
            ContentScheduleReader contentScheduleReader,
            ContentWatchProgressRepository watchProgressRepository,
            @Qualifier("listContentStateScheduleExecutor") Executor scheduleFetchExecutor,
            Clock clock) {
        this(userRepository, diaryEntryRepository, contentScheduleReader, watchProgressRepository,
                new ContentStateResolver(), scheduleFetchExecutor, clock);
    }

    public UserListContentStateServiceImpl(
            UserRepository userRepository,
            DiaryEntryRepository diaryEntryRepository,
            ContentScheduleReader contentScheduleReader,
            ContentStateResolver contentStateResolver,
            Clock clock) {
        this(userRepository, diaryEntryRepository, contentScheduleReader, null,
                contentStateResolver, Runnable::run, clock);
    }

    public UserListContentStateServiceImpl(
            UserRepository userRepository,
            DiaryEntryRepository diaryEntryRepository,
            ContentScheduleReader contentScheduleReader,
            Clock clock) {
        this(userRepository, diaryEntryRepository, contentScheduleReader, null,
                new ContentStateResolver(), Runnable::run, clock);
    }

    public UserListContentStateServiceImpl(
            UserRepository userRepository,
            DiaryEntryRepository diaryEntryRepository,
            ContentScheduleReader contentScheduleReader,
            ContentWatchProgressRepository watchProgressRepository,
            ContentStateResolver contentStateResolver,
            Executor scheduleFetchExecutor,
            Clock clock) {
        this.userRepository = userRepository;
        this.diaryEntryRepository = diaryEntryRepository;
        this.contentScheduleReader = contentScheduleReader;
        this.watchProgressRepository = watchProgressRepository;
        this.contentStateResolver = contentStateResolver;
        this.scheduleFetchExecutor = Objects.requireNonNull(scheduleFetchExecutor);
        this.clock = clock;
    }

    @Override
    public UserListContentStateResult resolve(UUID viewerId, Collection<UserListItem> items) {
        Set<UUID> allIds = items == null ? Set.of() : items.stream()
                .filter(Objects::nonNull)
                .map(UserListItem::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toUnmodifiableSet());
        return resolve(viewerId, items, allIds, Set.of(), null);
    }

    @Override
    public Map<UUID, Double> resolveWatchedPercentages(UUID viewerId, Collection<UserListItem> items) {
        return resolve(viewerId, items, Set.of(), Set.of(), null).watchedPercentageByListId();
    }

    @Override
    public UserListContentStateResult resolve(
            UUID viewerId,
            Collection<UserListItem> allItems,
            Set<UUID> detailedStateItemIds,
            Set<UUID> statusFilterCandidateItemIds,
            WatchStatus requiredWatchStatusFilter) {
        User viewer = userRepository.findById(viewerId)
                .orElseThrow(() -> new NotFoundException("User not found"));

        Collection<UserListItem> items = allItems == null ? List.of() : allItems;
        Set<UUID> detailedIds = detailedStateItemIds == null ? Set.of() : detailedStateItemIds;
        Set<UUID> filterCandidateIds = statusFilterCandidateItemIds == null ? Set.of() : statusFilterCandidateItemIds;
        boolean disambiguateUnstartedForFilter = requiredWatchStatusFilter == WatchStatus.UNWATCHED
                || requiredWatchStatusFilter == WatchStatus.UNKNOWN;

        List<UserListItem> contentItems = items.stream()
                .filter(Objects::nonNull)
                .filter(item -> item.getContent() != null)
                .toList();

        Set<UUID> directContentIds = contentItems.stream()
                .map(UserListItem::getContent)
                .filter(content -> content.getType() == ContentType.MOVIE || content.getType() == ContentType.EPISODE)
                .map(Content::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toUnmodifiableSet());
        Set<String> seriesTmdbIds = contentItems.stream()
                .map(UserListItem::getContent)
                .filter(content -> content.getType() == ContentType.SERIES
                        || content.getType() == ContentType.SEASON
                        || content.getType() == ContentType.EPISODE)
                .map(this::seriesTmdbIdFor)
                .filter(this::hasText)
                .collect(Collectors.toUnmodifiableSet());

        Set<UUID> watchedDirectContentIds = directContentIds.isEmpty()
                ? Set.of()
                : immutableSet(diaryEntryRepository.findWatchedDirectContentIds(viewerId, directContentIds));
        Set<WatchedEpisodeCoordinate> watchedEpisodeCoordinates = seriesTmdbIds.isEmpty()
                ? Set.of()
                : immutableSet(diaryEntryRepository.findWatchedEpisodeCoordinates(viewerId, seriesTmdbIds));

        Set<SeasonKey> startedSeasonKeys = watchedEpisodeCoordinates.stream()
                .filter(coord -> hasText(coord.seriesTmdbId())
                        && coord.seasonNumber() != null && coord.seasonNumber() > 0
                        && coord.episodeNumber() != null && coord.episodeNumber() > 0)
                .map(coord -> new SeasonKey(coord.seriesTmdbId(), coord.seasonNumber()))
                .collect(Collectors.toUnmodifiableSet());
        Set<String> startedSeriesIds = startedSeasonKeys.stream()
                .map(SeasonKey::seriesTmdbId)
                .collect(Collectors.toUnmodifiableSet());

        Set<ContentCoordinate> persistedCandidates = collectPersistedProgressCandidates(
                contentItems, detailedIds, filterCandidateIds, disambiguateUnstartedForFilter,
                startedSeriesIds, startedSeasonKeys);
        Map<ContentCoordinate, ContentStateResolver.WatchProgress> persistedProgress =
                watchProgressRepository == null || persistedCandidates.isEmpty()
                        ? Map.of()
                        : safeMap(watchProgressRepository.findCurrentProgress(
                                viewerId, persistedCandidates, clock.instant()));

        ScheduleBatch batch = fetchSchedulesInParallel(
                contentItems, detailedIds, filterCandidateIds, disambiguateUnstartedForFilter,
                startedSeriesIds, startedSeasonKeys, persistedProgress,
                viewer.getPreferredRegion(), viewer.getPreferredLanguage());

        Map<UUID, ContentStateDTO> stateByItemId = new LinkedHashMap<>();
        Map<UUID, Integer> contentCountByListId = new LinkedHashMap<>();
        Map<UUID, Integer> watchedCountByListId = new LinkedHashMap<>();
        Set<UUID> listIds = new LinkedHashSet<>();

        for (UserListItem item : items) {
            if (item == null || item.getUserList() == null || item.getUserList().getId() == null) {
                continue;
            }
            UUID listId = item.getUserList().getId();
            listIds.add(listId);
            Content content = item.getContent();
            if (content == null) {
                continue;
            }

            contentCountByListId.merge(listId, 1, Integer::sum);
            boolean detailed = item.getId() != null && detailedIds.contains(item.getId());
            ContentStateDTO state = resolveItemState(
                    content, detailed, persistedProgress, batch,
                    watchedDirectContentIds, watchedEpisodeCoordinates);
            if (item.getId() != null) {
                stateByItemId.put(item.getId(), state);
            }
            if (state.watchStatus() == WatchStatus.WATCHED) {
                watchedCountByListId.merge(listId, 1, Integer::sum);
            }
        }

        Map<UUID, Double> watchedPercentageByListId = new LinkedHashMap<>();
        for (UUID listId : listIds) {
            int contentCount = contentCountByListId.getOrDefault(listId, 0);
            int watchedCount = watchedCountByListId.getOrDefault(listId, 0);
            watchedPercentageByListId.put(
                    listId,
                    contentCount == 0 ? 0.0 : watchedCount * 100.0 / contentCount);
        }

        return new UserListContentStateResult(
                Collections.unmodifiableMap(stateByItemId),
                Collections.unmodifiableMap(watchedPercentageByListId));
    }

    private Set<ContentCoordinate> collectPersistedProgressCandidates(
            List<UserListItem> contentItems,
            Set<UUID> detailedIds,
            Set<UUID> filterCandidateIds,
            boolean disambiguateUnstartedForFilter,
            Set<String> startedSeriesIds,
            Set<SeasonKey> startedSeasonKeys) {
        Set<ContentCoordinate> candidates = new LinkedHashSet<>();
        for (UserListItem item : contentItems) {
            Content content = item.getContent();
            boolean detailed = item.getId() != null && detailedIds.contains(item.getId());
            boolean filterNeedsDisambiguation = disambiguateUnstartedForFilter
                    && item.getId() != null && filterCandidateIds.contains(item.getId());
            if (content.getType() == ContentType.SERIES && hasText(content.getTmdbId())) {
                if (detailed || filterNeedsDisambiguation || startedSeriesIds.contains(content.getTmdbId())) {
                    candidates.add(ContentCoordinate.from(content));
                }
            } else if (content.getType() == ContentType.SEASON
                    && hasText(content.getSeriesTmdbId())
                    && content.getSeasonNumber() != null && content.getSeasonNumber() > 0) {
                SeasonKey key = new SeasonKey(content.getSeriesTmdbId(), content.getSeasonNumber());
                if (!detailed && (filterNeedsDisambiguation || startedSeasonKeys.contains(key))) {
                    candidates.add(ContentCoordinate.from(content));
                }
            }
        }
        return candidates;
    }

    private ScheduleBatch fetchSchedulesInParallel(
            List<UserListItem> contentItems,
            Set<UUID> detailedIds,
            Set<UUID> filterCandidateIds,
            boolean disambiguateUnstartedForFilter,
            Set<String> startedSeriesIds,
            Set<SeasonKey> startedSeasonKeys,
            Map<ContentCoordinate, ContentStateResolver.WatchProgress> persistedProgress,
            String region,
            String language) {
        Set<String> movieIds = new LinkedHashSet<>();
        Set<String> seriesSummaryIds = new LinkedHashSet<>();
        Set<String> seriesIds = new LinkedHashSet<>();
        Set<SeasonKey> seasonKeys = new LinkedHashSet<>();

        for (UserListItem item : contentItems) {
            Content content = item.getContent();
            boolean detailed = item.getId() != null && detailedIds.contains(item.getId());
            boolean filterNeedsDisambiguation = disambiguateUnstartedForFilter
                    && item.getId() != null && filterCandidateIds.contains(item.getId());
            switch (content.getType()) {
                case MOVIE -> {
                    if (detailed && hasText(content.getTmdbId())) {
                        movieIds.add(content.getTmdbId());
                    }
                }
                case SERIES -> {
                    if (!hasText(content.getTmdbId())) {
                        continue;
                    }
                    ContentCoordinate coordinate = ContentCoordinate.from(content);
                    if (persistedProgress.containsKey(coordinate)) {
                        if (detailed) {
                            seriesSummaryIds.add(content.getTmdbId());
                        }
                    } else if (detailed || filterNeedsDisambiguation || startedSeriesIds.contains(content.getTmdbId())) {
                        seriesIds.add(content.getTmdbId());
                    }
                }
                case SEASON -> {
                    if (!hasText(content.getSeriesTmdbId())
                            || content.getSeasonNumber() == null || content.getSeasonNumber() <= 0) {
                        continue;
                    }
                    SeasonKey key = new SeasonKey(content.getSeriesTmdbId(), content.getSeasonNumber());
                    ContentCoordinate coordinate = ContentCoordinate.from(content);
                    if (detailed) {
                        seasonKeys.add(key);
                    } else if (!persistedProgress.containsKey(coordinate)
                            && (filterNeedsDisambiguation || startedSeasonKeys.contains(key))) {
                        seasonKeys.add(key);
                    }
                }
                case EPISODE -> {
                    if (detailed && hasText(content.getSeriesTmdbId())
                            && content.getSeasonNumber() != null && content.getSeasonNumber() > 0) {
                        seasonKeys.add(new SeasonKey(content.getSeriesTmdbId(), content.getSeasonNumber()));
                    }
                }
            }
        }

        seriesSummaryIds.removeAll(seriesIds);

        var movieFutures = submitSchedules(movieIds, id -> contentScheduleReader.readMovie(id, region, language));
        var seriesSummaryFutures = submitSchedules(seriesSummaryIds,
                id -> contentScheduleReader.readSeriesSummary(id, language));
        var seriesFutures = submitSchedules(seriesIds, id -> contentScheduleReader.readSeries(id, region, language));
        var seasonFutures = submitSchedules(seasonKeys,
                key -> contentScheduleReader.readSeason(key.seriesTmdbId(), key.seasonNumber(), region, language));

        return new ScheduleBatch(
                joinAll(movieFutures), joinAll(seriesSummaryFutures), joinAll(seriesFutures), joinAll(seasonFutures));
    }

    private <K> Map<K, CompletableFuture<ContentScheduleLookup>> submitSchedules(
            Set<K> keys, Function<K, ContentScheduleLookup> loader) {
        Map<K, CompletableFuture<ContentScheduleLookup>> futures = new LinkedHashMap<>();
        keys.forEach(key -> futures.put(key, supplyScheduleAsync(() -> loader.apply(key))));
        return futures;
    }

    private CompletableFuture<ContentScheduleLookup> supplyScheduleAsync(Supplier<ContentScheduleLookup> loader) {
        CompletableFuture<ContentScheduleLookup> future = new CompletableFuture<>();
        AtomicBoolean started = new AtomicBoolean();
        ShutdownAwareRunnable task = new ShutdownAwareRunnable() {
            @Override
            public void run() {
                started.set(true);
                try {
                    ContentScheduleLookup lookup = loader.get();
                    future.complete(lookup == null ? new ContentScheduleLookup.Unavailable() : lookup);
                } catch (Throwable failure) {
                    future.completeExceptionally(failure);
                }
            }

            @Override
            public boolean hasStarted() {
                return started.get();
            }

            @Override
            public void onShutdownRejection() {
                future.complete(new ContentScheduleLookup.Unavailable());
            }
        };
        try {
            scheduleFetchExecutor.execute(task);
        } catch (RejectedExecutionException rejected) {
            future.complete(new ContentScheduleLookup.Unavailable());
        }
        return future;
    }

    private <K> Map<K, ContentScheduleLookup> joinAll(Map<K, CompletableFuture<ContentScheduleLookup>> futures) {
        Map<K, ContentScheduleLookup> results = new LinkedHashMap<>();
        for (Map.Entry<K, CompletableFuture<ContentScheduleLookup>> entry : futures.entrySet()) {
            try {
                results.put(entry.getKey(), entry.getValue().join());
            } catch (CompletionException exception) {
                Throwable cause = exception.getCause();
                if (cause instanceof RuntimeException runtimeException) {
                    throw runtimeException;
                }
                if (cause instanceof Error error) {
                    throw error;
                }
                throw exception;
            }
        }
        return results;
    }

    private ContentStateDTO resolveItemState(
            Content content,
            boolean detailed,
            Map<ContentCoordinate, ContentStateResolver.WatchProgress> persistedProgress,
            ScheduleBatch batch,
            Set<UUID> watchedDirectContentIds,
            Set<WatchedEpisodeCoordinate> watchedEpisodeCoordinates) {
        if (!detailed && (content.getType() == ContentType.MOVIE || content.getType() == ContentType.EPISODE)) {
            return contentStateResolver.resolve(
                    content, ContentSchedule.unknownFor(content),
                    watchedDirectContentIds, watchedEpisodeCoordinates, clock);
        }
        if (content.getType() == ContentType.SERIES && hasText(content.getTmdbId())) {
            ContentStateResolver.WatchProgress persisted = persistedProgress.get(ContentCoordinate.from(content));
            if (persisted != null) {
                ContentSchedule summary = detailed
                        ? foundSchedule(batch.seriesSummaryLookups().get(content.getTmdbId()),
                                batch.seriesLookups().get(content.getTmdbId()))
                        : null;
                return contentStateResolver.resolveWithKnownWatchProgress(content, persisted, summary, clock);
            }
        }
        if (!detailed && content.getType() == ContentType.SEASON
                && hasText(content.getSeriesTmdbId())
                && content.getSeasonNumber() != null && content.getSeasonNumber() > 0) {
            ContentStateResolver.WatchProgress persisted = persistedProgress.get(ContentCoordinate.from(content));
            if (persisted != null) {
                return contentStateResolver.resolveWithKnownWatchProgress(content, persisted, null, clock);
            }
        }
        ContentSchedule schedule = scheduleFor(
                content, batch.movieLookups(), batch.seriesLookups(), batch.seasonLookups());
        return contentStateResolver.resolve(
                content, schedule, watchedDirectContentIds, watchedEpisodeCoordinates, clock);
    }

    private ContentSchedule foundSchedule(ContentScheduleLookup primary, ContentScheduleLookup fallback) {
        if (primary instanceof ContentScheduleLookup.Found found) {
            return found.schedule();
        }
        if (fallback instanceof ContentScheduleLookup.Found found) {
            return found.schedule();
        }
        return null;
    }

    private <K, V> Map<K, V> safeMap(Map<K, V> values) {
        return values == null ? Map.of() : values;
    }

    private record ScheduleBatch(
            Map<String, ContentScheduleLookup> movieLookups,
            Map<String, ContentScheduleLookup> seriesSummaryLookups,
            Map<String, ContentScheduleLookup> seriesLookups,
            Map<SeasonKey, ContentScheduleLookup> seasonLookups) {
    }

    private ContentSchedule scheduleFor(
            Content content,
            Map<String, ContentScheduleLookup> movieLookups,
            Map<String, ContentScheduleLookup> seriesLookups,
            Map<SeasonKey, ContentScheduleLookup> seasonLookups) {
        ContentScheduleLookup lookup = switch (content.getType()) {
            case MOVIE -> movieLookups.get(content.getTmdbId());
            case SERIES -> seriesLookups.get(content.getTmdbId());
            case SEASON, EPISODE -> seasonLookups.get(new SeasonKey(
                    content.getSeriesTmdbId(), content.getSeasonNumber()));
        };

        if (lookup instanceof ContentScheduleLookup.Found found) {
            return content.getType() == ContentType.EPISODE
                    ? episodeScheduleFor(content, found.schedule())
                    : found.schedule();
        }
        return ContentSchedule.unknownFor(content);
    }

    private ContentSchedule episodeScheduleFor(Content episode, ContentSchedule seasonSchedule) {
        return seasonSchedule.episodes().stream()
                .filter(candidate -> candidate.seriesTmdbId() == null
                        || Objects.equals(episode.getSeriesTmdbId(), candidate.seriesTmdbId()))
                .filter(candidate -> Objects.equals(episode.getSeasonNumber(), candidate.seasonNumber()))
                .filter(candidate -> Objects.equals(episode.getEpisodeNumber(), candidate.episodeNumber()))
                .findFirst()
                .map(candidate -> new ContentSchedule(
                        seasonSchedule.key(),
                        candidate.releaseDate(),
                        seasonSchedule.externalStatus(),
                        List.of(candidate),
                        seasonSchedule.complete(),
                        seasonSchedule.releaseDateLookupUnavailable(),
                        seasonSchedule.title(),
                        seasonSchedule.posterPath(),
                        seasonSchedule.expectedEpisodeCountsBySeason()))
                .orElseGet(() -> ContentSchedule.unknownFor(episode));
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String seriesTmdbIdFor(Content content) {
        return content.getType() == ContentType.SERIES
                ? content.getTmdbId()
                : content.getSeriesTmdbId();
    }

    private <T> Set<T> immutableSet(Collection<T> values) {
        return values == null || values.isEmpty() ? Set.of() : Set.copyOf(values);
    }

    private record SeasonKey(String seriesTmdbId, Integer seasonNumber) {
    }
}
