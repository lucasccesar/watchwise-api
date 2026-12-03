package com.watchwise.watchwise_api.calendar.service.impl;

import com.watchwise.watchwise_api.calendar.dto.CalendarEventContentDTO;
import com.watchwise.watchwise_api.calendar.dto.CalendarEventDTO;
import com.watchwise.watchwise_api.calendar.dto.CalendarEventType;
import com.watchwise.watchwise_api.calendar.dto.CalendarReleaseContext;
import com.watchwise.watchwise_api.calendar.dto.CalendarSource;
import com.watchwise.watchwise_api.calendar.dto.EpisodeCalendarContentDTO;
import com.watchwise.watchwise_api.calendar.dto.MovieCalendarContentDTO;
import com.watchwise.watchwise_api.calendar.dto.SeasonCalendarContentDTO;
import com.watchwise.watchwise_api.calendar.dto.SeriesCalendarContentDTO;
import com.watchwise.watchwise_api.calendar.entity.CalendarScheduleSnapshot;
import com.watchwise.watchwise_api.calendar.service.CalendarAssemblyInput;
import com.watchwise.watchwise_api.calendar.service.CalendarAssemblyInput.CompleteSeasonKey;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleKey;
import com.watchwise.watchwise_api.calendar.service.WatchedCalendarKey;
import com.watchwise.watchwise_api.content.dto.ReleaseStatus;
import com.watchwise.watchwise_api.content.dto.WatchStatus;
import com.watchwise.watchwise_api.content.entity.ContentType;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public class CalendarEventAssembler {

    private static final Comparator<AssembledEvent> EVENT_ORDER = Comparator
            .comparing(AssembledEvent::date)
            .thenComparingInt(event -> eventTypeRank(event.eventType()))
            .thenComparing(AssembledEvent::externalId)
            .thenComparingInt(AssembledEvent::seasonNumber)
            .thenComparingInt(AssembledEvent::episodeNumber);

    SelectedSchedule selectMonth(
            YearMonth month,
            List<CalendarScheduleSnapshot> snapshots,
            String region,
            String language,
            CalendarAssemblyInput.Completeness completeness) {
        return selectSchedule(snapshots, region, language, completeness,
                date -> date.getYear() == month.getYear() && date.getMonth() == month.getMonth());
    }

    SelectedSchedule selectUpcoming(
            LocalDate fromInclusive,
            List<CalendarScheduleSnapshot> snapshots,
            String region,
            String language,
            CalendarAssemblyInput.Completeness completeness) {
        return selectSchedule(snapshots, region, language, completeness, date -> !date.isBefore(fromInclusive));
    }

    private SelectedSchedule selectSchedule(
            List<CalendarScheduleSnapshot> snapshots,
            String region,
            String language,
            CalendarAssemblyInput.Completeness completeness,
            Predicate<LocalDate> includeDate) {
        var completeSeries = new HashSet<>(completeness.completeSeriesKeys());
        var completeSeasons = new HashSet<>(completeness.completeSeasonKeys());
        var selectedSnapshots = new ArrayList<CalendarScheduleSnapshot>();
        for (CalendarScheduleSnapshot snapshot : snapshots) {
            if (!hasValidCoordinates(snapshot) || !hasLocale(snapshot, region, language)) {
                continue;
            }
            LocalDate date = snapshot.getReleaseDate();
            if (date != null && includeDate.test(date)) {
                selectedSnapshots.add(snapshot);
            } else if (snapshot.getEventType() == CalendarScheduleSnapshot.EventType.EPISODE) {
                String seriesId = snapshot.getSeriesTmdbId();
                completeSeries.remove(new CalendarScheduleKey(ContentType.SERIES, seriesId, language, region));
                completeSeasons.remove(new CompleteSeasonKey(seriesId, snapshot.getSeasonNumber()));
            }
        }
        return new SelectedSchedule(selectedSnapshots,
                new CalendarAssemblyInput.Completeness(completeSeasons, completeSeries));
    }

    record SelectedSchedule(
            List<CalendarScheduleSnapshot> snapshots,
            CalendarAssemblyInput.Completeness completeness) {
    }

    public List<CalendarEventDTO> assemble(CalendarAssemblyInput input) {
        return assembleEvents(input).stream()
                .filter(event -> input.month().equals(java.time.YearMonth.from(event.date())))
                .map(AssembledEvent::event)
                .toList();
    }

    public List<CalendarEventDTO> assembleUpcoming(
            CalendarAssemblyInput input, LocalDate fromInclusive, int limit) {
        Objects.requireNonNull(fromInclusive, "fromInclusive is required");
        if (limit <= 0) {
            return List.of();
        }
        return assembleEvents(input).stream()
                .filter(event -> !event.date().isBefore(fromInclusive))
                .limit(limit)
                .map(AssembledEvent::event)
                .toList();
    }

    private List<AssembledEvent> assembleEvents(CalendarAssemblyInput input) {
        Objects.requireNonNull(input, "input is required");

        List<CalendarScheduleSnapshot> validSnapshots = input.snapshots().stream()
                .filter(this::hasValidCoordinates)
                .filter(snapshot -> hasLocale(snapshot, input.region(), input.preferredLanguage()))
                .toList();
        List<AssembledEvent> events = new ArrayList<>();

        addMovieEvents(validSnapshots, input, events);
        addEpisodeEvents(validSnapshots, input, events);

        return events.stream()
                .sorted(EVENT_ORDER)
                .toList();
    }

    private void addMovieEvents(
            List<CalendarScheduleSnapshot> snapshots,
            CalendarAssemblyInput input,
            List<AssembledEvent> events) {
        snapshots.stream()
                .filter(snapshot -> snapshot.getEventType() == CalendarScheduleSnapshot.EventType.MOVIE)
                .filter(snapshot -> snapshot.getReleaseDate() != null)
                .forEach(snapshot -> {
                    String tmdbId = snapshot.getTmdbId();
                    boolean watched = input.watchedKeys().contains(WatchedCalendarKey.movie(tmdbId));
                    events.add(event(
                            snapshot.getReleaseDate(),
                            CalendarEventType.MOVIE,
                            releaseStatus(snapshot.getReleaseDate(), input),
                            watched ? WatchStatus.WATCHED : WatchStatus.UNWATCHED,
                            sourcesForMovie(tmdbId, input),
                            new MovieCalendarContentDTO(tmdbId, snapshot.getTitle(), snapshot.getPosterPath()),
                            releaseContext(snapshot),
                            tmdbId,
                            0,
                            0));
                });
    }

    private void addEpisodeEvents(
            List<CalendarScheduleSnapshot> snapshots,
            CalendarAssemblyInput input,
            List<AssembledEvent> events) {
        Map<String, List<CalendarScheduleSnapshot>> episodesBySeries = snapshots.stream()
                .filter(snapshot -> snapshot.getEventType() == CalendarScheduleSnapshot.EventType.EPISODE)
                .collect(Collectors.groupingBy(CalendarScheduleSnapshot::getSeriesTmdbId));

        episodesBySeries.values().forEach(seriesEpisodes -> addSeriesEvents(seriesEpisodes, input, events));
    }

    private void addSeriesEvents(
            List<CalendarScheduleSnapshot> seriesEpisodes,
            CalendarAssemblyInput input,
            List<AssembledEvent> events) {
        if (isCompleteSeriesWithOneDate(seriesEpisodes, input)) {
            CalendarScheduleSnapshot representative = representative(seriesEpisodes);
            events.add(event(
                    representative.getReleaseDate(),
                    CalendarEventType.SERIES,
                    releaseStatus(representative.getReleaseDate(), input),
                    groupedWatchStatus(seriesEpisodes, input.watchedKeys()),
                    sourcesForSeries(representative.getSeriesTmdbId(), input),
                    new SeriesCalendarContentDTO(
                            representative.getSeriesTmdbId(),
                            seriesEpisodes.size(),
                            representative.getSeriesTitle(),
                            representative.getPosterPath()),
                    releaseContext(seriesEpisodes),
                    representative.getSeriesTmdbId(),
                    0,
                    0));
            return;
        }

        Map<Integer, List<CalendarScheduleSnapshot>> episodesBySeason = seriesEpisodes.stream()
                .collect(Collectors.groupingBy(CalendarScheduleSnapshot::getSeasonNumber));
        episodesBySeason.values().forEach(seasonEpisodes -> addSeasonEvents(seasonEpisodes, input, events));
    }

    private void addSeasonEvents(
            List<CalendarScheduleSnapshot> seasonEpisodes,
            CalendarAssemblyInput input,
            List<AssembledEvent> events) {
        if (isCompleteSeasonWithOneDate(seasonEpisodes, input)) {
            CalendarScheduleSnapshot representative = representative(seasonEpisodes);
            events.add(event(
                    representative.getReleaseDate(),
                    CalendarEventType.SEASON,
                    releaseStatus(representative.getReleaseDate(), input),
                    groupedWatchStatus(seasonEpisodes, input.watchedKeys()),
                    sourcesForSeries(representative.getSeriesTmdbId(), input),
                    new SeasonCalendarContentDTO(
                            representative.getSeriesTmdbId(),
                            representative.getSeasonNumber(),
                            seasonEpisodes.size(),
                            representative.getSeriesTitle(),
                            representative.getPosterPath()),
                    releaseContext(seasonEpisodes),
                    representative.getSeriesTmdbId(),
                    representative.getSeasonNumber(),
                    0));
            return;
        }

        seasonEpisodes.stream()
                .filter(snapshot -> snapshot.getReleaseDate() != null)
                .forEach(snapshot -> events.add(episodeEvent(snapshot, input)));
    }

    private AssembledEvent episodeEvent(CalendarScheduleSnapshot snapshot, CalendarAssemblyInput input) {
        boolean watched = input.watchedKeys().contains(WatchedCalendarKey.episode(
                snapshot.getSeriesTmdbId(), snapshot.getSeasonNumber(), snapshot.getEpisodeNumber()));
        return event(
                snapshot.getReleaseDate(),
                CalendarEventType.EPISODE,
                releaseStatus(snapshot.getReleaseDate(), input),
                watched ? WatchStatus.WATCHED : WatchStatus.UNWATCHED,
                sourcesForSeries(snapshot.getSeriesTmdbId(), input),
                new EpisodeCalendarContentDTO(
                        snapshot.getSeriesTmdbId(),
                        snapshot.getSeasonNumber(),
                        snapshot.getEpisodeNumber(),
                        snapshot.getTitle(),
                        snapshot.getSeriesTitle(),
                        snapshot.getPosterPath(),
                        snapshot.getStillPath()),
                releaseContext(snapshot),
                snapshot.getSeriesTmdbId(),
                snapshot.getSeasonNumber(),
                snapshot.getEpisodeNumber());
    }

    private boolean hasValidCoordinates(CalendarScheduleSnapshot snapshot) {
        if (snapshot == null
                || !Boolean.TRUE.equals(snapshot.getPresentInLastTmdbSnapshot())) {
            return false;
        }
        if (snapshot.getEventType() == CalendarScheduleSnapshot.EventType.MOVIE) {
            return !isBlank(snapshot.getTmdbId());
        }
        return snapshot.getEventType() == CalendarScheduleSnapshot.EventType.EPISODE
                && !isBlank(snapshot.getSeriesTmdbId())
                && snapshot.getSeasonNumber() != null
                && snapshot.getSeasonNumber() > 0
                && snapshot.getEpisodeNumber() != null
                && snapshot.getEpisodeNumber() > 0;
    }

    private boolean hasLocale(CalendarScheduleSnapshot snapshot, String region, String language) {
        return region.equals(snapshot.getRegion()) && language.equals(snapshot.getLanguage());
    }

    private boolean isCompleteSeasonWithOneDate(
            List<CalendarScheduleSnapshot> episodes, CalendarAssemblyInput input) {
        CalendarScheduleSnapshot representative = representative(episodes);
        return input.completeness().completeSeasonKeys().contains(
                new CompleteSeasonKey(representative.getSeriesTmdbId(), representative.getSeasonNumber()))
                && hasOneReleaseDate(episodes);
    }

    private boolean isCompleteSeriesWithOneDate(
            List<CalendarScheduleSnapshot> episodes, CalendarAssemblyInput input) {
        CalendarScheduleSnapshot representative = representative(episodes);
        return input.completeness().completeSeriesKeys().contains(new CalendarScheduleKey(
                ContentType.SERIES,
                representative.getSeriesTmdbId(),
                input.preferredLanguage(),
                input.region()))
                && hasOneReleaseDate(episodes);
    }

    private boolean hasOneReleaseDate(List<CalendarScheduleSnapshot> episodes) {
        return !episodes.isEmpty()
                && episodes.stream().map(CalendarScheduleSnapshot::getReleaseDate).noneMatch(Objects::isNull)
                && episodes.stream()
                        .map(CalendarScheduleSnapshot::getReleaseDate)
                        .distinct()
                        .limit(2)
                        .count() == 1;
    }

    private CalendarScheduleSnapshot representative(List<CalendarScheduleSnapshot> snapshots) {
        return snapshots.stream()
                .min(Comparator.comparing(CalendarScheduleSnapshot::getSeasonNumber)
                        .thenComparing(CalendarScheduleSnapshot::getEpisodeNumber))
                .orElseThrow();
    }

    private WatchStatus groupedWatchStatus(
            List<CalendarScheduleSnapshot> episodes, Set<WatchedCalendarKey> watchedKeys) {
        long watchedCount = episodes.stream()
                .filter(episode -> watchedKeys.contains(WatchedCalendarKey.episode(
                        episode.getSeriesTmdbId(), episode.getSeasonNumber(), episode.getEpisodeNumber())))
                .count();
        if (watchedCount == 0) {
            return WatchStatus.UNWATCHED;
        }
        return watchedCount == episodes.size() ? WatchStatus.WATCHED : WatchStatus.PARTIALLY_WATCHED;
    }

    private ReleaseStatus releaseStatus(LocalDate releaseDate, CalendarAssemblyInput input) {
        LocalDate domainToday = LocalDate.now(input.clock().withZone(ZoneId.systemDefault()));
        return releaseDate.isAfter(domainToday) ? ReleaseStatus.UPCOMING : ReleaseStatus.RELEASED;
    }

    private Set<CalendarSource> sourcesForMovie(String tmdbId, CalendarAssemblyInput input) {
        return mergeSources(input.sourcesByKey(),
                key -> key.type() == ContentType.MOVIE && tmdbId.equals(key.tmdbId()) && hasInputLocale(key, input));
    }

    private Set<CalendarSource> sourcesForSeries(String seriesTmdbId, CalendarAssemblyInput input) {
        return mergeSources(input.sourcesByKey(),
                key -> key.type() == ContentType.SERIES && seriesTmdbId.equals(key.tmdbId()) && hasInputLocale(key, input));
    }

    private boolean hasInputLocale(CalendarScheduleKey key, CalendarAssemblyInput input) {
        return input.region().equals(key.preferredRegion())
                && input.preferredLanguage().equals(key.preferredLanguage());
    }

    private Set<CalendarSource> mergeSources(
            Map<CalendarScheduleKey, Set<CalendarSource>> sourcesByKey,
            java.util.function.Predicate<CalendarScheduleKey> matchingKey) {
        EnumSet<CalendarSource> mergedSources = EnumSet.noneOf(CalendarSource.class);
        sourcesByKey.forEach((key, sources) -> {
            if (matchingKey.test(key)) {
                mergedSources.addAll(sources);
            }
        });
        return Set.copyOf(mergedSources);
    }

    private AssembledEvent event(
            LocalDate date,
            CalendarEventType eventType,
            ReleaseStatus releaseStatus,
            WatchStatus watchStatus,
            Set<CalendarSource> sources,
            CalendarEventContentDTO content,
            CalendarReleaseContext releaseContext,
            String externalId,
            int seasonNumber,
            int episodeNumber) {
        return new AssembledEvent(
                date,
                eventType,
                externalId,
                seasonNumber,
                episodeNumber,
                new CalendarEventDTO(date, eventType, releaseStatus, watchStatus, sources, content, releaseContext));
    }

    private CalendarReleaseContext releaseContext(CalendarScheduleSnapshot snapshot) {
        return new CalendarReleaseContext(snapshot.getReleaseTime(), normalizeNetwork(snapshot.getNetwork()));
    }

    private CalendarReleaseContext releaseContext(List<CalendarScheduleSnapshot> snapshots) {
        CalendarScheduleSnapshot first = snapshots.get(0);
        LocalTime releaseTime = snapshots.stream()
                .allMatch(snapshot -> Objects.equals(first.getReleaseTime(), snapshot.getReleaseTime()))
                ? first.getReleaseTime()
                : null;
        String firstNetwork = normalizeNetwork(first.getNetwork());
        String network = snapshots.stream()
                .map(snapshot -> normalizeNetwork(snapshot.getNetwork()))
                .allMatch(value -> Objects.equals(firstNetwork, value))
                ? firstNetwork
                : null;
        return new CalendarReleaseContext(releaseTime, network);
    }

    private String normalizeNetwork(String network) {
        return network == null || network.isBlank() ? null : network;
    }

    private static int eventTypeRank(CalendarEventType eventType) {
        return switch (eventType) {
            case MOVIE -> 0;
            case SERIES -> 1;
            case SEASON -> 2;
            case EPISODE -> 3;
        };
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private record AssembledEvent(
            LocalDate date,
            CalendarEventType eventType,
            String externalId,
            int seasonNumber,
            int episodeNumber,
            CalendarEventDTO event) {
    }
}
