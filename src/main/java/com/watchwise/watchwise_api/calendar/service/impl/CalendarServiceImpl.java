package com.watchwise.watchwise_api.calendar.service.impl;

import com.watchwise.watchwise_api.calendar.dto.CalendarEventDTO;
import com.watchwise.watchwise_api.calendar.dto.CalendarEventContentDTO;
import com.watchwise.watchwise_api.calendar.dto.CalendarResponseDTO;
import com.watchwise.watchwise_api.calendar.dto.CalendarSource;
import com.watchwise.watchwise_api.calendar.dto.EpisodeCalendarContentDTO;
import com.watchwise.watchwise_api.calendar.dto.MovieCalendarContentDTO;
import com.watchwise.watchwise_api.calendar.dto.SeasonCalendarContentDTO;
import com.watchwise.watchwise_api.calendar.dto.SeriesCalendarContentDTO;
import com.watchwise.watchwise_api.calendar.entity.CalendarScheduleSnapshot;
import com.watchwise.watchwise_api.calendar.repository.CalendarScheduleSnapshotStore;
import com.watchwise.watchwise_api.calendar.service.CalendarAssemblyInput;
import com.watchwise.watchwise_api.calendar.service.CalendarInterest;
import com.watchwise.watchwise_api.calendar.service.CalendarInterestReader;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleKey;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleLookup;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleProvider;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleReadModel;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleSynchronizer;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleBatch;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleCadence;
import com.watchwise.watchwise_api.calendar.service.CalendarSeasonSchedule;
import com.watchwise.watchwise_api.calendar.service.CalendarService;
import com.watchwise.watchwise_api.calendar.service.CalendarWatchedContentReader;
import com.watchwise.watchwise_api.calendar.service.WatchedCalendarKey;
import com.watchwise.watchwise_api.common.exception.TmdbUnavailableException;
import com.watchwise.watchwise_api.common.tmdb.TmdbCardMetadata;
import com.watchwise.watchwise_api.common.tmdb.TmdbImagePathBuilder;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupOrigin;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.dto.ContentCardDTO;
import com.watchwise.watchwise_api.content.dto.ContentCardFieldSet;
import com.watchwise.watchwise_api.content.dto.ContentPreviewStatus;
import com.watchwise.watchwise_api.content.service.ContentCardSpec;
import com.watchwise.watchwise_api.content.service.ContentCardContext;
import com.watchwise.watchwise_api.content.service.ContentCoordinate;
import com.watchwise.watchwise_api.content.service.impl.ContentCardAssembler;
import com.watchwise.watchwise_api.content.service.impl.TmdbCardMetadataResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class CalendarServiceImpl implements CalendarService {

    private final CalendarInterestReader interestReader;
    private final CalendarScheduleSnapshotStore snapshotStore;
    private final CalendarScheduleProvider scheduleProvider;
    private final CalendarScheduleSynchronizer scheduleSynchronizer;
    private final CalendarWatchedContentReader watchedContentReader;
    private final Clock clock;
    private final TmdbCardMetadataResolver tmdbCardMetadataResolver;
    private final ContentCardAssembler contentCardAssembler;
    private final CalendarEventAssembler eventAssembler = new CalendarEventAssembler();

    @Autowired
    public CalendarServiceImpl(
            CalendarInterestReader interestReader,
            CalendarScheduleSnapshotStore snapshotStore,
            CalendarScheduleProvider scheduleProvider,
            CalendarScheduleSynchronizer scheduleSynchronizer,
            CalendarWatchedContentReader watchedContentReader,
            Clock clock,
            TmdbCardMetadataResolver tmdbCardMetadataResolver,
            ContentCardAssembler contentCardAssembler) {
        this.interestReader = interestReader;
        this.snapshotStore = snapshotStore;
        this.scheduleProvider = scheduleProvider;
        this.scheduleSynchronizer = scheduleSynchronizer;
        this.watchedContentReader = watchedContentReader;
        this.clock = clock;
        this.tmdbCardMetadataResolver = tmdbCardMetadataResolver;
        this.contentCardAssembler = contentCardAssembler;
    }

    CalendarServiceImpl(CalendarInterestReader interestReader, CalendarScheduleSnapshotStore snapshotStore,
            CalendarScheduleProvider scheduleProvider, CalendarScheduleSynchronizer scheduleSynchronizer,
            CalendarWatchedContentReader watchedContentReader, Clock clock,
            TmdbCardMetadataResolver tmdbCardMetadataResolver) {
        this(interestReader, snapshotStore, scheduleProvider, scheduleSynchronizer, watchedContentReader, clock,
                tmdbCardMetadataResolver, null);
    }

    CalendarServiceImpl(
            CalendarInterestReader interestReader,
            CalendarScheduleSnapshotStore snapshotStore,
            CalendarScheduleProvider scheduleProvider,
            CalendarScheduleSynchronizer scheduleSynchronizer,
            CalendarWatchedContentReader watchedContentReader,
            Clock clock) {
        this(interestReader, snapshotStore, scheduleProvider, scheduleSynchronizer, watchedContentReader, clock, null);
    }

    @Override
    public CalendarResponseDTO getMonth(UUID userId, YearMonth month) {
        CalendarReadResult read = readCalendar(userId);
        var monthly = eventAssembler.selectMonth(month, read.snapshots(), read.interest().preferredRegion(),
                read.interest().preferredLanguage(), read.completeness());
        List<CalendarEventDTO> events = eventAssembler.assemble(
                assemblyInput(read, month, monthly.snapshots(), monthly.completeness(),
                        readWatchedKeys(userId, monthly.snapshots())));
        events = enrichCards(events, read.interest());
        return new CalendarResponseDTO(
                month,
                read.interest().preferredRegion(),
                events,
                resolveFirstBackdropPath(events, read.interest().preferredLanguage()));
    }

    private String resolveFirstBackdropPath(List<CalendarEventDTO> events, String language) {
        if (events.isEmpty() || tmdbCardMetadataResolver == null) {
            return null;
        }
        if (contentCardAssembler != null) {
            return events.getFirst().card() == null ? null : events.getFirst().card().backdropPath();
        }

        ContentCoordinate coordinate = coordinateFor(events.get(0).content());
        if (coordinate == null) {
            return null;
        }

        TmdbLookupResult<TmdbCardMetadata> lookup = tmdbCardMetadataResolver.resolve(coordinate, language);
        if (lookup instanceof TmdbLookupResult.Found<TmdbCardMetadata> found) {
            return TmdbImagePathBuilder.backdropPath(found.value().backdropPath());
        }
        return null;
    }

    private ContentCoordinate coordinateFor(CalendarEventContentDTO content) {
        if (content instanceof MovieCalendarContentDTO movie) {
            return isBlank(movie.tmdbId())
                    ? null
                    : new ContentCoordinate(ContentType.MOVIE, movie.tmdbId(), null, null, null);
        }
        if (content == null) {
            return null;
        }

        String seriesTmdbId = switch (content) {
            case EpisodeCalendarContentDTO episode -> episode.seriesTmdbId();
            case SeasonCalendarContentDTO season -> season.seriesTmdbId();
            case SeriesCalendarContentDTO series -> series.seriesTmdbId();
            default -> null;
        };
        return isBlank(seriesTmdbId)
                ? null
                : new ContentCoordinate(ContentType.SERIES, seriesTmdbId, null, null, null);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private List<CalendarEventDTO> enrichCards(List<CalendarEventDTO> events, CalendarInterest interest) {
        if (events.isEmpty() || contentCardAssembler == null) {
            return events;
        }
        List<ContentCardSpec> specs = events.stream().map(event -> coordinateFor(event.content()))
                .filter(java.util.Objects::nonNull).distinct()
                .map(coordinate -> new ContentCardSpec(coordinate, null, null, null, null)).toList();
        Map<ContentCoordinate, ContentCardDTO> cards = contentCardAssembler.assemble(specs,
                new ContentCardContext(interest.preferredLanguage(), interest.preferredRegion(), null, null),
                Set.of(ContentCardFieldSet.BASIC_METADATA));
        return events.stream().map(event -> event.withCard(eventCard(event, cards))).toList();
    }

    private ContentCardDTO eventCard(CalendarEventDTO event, Map<ContentCoordinate, ContentCardDTO> cards) {
        ContentCoordinate coordinate = coordinateFor(event.content());
        ContentCardDTO card = coordinate == null ? null : cards.get(coordinate);
        String backdrop = card == null ? null : card.backdropPath();
        return switch (event.content()) {
            case MovieCalendarContentDTO movie -> card;
            case SeriesCalendarContentDTO series -> card;
            case SeasonCalendarContentDTO season -> new ContentCardDTO(null, ContentType.SEASON, null,
                    season.seriesTmdbId(), season.seasonNumber(), null, season.title(), season.posterPath(), backdrop,
                    null, event.date(), null, null, null, null, null, season.episodeCount(), null, null, null,
                    ContentPreviewStatus.PARTIAL);
            case EpisodeCalendarContentDTO episode -> new ContentCardDTO(null, ContentType.EPISODE, null,
                    episode.seriesTmdbId(), episode.seasonNumber(), episode.episodeNumber(), episode.title(),
                    episode.posterPath(), backdrop, null, event.date(), null, null, null, null, null, null,
                    null, null, null, ContentPreviewStatus.PARTIAL, episode.stillPath());
        };
    }

    @Override
    public List<CalendarEventDTO> getUpcoming(UUID userId, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        CalendarReadResult read = readCalendar(userId);
        LocalDate today = LocalDate.now(clock.withZone(ZoneId.systemDefault()));
        var upcoming = eventAssembler.selectUpcoming(today, read.snapshots(), read.interest().preferredRegion(),
                read.interest().preferredLanguage(), read.completeness());
        return enrichCards(eventAssembler.assembleUpcoming(
                assemblyInput(read, YearMonth.from(today), upcoming.snapshots(), upcoming.completeness(),
                        readWatchedKeys(userId, upcoming.snapshots())),
                today, limit), read.interest());
    }

    private CalendarReadResult readCalendar(UUID userId) {
        CalendarInterest interest = interestReader.read(userId);
        String region = interest.preferredRegion();
        String language = interest.preferredLanguage();
        Set<CalendarScheduleKey> activeKeys = interest.sourcesByKey().keySet();
        if (activeKeys.isEmpty()) {
            return new CalendarReadResult(interest, List.of(), Map.of(),
                    CalendarAssemblyInput.Completeness.empty());
        }

        CalendarScheduleReadModel readModel = snapshotStore.findForInterest(interest, region, language);
        Map<CalendarScheduleKey, CalendarScheduleLookup> requestLookups = new LinkedHashMap<>();
        Set<CalendarScheduleKey> omittedKeys = new LinkedHashSet<>();
        List<CalendarScheduleSnapshot> transientSnapshots = new ArrayList<>();
        boolean synchronizedRemoteSchedule = refreshSchedules(
                activeKeys,
                readModel.snapshots(),
                readModel.completeness(),
                transientSnapshots,
                region,
                language,
                requestLookups,
                omittedKeys,
                readModel.negativeSeriesKeys(),
                readModel.seriesDiscoveryCheckedAt());

        if (synchronizedRemoteSchedule) {
            readModel = snapshotStore.findForInterest(interest, region, language);
        }
        List<CalendarScheduleSnapshot> snapshots = mergeSnapshots(readModel.snapshots(), transientSnapshots).stream()
                .filter(snapshot -> !omittedKeys.contains(snapshotKey(snapshot)))
                .toList();
        Map<CalendarScheduleKey, Set<CalendarSource>> sources = new LinkedHashMap<>();
        interest.sourcesByKey().forEach((key, value) -> {
            if (!omittedKeys.contains(key)) {
                sources.put(key, value);
            }
        });
        CalendarAssemblyInput.Completeness completeness = filterUncertainCompleteness(
                readModel.completeness(), requestLookups);
        return new CalendarReadResult(
                interest,
                snapshots,
                sources,
                completeness);
    }

    private Set<WatchedCalendarKey> readWatchedKeys(UUID userId, List<CalendarScheduleSnapshot> snapshots) {
        Set<WatchedCalendarKey> requestedWatchedKeys = watchedKeysFor(snapshots);
        return requestedWatchedKeys.isEmpty() ? Set.of() : watchedContentReader.readWatchedKeys(userId, requestedWatchedKeys);
    }

    private CalendarAssemblyInput assemblyInput(
            CalendarReadResult read,
            YearMonth month,
            List<CalendarScheduleSnapshot> snapshots,
            CalendarAssemblyInput.Completeness completeness,
            Set<WatchedCalendarKey> watchedKeys) {
        return new CalendarAssemblyInput(
                month,
                clock,
                snapshots,
                read.sourcesByKey(),
                watchedKeys,
                read.interest().preferredRegion(),
                read.interest().preferredLanguage(),
                completeness);
    }

    private record CalendarReadResult(
            CalendarInterest interest,
            List<CalendarScheduleSnapshot> snapshots,
            Map<CalendarScheduleKey, Set<CalendarSource>> sourcesByKey,
            CalendarAssemblyInput.Completeness completeness) {
    }

    private boolean refreshSchedules(
            Set<CalendarScheduleKey> activeKeys,
            List<CalendarScheduleSnapshot> snapshots,
            CalendarAssemblyInput.Completeness completeness,
            List<CalendarScheduleSnapshot> transientSnapshots,
            String region,
            String language,
            Map<CalendarScheduleKey, CalendarScheduleLookup> requestLookups,
            Set<CalendarScheduleKey> omittedKeys,
            Set<CalendarScheduleKey> negativeSeriesKeys,
            Map<CalendarScheduleKey, LocalDateTime> seriesDiscoveryCheckedAt) {
        boolean synchronizedRemoteSchedule = false;
        Instant now = clock.instant();
        Map<CalendarScheduleKey, List<CalendarScheduleSnapshot>> snapshotsByKey = new LinkedHashMap<>();
        for (CalendarScheduleSnapshot snapshot : snapshots) {
            snapshotsByKey.computeIfAbsent(snapshotKey(snapshot), ignored -> new ArrayList<>()).add(snapshot);
        }
        for (CalendarScheduleKey key : activeKeys) {
            List<CalendarScheduleSnapshot> snapshotsForKey = snapshotsByKey.getOrDefault(key, List.of());
            if (!isMissingOrDue(key, snapshotsForKey, completeness, negativeSeriesKeys,
                    seriesDiscoveryCheckedAt, now)) {
                continue;
            }
            CalendarScheduleLookup lookup = requestLookups.computeIfAbsent(key, ignored -> load(key, region, language));
            if (lookup instanceof CalendarScheduleLookup.NotFound notFound) {
                if (key.type() == ContentType.SERIES && notFound.seasonNumber() != null) {
                    snapshotStore.invalidateSeason(key, notFound.seasonNumber(), now);
                } else {
                    snapshotStore.invalidate(key, now, key.type() == ContentType.SERIES);
                }
                omittedKeys.add(key);
                continue;
            }
            if (lookup instanceof CalendarScheduleLookup.Unavailable) {
                boolean hasUsableSnapshot = snapshotsForKey.stream()
                        .anyMatch(snapshot -> Boolean.TRUE.equals(snapshot.getPresentInLastTmdbSnapshot()));
                boolean hasCompleteSeriesSnapshot = key.type() != ContentType.SERIES
                        || completeness.completeSeriesKeys().contains(key);
                if (!hasUsableSnapshot || !hasCompleteSeriesSnapshot) {
                    throw new TmdbUnavailableException("TMDB is currently unavailable");
                }
                continue;
            }
            if (lookup instanceof CalendarScheduleLookup.Found found
                    && found.batch().origin() == TmdbLookupOrigin.REMOTE) {
                scheduleSynchronizer.synchronize(found.batch(), now);
                synchronizedRemoteSchedule = true;
                continue;
            }
            if (lookup instanceof CalendarScheduleLookup.Found found && snapshotsForKey.isEmpty()) {
                transientSnapshots.addAll(inMemorySnapshots(found.batch()));
                continue;
            }
            if (lookup instanceof CalendarScheduleLookup.FoundSeries foundSeries) {
                foundSeries.schedule().seasons().stream()
                        .filter(season -> season.origin() == TmdbLookupOrigin.CACHE)
                        .forEach(season -> transientSnapshots.addAll(inMemorySnapshots(new CalendarScheduleBatch(
                                foundSeries.schedule().key(), season.origin(), now, null, season.schedule()))));
                if (foundSeries.schedule().hasRemoteResults()) {
                    scheduleSynchronizer.synchronizeSeries(foundSeries.schedule(), now);
                    synchronizedRemoteSchedule = true;
                }
            }
        }
        return synchronizedRemoteSchedule;
    }

    private List<CalendarScheduleSnapshot> mergeSnapshots(
            Collection<CalendarScheduleSnapshot> refreshed,
            Collection<CalendarScheduleSnapshot> requestSnapshots) {
        Map<String, CalendarScheduleSnapshot> snapshotsByIdentity = new LinkedHashMap<>();
        refreshed.forEach(snapshot -> snapshotsByIdentity.put(snapshotIdentity(snapshot), snapshot));
        requestSnapshots.forEach(snapshot -> snapshotsByIdentity.putIfAbsent(snapshotIdentity(snapshot), snapshot));
        return List.copyOf(snapshotsByIdentity.values());
    }

    private CalendarAssemblyInput.Completeness filterUncertainCompleteness(
            CalendarAssemblyInput.Completeness completeness,
            Map<CalendarScheduleKey, CalendarScheduleLookup> requestLookups) {
        Set<String> uncertainSeriesIds = requestLookups.values().stream()
                .filter(CalendarScheduleLookup.FoundSeries.class::isInstance)
                .map(CalendarScheduleLookup.FoundSeries.class::cast)
                .filter(found -> found.schedule().seasons().stream()
                        .anyMatch(season -> season.origin() == TmdbLookupOrigin.CACHE))
                .map(found -> found.schedule().key().tmdbId())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        if (uncertainSeriesIds.isEmpty()) {
            return completeness;
        }
        return new CalendarAssemblyInput.Completeness(
                completeness.completeSeasonKeys().stream()
                        .filter(key -> !uncertainSeriesIds.contains(key.seriesTmdbId()))
                        .collect(java.util.stream.Collectors.toUnmodifiableSet()),
                completeness.completeSeriesKeys().stream()
                        .filter(key -> !uncertainSeriesIds.contains(key.tmdbId()))
                        .collect(java.util.stream.Collectors.toUnmodifiableSet()));
    }

    private String snapshotIdentity(CalendarScheduleSnapshot snapshot) {
        if (snapshot.getEventType() == CalendarScheduleSnapshot.EventType.MOVIE) {
            return "MOVIE|" + snapshot.getTmdbId() + "|" + snapshot.getRegion() + "|" + snapshot.getLanguage();
        }
        return "EPISODE|" + snapshot.getSeriesTmdbId() + "|" + snapshot.getSeasonNumber() + "|"
                + snapshot.getEpisodeNumber() + "|" + snapshot.getRegion() + "|" + snapshot.getLanguage();
    }

    private List<CalendarScheduleSnapshot> inMemorySnapshots(CalendarScheduleBatch batch) {
        if (batch.movie() != null) {
            var movie = batch.movie();
            return List.of(CalendarScheduleSnapshot.builder()
                    .eventType(CalendarScheduleSnapshot.EventType.MOVIE)
                    .tmdbId(movie.tmdbId()).region(movie.region()).language(movie.language())
                    .releaseDate(movie.releaseDate()).releaseTime(movie.releaseTime()).title(movie.title())
                    .network(movie.network()).posterPath(movie.posterPath())
                    .lastCheckedAt(LocalDateTime.ofInstant(batch.loadedAt(), ZoneOffset.UTC))
                    .nextCheckAt(LocalDateTime.MAX).presentInLastTmdbSnapshot(true).build());
        }
        CalendarSeasonSchedule season = batch.season();
        return season.episodes().stream().filter(episode -> episode.episodeNumber() != null && episode.episodeNumber() > 0)
                .map(episode -> CalendarScheduleSnapshot.builder()
                        .eventType(CalendarScheduleSnapshot.EventType.EPISODE)
                        .seriesTmdbId(season.seriesTmdbId()).seasonNumber(season.seasonNumber())
                        .episodeNumber(episode.episodeNumber()).region(season.region()).language(season.language())
                        .releaseDate(episode.releaseDate()).releaseTime(episode.releaseTime()).title(episode.title())
                        .seriesTitle(season.seriesTitle()).network(season.network())
                        .posterPath(season.posterPath()).stillPath(episode.stillPath())
                        .lastCheckedAt(LocalDateTime.ofInstant(batch.loadedAt(), ZoneOffset.UTC))
                        .nextCheckAt(LocalDateTime.MAX).presentInLastTmdbSnapshot(true).build())
                .toList();
    }

    private CalendarScheduleLookup load(CalendarScheduleKey key, String region, String language) {
        return key.type() == ContentType.MOVIE
                ? scheduleProvider.loadMovie(key.tmdbId(), region, language)
                : scheduleProvider.loadSeries(key.tmdbId(), region, language);
    }

    private boolean isMissingOrDue(
            CalendarScheduleKey key,
            List<CalendarScheduleSnapshot> snapshots,
            CalendarAssemblyInput.Completeness completeness,
            Set<CalendarScheduleKey> negativeSeriesKeys,
            Map<CalendarScheduleKey, LocalDateTime> seriesDiscoveryCheckedAt,
            Instant now) {
        if (key.type() == ContentType.SERIES) {
            if (seriesDiscoveryCheckedAt.containsKey(key)
                    && CalendarScheduleCadence.isSeriesDiscoveryDue(seriesDiscoveryCheckedAt.get(key), now)) {
                return true;
            }
            if (negativeSeriesKeys.contains(key)) {
                return false;
            }
            if (!completeness.completeSeriesKeys().contains(key)) {
                return true;
            }
            return snapshots.stream().anyMatch(snapshot -> snapshot.getNextCheckAt()
                    .isBefore(LocalDateTime.ofInstant(now, ZoneOffset.UTC))
                    || snapshot.getNextCheckAt().isEqual(LocalDateTime.ofInstant(now, ZoneOffset.UTC)));
        }
        return snapshots.isEmpty() || snapshots.stream().anyMatch(snapshot -> snapshot.getNextCheckAt()
                .isBefore(LocalDateTime.ofInstant(now, ZoneOffset.UTC))
                || snapshot.getNextCheckAt().isEqual(LocalDateTime.ofInstant(now, ZoneOffset.UTC)));
    }

    private CalendarScheduleKey snapshotKey(CalendarScheduleSnapshot snapshot) {
        ContentType type = snapshot.getEventType() == CalendarScheduleSnapshot.EventType.MOVIE
                ? ContentType.MOVIE : ContentType.SERIES;
        return new CalendarScheduleKey(
                type,
                type == ContentType.MOVIE ? snapshot.getTmdbId() : snapshot.getSeriesTmdbId(),
                snapshot.getLanguage(),
                snapshot.getRegion());
    }

    private Set<WatchedCalendarKey> watchedKeysFor(Collection<CalendarScheduleSnapshot> snapshots) {
        Set<WatchedCalendarKey> keys = new LinkedHashSet<>();
        for (CalendarScheduleSnapshot snapshot : snapshots) {
            if (snapshot.getEventType() == CalendarScheduleSnapshot.EventType.MOVIE) {
                keys.add(WatchedCalendarKey.movie(snapshot.getTmdbId()));
            } else {
                keys.add(WatchedCalendarKey.episode(
                        snapshot.getSeriesTmdbId(), snapshot.getSeasonNumber(), snapshot.getEpisodeNumber()));
            }
        }
        return Set.copyOf(keys);
    }
}
