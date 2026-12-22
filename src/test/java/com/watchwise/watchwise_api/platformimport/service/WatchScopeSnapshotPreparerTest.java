package com.watchwise.watchwise_api.platformimport.service;

import com.watchwise.watchwise_api.calendar.entity.CalendarScheduleCompleteness;
import com.watchwise.watchwise_api.calendar.repository.CalendarScheduleCompletenessRepository;
import com.watchwise.watchwise_api.calendar.service.CalendarEpisodeSchedule;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleBatch;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleKey;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleLookup;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleProvider;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleSynchronizer;
import com.watchwise.watchwise_api.calendar.service.CalendarSeasonSchedule;
import com.watchwise.watchwise_api.calendar.service.CalendarSeriesSchedule;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupOrigin;
import com.watchwise.watchwise_api.content.dto.MediaReference;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.diarycompletion.service.impl.CalendarCompletionScopeLoader;
import com.watchwise.watchwise_api.diarycompletion.service.CompletionScopeLoader;
import com.watchwise.watchwise_api.diarycompletion.model.CompletionScope;
import com.watchwise.watchwise_api.diarycompletion.model.EpisodeCoordinate;
import com.watchwise.watchwise_api.diarycompletion.model.VersionedCompletionScope;
import com.watchwise.watchwise_api.platformimport.entity.ImportItem;
import com.watchwise.watchwise_api.platformimport.model.ImportRecordKind;
import com.watchwise.watchwise_api.platformimport.model.ImportTarget;
import com.watchwise.watchwise_api.platformimport.service.impl.WatchScopeSnapshotPreparer;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WatchScopeSnapshotPreparerTest {

    private static final String SERIES_ID = "123";
    private static final String REGION = "US";
    private static final String LANGUAGE = "en-US";
    private static final Instant NOW = Instant.parse("2026-10-22T12:00:00Z");
    private static final LocalDate RELEASE_DATE = LocalDate.of(2026, 10, 1);

    @Mock private CalendarScheduleProvider schedules;
    @Mock private CalendarScheduleCompletenessRepository completenessRepository;
    @Mock private UserRepository userRepository;
    @Mock private CalendarScheduleSynchronizer synchronizer;

    @ParameterizedTest(name = "[prepare] Should Verify An Uncertified {0} Scope - When Fresh Lookup Available Is {1}")
    @CsvSource({"SERIES, true", "SEASON, true", "SERIES, false", "SEASON, false"})
    void shouldConfirmCachedScopeOnlyWhenFreshLookupIsComplete(ContentType type, boolean freshAvailable) {
        UUID ownerId = UUID.randomUUID();
        when(userRepository.findById(ownerId)).thenReturn(Optional.of(User.builder()
                .id(ownerId).preferredRegion(REGION).preferredLanguage(LANGUAGE).build()));
        ObjectMapper mapper = new ObjectMapper();
        WatchScopeSnapshotPreparer preparer = new WatchScopeSnapshotPreparer(
                new CalendarCompletionScopeLoader(schedules), schedules, completenessRepository,
                userRepository, mapper, Clock.fixed(NOW, ZoneOffset.UTC), synchronizer);
        MediaReference target = type == ContentType.SERIES
                ? MediaReference.series(SERIES_ID) : MediaReference.season(SERIES_ID, 1);
        ImportItem item = ImportItem.builder().id(UUID.randomUUID())
                .normalizedKind(ImportRecordKind.CURRENT_RATING).outcome("MATCHED").payloadJson("{}")
                .resolvedTargetJson(mapper.writeValueAsString(new ImportTarget.ContentTarget(target))).build();
        CalendarScheduleKey key = new CalendarScheduleKey(ContentType.SERIES, SERIES_ID, LANGUAGE, REGION);
        CalendarSeasonSchedule season = new CalendarSeasonSchedule(SERIES_ID, 1, REGION, LANGUAGE,
                "Series", null, null, List.of(new CalendarEpisodeSchedule(
                        1, "Pilot", RELEASE_DATE, null, null, null)));
        if (type == ContentType.SERIES) {
            when(schedules.loadSeries(SERIES_ID, REGION, LANGUAGE))
                    .thenReturn(seriesLookup(key, season, TmdbLookupOrigin.CACHE));
            when(schedules.loadSeriesFresh(SERIES_ID, REGION, LANGUAGE))
                    .thenReturn(freshAvailable ? seriesLookup(key, season, TmdbLookupOrigin.REMOTE)
                            : new CalendarScheduleLookup.Unavailable());
        } else {
            when(schedules.loadSeason(SERIES_ID, 1, REGION, LANGUAGE))
                    .thenReturn(new CalendarScheduleLookup.Found(
                            CalendarScheduleBatch.season(key, TmdbLookupOrigin.CACHE, season, 1)));
            when(schedules.loadSeasonFresh(SERIES_ID, 1, REGION, LANGUAGE))
                    .thenReturn(freshAvailable ? new CalendarScheduleLookup.Found(
                            CalendarScheduleBatch.season(key, TmdbLookupOrigin.REMOTE, season, 1))
                            : new CalendarScheduleLookup.Unavailable());
        }
        Map<MediaReference, WatchScopeSnapshotPreparer.LoadedScope> cache = new HashMap<>();

        var snapshot = mapper.readTree(preparer.prepare(ownerId, item, cache).payloadJson())
                .path("resolution").path("watchScopeSnapshot");
        assertThat(snapshot.path("releaseComplete").asBoolean()).isEqualTo(freshAvailable);
        assertThat(snapshot.path("episodes").size()).isEqualTo(1);
        assertThat(snapshot.path("episodes").get(0).path("episodeNumber").asInt()).isEqualTo(1);
        preparer.prepare(ownerId, item, cache);

        if (type == ContentType.SERIES) verify(schedules).loadSeriesFresh(SERIES_ID, REGION, LANGUAGE);
        else verify(schedules).loadSeasonFresh(SERIES_ID, 1, REGION, LANGUAGE);
    }

    @Test
    @DisplayName("[prepareBatch] Should Stage The Updated Calendar Marker And Reuse Local Seasons - When A Remote Series Is Synchronized")
    void shouldStageTheUpdatedCalendarMarkerAndReuseLocalSeasonsWhenARemoteSeriesIsSynchronized() {
        UUID owner = UUID.randomUUID();
        when(userRepository.findById(owner)).thenReturn(Optional.of(User.builder().id(owner)
                .preferredRegion(REGION).preferredLanguage(LANGUAGE).build()));
        MediaReference series = MediaReference.series(SERIES_ID);
        MediaReference season = MediaReference.season(SERIES_ID, 1);
        CalendarScheduleKey key = new CalendarScheduleKey(ContentType.SERIES, SERIES_ID, LANGUAGE, REGION);
        CalendarSeasonSchedule seasonSchedule = new CalendarSeasonSchedule(SERIES_ID, 1, REGION, LANGUAGE,
                "Series", null, null, List.of(new CalendarEpisodeSchedule(1, "Pilot", RELEASE_DATE, null, null, null)));
        var fresh = seriesLookup(key, seasonSchedule, TmdbLookupOrigin.REMOTE);
        var loader = mock(CompletionScopeLoader.class);
        when(loader.load(series, REGION, LANGUAGE, NOW)).thenReturn(scope(series, "remote-series", false));
        when(loader.loadPreparedSeries(series, REGION, LANGUAGE, NOW, fresh.schedule()))
                .thenReturn(scope(series, "remote-series", true));
        when(loader.loadPersisted(season, REGION, LANGUAGE, NOW)).thenReturn(Optional.of(scope(season, "7", true)));
        when(schedules.loadSeriesFresh(SERIES_ID, REGION, LANGUAGE)).thenReturn(fresh);
        when(completenessRepository.findSeasonIdentity(SERIES_ID, 1, REGION, LANGUAGE))
                .thenReturn(Optional.of(marker(7L)));
        when(completenessRepository.findSeriesIdentity(SERIES_ID, REGION, LANGUAGE))
                .thenReturn(Optional.of(marker(4L)), Optional.of(marker(5L)));

        ObjectMapper mapper = new ObjectMapper();
        var preparer = new WatchScopeSnapshotPreparer(loader, schedules, completenessRepository,
                userRepository, mapper, Clock.fixed(NOW, ZoneOffset.UTC), synchronizer);
        List<WatchScopeSnapshotPreparer.Prepared> prepared = preparer.prepareBatch(owner,
                List.of(item(mapper, season), item(mapper, series), item(mapper, series)), new HashMap<>());

        assertThat(prepared).hasSize(3);
        assertThat(mapper.readTree(prepared.get(1).payloadJson()).at("/resolution/watchScopeSnapshot/localCalendarScopeVersion")
                .asLong()).isEqualTo(5L);
        assertThat(mapper.readTree(prepared.getFirst().payloadJson()).at("/resolution/watchScopeSnapshot/scheduleVersion")
                .asText()).isEqualTo("7");
        verify(userRepository).findById(owner);
        verify(schedules).loadSeriesFresh(SERIES_ID, REGION, LANGUAGE);
        verify(synchronizer).synchronizeSeries(fresh.schedule(), NOW);
        verify(schedules, never()).loadSeasonFresh(anyString(), anyInt(), anyString(), anyString());
        verify(loader, never()).load(season, REGION, LANGUAGE, NOW);
    }

    @ParameterizedTest(name = "[prepareBatch] Should Skip Calendar Synchronization - When Origin Is {0} And Coverage Is Complete {1}")
    @CsvSource({"CACHE,true", "REMOTE,false"})
    void shouldSkipCalendarSynchronizationWhenScopeIsCachedOrIncomplete(TmdbLookupOrigin origin, boolean complete) {
        UUID owner = UUID.randomUUID();
        when(userRepository.findById(owner)).thenReturn(Optional.of(User.builder().id(owner)
                .preferredRegion(REGION).preferredLanguage(LANGUAGE).build()));
        MediaReference target = MediaReference.series(SERIES_ID);
        CalendarScheduleKey key = new CalendarScheduleKey(ContentType.SERIES, SERIES_ID, LANGUAGE, REGION);
        var fresh = seriesLookup(key, new CalendarSeasonSchedule(SERIES_ID, 1, REGION, LANGUAGE,
                "Series", null, null, List.of(new CalendarEpisodeSchedule(1, "Pilot", RELEASE_DATE, null, null, null))), origin);
        var loader = mock(CompletionScopeLoader.class);
        when(loader.load(target, REGION, LANGUAGE, NOW)).thenReturn(scope(target, "initial", false));
        when(loader.loadPreparedSeries(target, REGION, LANGUAGE, NOW, fresh.schedule()))
                .thenReturn(scope(target, "queried", complete));
        when(schedules.loadSeriesFresh(SERIES_ID, REGION, LANGUAGE)).thenReturn(fresh);

        ObjectMapper mapper = new ObjectMapper();
        var preparer = new WatchScopeSnapshotPreparer(loader, schedules, completenessRepository,
                userRepository, mapper, Clock.fixed(NOW, ZoneOffset.UTC), synchronizer);
        preparer.prepareBatch(owner, List.of(item(mapper, target)), new HashMap<>());

        verifyNoInteractions(synchronizer);
    }

    private ImportItem item(ObjectMapper mapper, MediaReference target) {
        return ImportItem.builder().id(UUID.randomUUID()).normalizedKind(ImportRecordKind.CURRENT_RATING)
                .outcome("MATCHED").payloadJson("{}")
                .resolvedTargetJson(mapper.writeValueAsString(new ImportTarget.ContentTarget(target))).build();
    }

    private VersionedCompletionScope scope(MediaReference target, String version, boolean complete) {
        return new VersionedCompletionScope(new CompletionScope(target, java.util.Set.of(new EpisodeCoordinate(1, 1)),
                complete), version, NOW.plusSeconds(3600));
    }

    private CalendarScheduleCompleteness marker(long version) {
        return CalendarScheduleCompleteness.builder().scopeVersion(version).complete(false).build();
    }

    private CalendarScheduleLookup.FoundSeries seriesLookup(
            CalendarScheduleKey key, CalendarSeasonSchedule season, TmdbLookupOrigin origin) {
        return new CalendarScheduleLookup.FoundSeries(new CalendarSeriesSchedule(
                key, List.of(new CalendarSeriesSchedule.Season(season, 1, origin)),
                Map.of(1, 1), 1, origin == TmdbLookupOrigin.REMOTE));
    }
}
