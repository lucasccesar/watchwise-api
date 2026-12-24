package com.watchwise.watchwise_api.userlist.service.impl;

import com.watchwise.watchwise_api.common.cache.TestCacheFactory;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.common.tmdb.TmdbCacheConfig;
import com.watchwise.watchwise_api.content.dto.ContentProductionStatus;
import com.watchwise.watchwise_api.content.dto.ContentStateDTO;
import com.watchwise.watchwise_api.content.dto.ReleaseStatus;
import com.watchwise.watchwise_api.content.dto.WatchStatus;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.repository.ContentWatchProgressRepository;
import com.watchwise.watchwise_api.content.service.ContentCoordinate;
import com.watchwise.watchwise_api.content.service.ContentSchedule;
import com.watchwise.watchwise_api.content.service.ContentScheduleEpisode;
import com.watchwise.watchwise_api.content.service.ContentScheduleKey;
import com.watchwise.watchwise_api.content.service.ContentScheduleLookup;
import com.watchwise.watchwise_api.content.service.ContentScheduleReader;
import com.watchwise.watchwise_api.content.service.ContentStateResolver;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryRepository;
import com.watchwise.watchwise_api.diaryentry.repository.WatchedEpisodeCoordinate;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.userlist.entity.UserList;
import com.watchwise.watchwise_api.userlist.entity.UserListItem;
import com.watchwise.watchwise_api.userlist.service.UserListContentStateResult;
import com.watchwise.watchwise_api.userlist.service.UserListContentStateService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserListContentStateServiceImplTest {

    private static final String MOVIE_TMDB_ID = "550";
    private static final String SERIES_TMDB_ID = "1396";
    private static final int SEASON_NUMBER = 1;

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-23T00:00:00Z"), ZoneOffset.UTC);

    @Mock
    private UserRepository userRepository;

    @Mock
    private DiaryEntryRepository diaryEntryRepository;

    @Mock
    private ContentScheduleReader contentScheduleReader;

    @Mock
    private ContentStateResolver contentStateResolver;

    @Mock
    private Clock clock;

    private UserListContentStateService service;
    private UUID viewerId;
    private User viewer;

    @BeforeEach
    void setUp() {
        service = new UserListContentStateServiceImpl(
                userRepository, diaryEntryRepository, contentScheduleReader, contentStateResolver, clock);
        viewerId = UUID.randomUUID();
        viewer = User.builder()
                .id(viewerId)
                .username("lucas")
                .email("lucas@email.com")
                .password("hashed_password")
                .preferredRegion("BR")
                .preferredLanguage("pt-BR")
                .build();
    }

    @Test
    @DisplayName("[resolve] Should Preserve Special Episode Watch Evidence - When Season Has No Regular Schedule")
    void shouldReadSpecialSeasonAndEpisodeWithoutARegularSchedule() {
        service = new UserListContentStateServiceImpl(userRepository, diaryEntryRepository,
                contentScheduleReader, Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC));
        when(userRepository.findById(viewerId)).thenReturn(Optional.of(viewer));
        var episode = content(ContentType.EPISODE, null, SERIES_TMDB_ID, 0, 1);
        var season = content(ContentType.SEASON, null, SERIES_TMDB_ID, 0, null);
        when(diaryEntryRepository.findWatchedDirectContentIds(viewerId, Set.of(episode.getId())))
                .thenReturn(Set.of(episode.getId()));
        UserList seasons = list();
        UserList episodes = list();
        var seasonItem = contentItem(seasons, season, 1);
        var episodeItem = contentItem(episodes, episode, 1);

        var result = service.resolve(viewerId, List.of(seasonItem, episodeItem));

        assertThat(result.stateByItemId().get(seasonItem.getId()).watchStatus()).isEqualTo(WatchStatus.UNKNOWN);
        assertThat(result.stateByItemId().get(episodeItem.getId()).watchStatus()).isEqualTo(WatchStatus.WATCHED);
        assertThat(result.stateByItemId().get(episodeItem.getId()).releaseStatus()).isEqualTo(ReleaseStatus.UNKNOWN);
        assertThat(result.watchedPercentageByListId())
                .containsEntry(seasons.getId(), 0.0)
                .containsEntry(episodes.getId(), 100.0);
        verifyNoInteractions(contentScheduleReader);
    }

    @Test
    @DisplayName("[resolve] Should Batch History And Schedules And Calculate Progress - When Multiple Lists Share Series And Seasons")
    void shouldBatchHistoryAndSchedulesAndCalculateProgressWhenMultipleListsShareSeriesAndSeasons() {
        when(userRepository.findById(viewerId)).thenReturn(Optional.of(viewer));

        UserList firstList = list();
        UserList secondList = list();
        UserList nestedOnlyList = list();

        Content movie = content(ContentType.MOVIE, MOVIE_TMDB_ID, null, null, null);
        Content firstSeries = content(ContentType.SERIES, SERIES_TMDB_ID, null, null, null);
        Content secondSeries = content(ContentType.SERIES, SERIES_TMDB_ID, null, null, null);
        Content season = content(ContentType.SEASON, null, SERIES_TMDB_ID, SEASON_NUMBER, null);
        Content episode = content(ContentType.EPISODE, null, SERIES_TMDB_ID, SEASON_NUMBER, 2);
        UserList childList = list();

        UserListItem movieItem = contentItem(firstList, movie, 1);
        UserListItem seriesItem = contentItem(firstList, firstSeries, 2);
        UserListItem duplicateSeriesItem = contentItem(secondList, secondSeries, 1);
        UserListItem seasonItem = contentItem(secondList, season, 2);
        UserListItem episodeItem = contentItem(secondList, episode, 3);
        UserListItem nestedItem = childListItem(nestedOnlyList, childList, 1);

        ContentSchedule movieSchedule = schedule(ContentScheduleKey.movie(MOVIE_TMDB_ID));
        ContentSchedule seriesSchedule = schedule(ContentScheduleKey.series(SERIES_TMDB_ID));
        ContentSchedule seasonSchedule = schedule(ContentScheduleKey.season(SERIES_TMDB_ID, SEASON_NUMBER));
        when(contentScheduleReader.readMovie(MOVIE_TMDB_ID, "BR", "pt-BR"))
                .thenReturn(new ContentScheduleLookup.Found(movieSchedule));
        when(contentScheduleReader.readSeries(SERIES_TMDB_ID, "BR", "pt-BR"))
                .thenReturn(new ContentScheduleLookup.Found(seriesSchedule));
        when(contentScheduleReader.readSeason(SERIES_TMDB_ID, SEASON_NUMBER, "BR", "pt-BR"))
                .thenReturn(new ContentScheduleLookup.Found(seasonSchedule));

        Set<UUID> directContentIds = Set.of(movie.getId(), episode.getId());
        Set<String> seriesTmdbIds = Set.of(SERIES_TMDB_ID);
        Set<WatchedEpisodeCoordinate> watchedEpisodes = Set.of(
                new WatchedEpisodeCoordinate(SERIES_TMDB_ID, SEASON_NUMBER, 2));
        when(diaryEntryRepository.findWatchedDirectContentIds(viewerId, directContentIds))
                .thenReturn(Set.of(movie.getId(), episode.getId()));
        when(diaryEntryRepository.findWatchedEpisodeCoordinates(viewerId, seriesTmdbIds))
                .thenReturn(watchedEpisodes);

        ContentStateDTO watchedMovie = state(WatchStatus.WATCHED);
        ContentStateDTO partiallyWatchedSeries = state(WatchStatus.PARTIALLY_WATCHED);
        ContentStateDTO watchedSeason = state(WatchStatus.WATCHED);
        ContentStateDTO watchedEpisode = state(WatchStatus.WATCHED);
        Map<UUID, ContentStateDTO> statesByContentId = Map.of(
                movie.getId(), watchedMovie,
                firstSeries.getId(), partiallyWatchedSeries,
                secondSeries.getId(), partiallyWatchedSeries,
                season.getId(), watchedSeason,
                episode.getId(), watchedEpisode);
        when(contentStateResolver.resolve(any(), any(), anySet(), anySet(), same(clock)))
                .thenAnswer(invocation -> statesByContentId.get(invocation.getArgument(0, Content.class).getId()));

        UserListContentStateResult result = service.resolve(viewerId,
                List.of(movieItem, seriesItem, duplicateSeriesItem, seasonItem, episodeItem, nestedItem));

        assertThat(result.stateByItemId()).containsExactlyInAnyOrderEntriesOf(Map.of(
                movieItem.getId(), watchedMovie,
                seriesItem.getId(), partiallyWatchedSeries,
                duplicateSeriesItem.getId(), partiallyWatchedSeries,
                seasonItem.getId(), watchedSeason,
                episodeItem.getId(), watchedEpisode));
        assertThat(result.watchedPercentageByListId())
                .containsEntry(firstList.getId(), 50.0)
                .containsEntry(secondList.getId(), 66.66666666666667)
                .containsEntry(nestedOnlyList.getId(), 0.0);

        verify(diaryEntryRepository).findWatchedDirectContentIds(viewerId, directContentIds);
        verify(diaryEntryRepository).findWatchedEpisodeCoordinates(viewerId, seriesTmdbIds);
        verify(contentScheduleReader).readMovie(MOVIE_TMDB_ID, "BR", "pt-BR");
        verify(contentScheduleReader).readSeries(SERIES_TMDB_ID, "BR", "pt-BR");
        verify(contentScheduleReader).readSeason(SERIES_TMDB_ID, SEASON_NUMBER, "BR", "pt-BR");
        verify(contentStateResolver, org.mockito.Mockito.times(5))
                .resolve(any(), any(), eq(Set.of(movie.getId(), episode.getId())), eq(watchedEpisodes), same(clock));
    }

    @Test
    @DisplayName("[resolve] Should Include Series IDs In Episode History Batch - When A List Contains A Series")
    void shouldIncludeSeriesIdsInEpisodeHistoryBatchWhenAListContainsASeries() {
        when(userRepository.findById(viewerId)).thenReturn(Optional.of(viewer));
        UserList list = list();
        Content series = content(ContentType.SERIES, SERIES_TMDB_ID, null, null, null);
        UserListItem item = contentItem(list, series, 1);
        ContentSchedule seriesSchedule = schedule(ContentScheduleKey.series(SERIES_TMDB_ID));
        WatchedEpisodeCoordinate watchedEpisode = new WatchedEpisodeCoordinate(SERIES_TMDB_ID, SEASON_NUMBER, 1);

        when(diaryEntryRepository.findWatchedEpisodeCoordinates(viewerId, Set.of(SERIES_TMDB_ID)))
                .thenReturn(Set.of(watchedEpisode));
        when(contentScheduleReader.readSeries(SERIES_TMDB_ID, "BR", "pt-BR"))
                .thenReturn(new ContentScheduleLookup.Found(seriesSchedule));
        ContentStateDTO state = state(WatchStatus.PARTIALLY_WATCHED);
        when(contentStateResolver.resolve(any(), any(), anySet(), anySet(), same(clock))).thenReturn(state);

        UserListContentStateResult result = service.resolve(viewerId, List.of(item));

        assertThat(result.stateByItemId()).containsEntry(item.getId(), state);
        verify(diaryEntryRepository, org.mockito.Mockito.never()).findWatchedDirectContentIds(any(), any());
        verify(diaryEntryRepository).findWatchedEpisodeCoordinates(viewerId, Set.of(SERIES_TMDB_ID));
        verify(contentStateResolver).resolve(
                eq(series), eq(seriesSchedule), eq(Set.of()), eq(Set.of(watchedEpisode)), same(clock));
    }

    @Test
    @DisplayName("[resolve] Should Keep A Content Item With Unknown Metadata - When Its Schedule Is Unavailable")
    void shouldKeepAContentItemWithUnknownMetadataWhenItsScheduleIsUnavailable() {
        when(userRepository.findById(viewerId)).thenReturn(Optional.of(viewer));
        UserList list = list();
        Content series = content(ContentType.SERIES, SERIES_TMDB_ID, null, null, null);
        UserListItem item = contentItem(list, series, 1);
        when(diaryEntryRepository.findWatchedEpisodeCoordinates(viewerId, Set.of(SERIES_TMDB_ID)))
                .thenReturn(Set.of());
        when(contentScheduleReader.readSeries(SERIES_TMDB_ID, "BR", "pt-BR"))
                .thenReturn(new ContentScheduleLookup.Unavailable());
        ContentStateDTO unknown = state(WatchStatus.UNKNOWN);
        when(contentStateResolver.resolve(any(), any(), anySet(), anySet(), same(clock))).thenReturn(unknown);

        UserListContentStateResult result = service.resolve(viewerId, List.of(item));

        assertThat(result.stateByItemId()).containsEntry(item.getId(), unknown);
        assertThat(result.watchedPercentageByListId()).containsEntry(list.getId(), 0.0);
        verify(diaryEntryRepository, org.mockito.Mockito.never()).findWatchedDirectContentIds(any(), any());
        ArgumentCaptor<ContentSchedule> scheduleCaptor = ArgumentCaptor.forClass(ContentSchedule.class);
        verify(contentStateResolver).resolve(eq(series), scheduleCaptor.capture(), eq(Set.of()), eq(Set.of()), same(clock));
        assertThat(scheduleCaptor.getValue().key()).isEqualTo(ContentScheduleKey.series(SERIES_TMDB_ID));
        assertThat(scheduleCaptor.getValue().releaseDate()).isNull();
        assertThat(scheduleCaptor.getValue().externalStatus()).isNull();
        assertThat(scheduleCaptor.getValue().complete()).isFalse();
        verify(diaryEntryRepository).findWatchedEpisodeCoordinates(viewerId, Set.of(SERIES_TMDB_ID));
    }

    @Test
    @DisplayName("[resolve] Should Keep A Content Item With Unknown Metadata - When Its Schedule Is Not Found")
    void shouldKeepAContentItemWithUnknownMetadataWhenItsScheduleIsNotFound() {
        when(userRepository.findById(viewerId)).thenReturn(Optional.of(viewer));
        UserList list = list();
        Content series = content(ContentType.SERIES, SERIES_TMDB_ID, null, null, null);
        UserListItem item = contentItem(list, series, 1);
        when(diaryEntryRepository.findWatchedEpisodeCoordinates(viewerId, Set.of(SERIES_TMDB_ID)))
                .thenReturn(Set.of());
        when(contentScheduleReader.readSeries(SERIES_TMDB_ID, "BR", "pt-BR"))
                .thenReturn(new ContentScheduleLookup.NotFound(null));
        ContentStateDTO unknown = state(WatchStatus.UNKNOWN);
        when(contentStateResolver.resolve(any(), any(), anySet(), anySet(), same(clock))).thenReturn(unknown);

        UserListContentStateResult result = service.resolve(viewerId, List.of(item));

        assertThat(result.stateByItemId()).containsEntry(item.getId(), unknown);
        assertThat(result.watchedPercentageByListId()).containsEntry(list.getId(), 0.0);
        ArgumentCaptor<ContentSchedule> scheduleCaptor = ArgumentCaptor.forClass(ContentSchedule.class);
        verify(contentStateResolver).resolve(eq(series), scheduleCaptor.capture(), eq(Set.of()), eq(Set.of()), same(clock));
        assertThat(scheduleCaptor.getValue().key()).isEqualTo(ContentScheduleKey.series(SERIES_TMDB_ID));
        assertThat(scheduleCaptor.getValue().complete()).isFalse();
    }

    @Test
    @DisplayName("[resolve] Should Pass Only The Requested Episode Schedule Data - When Reusing A Season Lookup")
    void shouldPassOnlyTheRequestedEpisodeScheduleDataWhenReusingASeasonLookup() {
        when(userRepository.findById(viewerId)).thenReturn(Optional.of(viewer));
        UserList list = list();
        Content episode = content(ContentType.EPISODE, null, SERIES_TMDB_ID, SEASON_NUMBER, 2);
        UserListItem item = contentItem(list, episode, 1);
        ContentSchedule seasonSchedule = new ContentSchedule(
                ContentScheduleKey.season(SERIES_TMDB_ID, SEASON_NUMBER),
                LocalDate.of(2026, 9, 1),
                "Ended",
                List.of(
                        new ContentScheduleEpisode(null, SEASON_NUMBER, 1, LocalDate.of(2026, 9, 1)),
                        new ContentScheduleEpisode(null, SEASON_NUMBER, 2, LocalDate.of(2026, 9, 8))),
                true,
                false);
        when(diaryEntryRepository.findWatchedDirectContentIds(viewerId, Set.of(episode.getId())))
                .thenReturn(Set.of());
        when(diaryEntryRepository.findWatchedEpisodeCoordinates(viewerId, Set.of(SERIES_TMDB_ID)))
                .thenReturn(Set.of());
        when(contentScheduleReader.readSeason(SERIES_TMDB_ID, SEASON_NUMBER, "BR", "pt-BR"))
                .thenReturn(new ContentScheduleLookup.Found(seasonSchedule));
        when(contentStateResolver.resolve(any(), any(), anySet(), anySet(), same(clock)))
                .thenReturn(state(WatchStatus.UNWATCHED));

        service.resolve(viewerId, List.of(item));

        ArgumentCaptor<ContentSchedule> scheduleCaptor = ArgumentCaptor.forClass(ContentSchedule.class);
        verify(contentStateResolver).resolve(eq(episode), scheduleCaptor.capture(), eq(Set.of()), eq(Set.of()), same(clock));
        assertThat(scheduleCaptor.getValue().episodes()).containsExactly(
                new ContentScheduleEpisode(null, SEASON_NUMBER, 2, LocalDate.of(2026, 9, 8)));
        assertThat(scheduleCaptor.getValue().releaseDate()).isEqualTo(LocalDate.of(2026, 9, 8));
    }

    @Test
    @DisplayName("[resolve] Should Skip Empty Batch Queries And State Resolution - When All Items Are Nested Lists")
    void shouldSkipEmptyBatchQueriesAndStateResolutionWhenAllItemsAreNestedLists() {
        when(userRepository.findById(viewerId)).thenReturn(Optional.of(viewer));
        UserList list = list();
        UserListItem item = childListItem(list, list(), 1);

        UserListContentStateResult result = service.resolve(viewerId, List.of(item));

        assertThat(result.stateByItemId()).isEmpty();
        assertThat(result.watchedPercentageByListId()).containsEntry(list.getId(), 0.0);
        verifyNoInteractions(diaryEntryRepository, contentScheduleReader, contentStateResolver);
    }

    @Test
    @DisplayName("[resolve] Should Reject A Missing Viewer - When The Viewer ID Does Not Exist")
    void shouldRejectAMissingViewerWhenTheViewerIdDoesNotExist() {
        when(userRepository.findById(viewerId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resolve(viewerId, List.of()))
                .isInstanceOf(NotFoundException.class);
        verifyNoInteractions(diaryEntryRepository, contentScheduleReader, contentStateResolver);
    }

    @Test
    @DisplayName("[resolve] Should Skip TMDB For Off Page Movies Episodes And Unstarted Series - When Resolving A Scoped Page")
    void shouldSkipTmdbForOffPageMoviesEpisodesAndUnstartedSeriesWhenResolvingAScopedPage() {
        service = new UserListContentStateServiceImpl(
                userRepository, diaryEntryRepository, contentScheduleReader, null, new ContentStateResolver(), Runnable::run, CLOCK);
        when(userRepository.findById(viewerId)).thenReturn(Optional.of(viewer));
        UserList list = list();
        Content onPageMovie = content(ContentType.MOVIE, "101", null, null, null);
        Content offPageMovie = content(ContentType.MOVIE, "102", null, null, null);
        Content onPageEpisode = content(ContentType.EPISODE, null, "201", 1, 1);
        Content offPageEpisode = content(ContentType.EPISODE, null, "202", 1, 1);
        Content onPageSeries = content(ContentType.SERIES, "301", null, null, null);
        Content offPageSeries = content(ContentType.SERIES, "302", null, null, null);
        UserListItem i1 = contentItem(list, onPageMovie, 1);
        UserListItem i2 = contentItem(list, offPageMovie, 2);
        UserListItem i3 = contentItem(list, onPageEpisode, 3);
        UserListItem i4 = contentItem(list, offPageEpisode, 4);
        UserListItem i5 = contentItem(list, onPageSeries, 5);
        UserListItem i6 = contentItem(list, offPageSeries, 6);
        when(diaryEntryRepository.findWatchedDirectContentIds(eq(viewerId), anySet()))
                .thenReturn(Set.of(offPageMovie.getId(), offPageEpisode.getId()));
        when(diaryEntryRepository.findWatchedEpisodeCoordinates(eq(viewerId), anySet())).thenReturn(Set.of());
        when(contentScheduleReader.readMovie("101", "BR", "pt-BR")).thenReturn(new ContentScheduleLookup.Found(
                new ContentSchedule(ContentScheduleKey.movie("101"), LocalDate.of(2020, 1, 1), "Released", List.of(), true, false)));
        when(contentScheduleReader.readSeason("201", 1, "BR", "pt-BR")).thenReturn(new ContentScheduleLookup.Found(
                new ContentSchedule(ContentScheduleKey.season("201", 1), LocalDate.of(2020, 1, 1), "Ended",
                        List.of(new ContentScheduleEpisode("201", 1, 1, LocalDate.of(2020, 1, 1))), true, false)));
        when(contentScheduleReader.readSeries("301", "BR", "pt-BR")).thenReturn(new ContentScheduleLookup.Found(
                new ContentSchedule(ContentScheduleKey.series("301"), LocalDate.of(2020, 1, 1), "Ended",
                        List.of(new ContentScheduleEpisode("301", 1, 1, LocalDate.of(2020, 1, 1))), true, false)));

        UserListContentStateResult result = service.resolve(
                viewerId, List.of(i1, i2, i3, i4, i5, i6), Set.of(i1.getId(), i3.getId(), i5.getId()), Set.of(), null);

        assertThat(result.watchedPercentageByListId().get(list.getId())).isEqualTo(2 * 100.0 / 6);
        assertThat(result.stateByItemId().get(i1.getId()).releaseStatus()).isEqualTo(ReleaseStatus.RELEASED);
        verify(contentScheduleReader).readMovie("101", "BR", "pt-BR");
        verify(contentScheduleReader, never()).readMovie("102", "BR", "pt-BR");
        verify(contentScheduleReader).readSeason("201", 1, "BR", "pt-BR");
        verify(contentScheduleReader, never()).readSeason("202", 1, "BR", "pt-BR");
        verify(contentScheduleReader).readSeries("301", "BR", "pt-BR");
        verify(contentScheduleReader, never()).readSeries("302", "BR", "pt-BR");
    }

    @Test
    @DisplayName("[resolve] Should Reuse Persisted Watch Progress And Skip Season Fetches - When Fresh Snapshots Exist")
    void shouldReusePersistedWatchProgressAndSkipSeasonFetchesWhenFreshSnapshotsExist() {
        ContentWatchProgressRepository progressRepository = mock(ContentWatchProgressRepository.class);
        service = new UserListContentStateServiceImpl(
                userRepository, diaryEntryRepository, contentScheduleReader, progressRepository,
                new ContentStateResolver(), Runnable::run, CLOCK);
        when(userRepository.findById(viewerId)).thenReturn(Optional.of(viewer));
        UserList list = list();
        Content onPageSeries = content(ContentType.SERIES, "401", null, null, null);
        Content offPageStartedSeries = content(ContentType.SERIES, "402", null, null, null);
        UserListItem i1 = contentItem(list, onPageSeries, 1);
        UserListItem i2 = contentItem(list, offPageStartedSeries, 2);
        when(diaryEntryRepository.findWatchedEpisodeCoordinates(eq(viewerId), anySet())).thenReturn(Set.of(
                new WatchedEpisodeCoordinate("401", 1, 1),
                new WatchedEpisodeCoordinate("402", 1, 1)));
        when(progressRepository.findCurrentProgress(eq(viewerId), any(), eq(CLOCK.instant()))).thenReturn(Map.of(
                new ContentCoordinate(ContentType.SERIES, "401", null, null, null),
                new ContentStateResolver.WatchProgress(WatchStatus.PARTIALLY_WATCHED, 1, 10),
                new ContentCoordinate(ContentType.SERIES, "402", null, null, null),
                new ContentStateResolver.WatchProgress(WatchStatus.WATCHED, 5, 5)));
        when(contentScheduleReader.readSeriesSummary("401", "pt-BR")).thenReturn(new ContentScheduleLookup.Found(
                new ContentSchedule(ContentScheduleKey.series("401"), LocalDate.of(2020, 1, 1), "Ended", List.of(), false, false)));

        UserListContentStateResult result = service.resolve(
                viewerId, List.of(i1, i2), Set.of(i1.getId()), Set.of(), null);

        assertThat(result.stateByItemId().get(i1.getId())).isEqualTo(new ContentStateDTO(
                WatchStatus.PARTIALLY_WATCHED, ReleaseStatus.RELEASED, ContentProductionStatus.FINISHED, 1, 10));
        assertThat(result.watchedPercentageByListId().get(list.getId())).isEqualTo(50.0);
        verify(contentScheduleReader).readSeriesSummary("401", "pt-BR");
        verify(contentScheduleReader, never()).readSeries(any(), any(), any());
        verify(contentScheduleReader, never()).readSeriesSummary(eq("402"), any());
    }

    @Test
    @DisplayName("[resolve] Should Execute Distinct Schedule Lookups Concurrently - When Multiple Items Need TMDB")
    void shouldExecuteDistinctScheduleLookupsConcurrentlyWhenMultipleItemsNeedTmdb() {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            service = new UserListContentStateServiceImpl(
                    userRepository, diaryEntryRepository, contentScheduleReader, null, new ContentStateResolver(), pool, CLOCK);
            when(userRepository.findById(viewerId)).thenReturn(Optional.of(viewer));
            when(diaryEntryRepository.findWatchedDirectContentIds(eq(viewerId), anySet())).thenReturn(Set.of());
            UserList list = list();
            List<UserListItem> items = List.of(
                    contentItem(list, content(ContentType.MOVIE, "1", null, null, null), 1),
                    contentItem(list, content(ContentType.MOVIE, "2", null, null, null), 2),
                    contentItem(list, content(ContentType.MOVIE, "3", null, null, null), 3),
                    contentItem(list, content(ContentType.MOVIE, "4", null, null, null), 4));
            CountDownLatch entered = new CountDownLatch(4);
            when(contentScheduleReader.readMovie(any(), eq("BR"), eq("pt-BR"))).thenAnswer(invocation -> {
                String id = invocation.getArgument(0);
                entered.countDown();
                assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
                return new ContentScheduleLookup.Found(new ContentSchedule(
                        ContentScheduleKey.movie(id), LocalDate.of(2020, 1, 1), "Released", List.of(), true, false));
            });

            UserListContentStateResult result = service.resolve(viewerId, items);

            assertThat(result.stateByItemId()).hasSize(4);
            assertThat(result.stateByItemId().values()).allMatch(s -> s.releaseStatus() == ReleaseStatus.RELEASED);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("[resolve] Should Degrade Gracefully To Unknown - When Schedule Executor Is Shut Down")
    void shouldDegradeGracefullyToUnknownWhenScheduleExecutorIsShutDown() {
        ExecutorService pool = new TmdbCacheConfig(TestCacheFactory.entries()).listContentStateScheduleExecutor();
        pool.shutdown();
        service = new UserListContentStateServiceImpl(
                userRepository, diaryEntryRepository, contentScheduleReader, null, new ContentStateResolver(), pool, CLOCK);
        when(userRepository.findById(viewerId)).thenReturn(Optional.of(viewer));
        UserList list = list();
        Content movie = content(ContentType.MOVIE, "501", null, null, null);
        Content series = content(ContentType.SERIES, "502", null, null, null);
        UserListItem movieItem = contentItem(list, movie, 1);
        UserListItem seriesItem = contentItem(list, series, 2);
        when(diaryEntryRepository.findWatchedDirectContentIds(eq(viewerId), anySet())).thenReturn(Set.of(movie.getId()));
        when(diaryEntryRepository.findWatchedEpisodeCoordinates(eq(viewerId), anySet())).thenReturn(Set.of());

        UserListContentStateResult result = service.resolve(viewerId, List.of(movieItem, seriesItem));

        assertThat(result.stateByItemId().get(movieItem.getId()).watchStatus()).isEqualTo(WatchStatus.WATCHED);
        assertThat(result.stateByItemId().get(movieItem.getId()).releaseStatus()).isEqualTo(ReleaseStatus.UNKNOWN);
        assertThat(result.stateByItemId().get(seriesItem.getId()).watchStatus()).isEqualTo(WatchStatus.UNKNOWN);
    }

    @Test
    @DisplayName("[resolveWatchedPercentages] Should Skip TMDB - When List Contains Movies Episodes And Unstarted Series")
    void shouldSkipTmdbWhenSummaryContainsMoviesEpisodesAndUnstartedSeries() {
        service = new UserListContentStateServiceImpl(
                userRepository, diaryEntryRepository, contentScheduleReader, null, new ContentStateResolver(), Runnable::run, CLOCK);
        when(userRepository.findById(viewerId)).thenReturn(Optional.of(viewer));
        UserList list = list();
        Content movie = content(ContentType.MOVIE, "601", null, null, null);
        Content series = content(ContentType.SERIES, "602", null, null, null);
        when(diaryEntryRepository.findWatchedDirectContentIds(eq(viewerId), anySet())).thenReturn(Set.of(movie.getId()));
        when(diaryEntryRepository.findWatchedEpisodeCoordinates(eq(viewerId), anySet())).thenReturn(Set.of());

        Map<UUID, Double> percentages = service.resolveWatchedPercentages(
                viewerId, List.of(contentItem(list, movie, 1), contentItem(list, series, 2)));

        assertThat(percentages).containsEntry(list.getId(), 50.0);
        verifyNoInteractions(contentScheduleReader);
    }

    @Test
    @DisplayName("[resolve] Should Query TMDB Only For Filter Candidates - When Unknown Status Must Be Distinguished")
    void shouldQueryTmdbOnlyForFilterCandidatesWhenUnknownStatusMustBeDistinguished() {
        service = new UserListContentStateServiceImpl(
                userRepository, diaryEntryRepository, contentScheduleReader, null, new ContentStateResolver(), Runnable::run, CLOCK);
        when(userRepository.findById(viewerId)).thenReturn(Optional.of(viewer));
        when(diaryEntryRepository.findWatchedEpisodeCoordinates(eq(viewerId), anySet())).thenReturn(Set.of());
        UserList list = list();
        UserListItem candidate = contentItem(list, content(ContentType.SERIES, "701", null, null, null), 1);
        UserListItem nonCandidate = contentItem(list, content(ContentType.SERIES, "702", null, null, null), 2);

        service.resolve(viewerId, List.of(candidate, nonCandidate), Set.of(), Set.of(candidate.getId()), WatchStatus.WATCHED);
        verifyNoInteractions(contentScheduleReader);

        when(contentScheduleReader.readSeries("701", "BR", "pt-BR")).thenReturn(new ContentScheduleLookup.Unavailable());
        UserListContentStateResult result = service.resolve(
                viewerId, List.of(candidate, nonCandidate), Set.of(), Set.of(candidate.getId()), WatchStatus.UNKNOWN);

        assertThat(result.stateByItemId().get(candidate.getId()).watchStatus()).isEqualTo(WatchStatus.UNKNOWN);
        verify(contentScheduleReader).readSeries("701", "BR", "pt-BR");
        verify(contentScheduleReader, never()).readSeries("702", "BR", "pt-BR");
    }

    private UserList list() {
        return UserList.builder().id(UUID.randomUUID()).user(viewer).name("List").build();
    }

    private UserListItem contentItem(UserList list, Content content, int position) {
        return UserListItem.builder().id(UUID.randomUUID()).userList(list).content(content).position(position).build();
    }

    private UserListItem childListItem(UserList list, UserList childList, int position) {
        return UserListItem.builder().id(UUID.randomUUID()).userList(list).childList(childList).position(position).build();
    }

    private Content content(
            ContentType type, String tmdbId, String seriesTmdbId, Integer seasonNumber, Integer episodeNumber) {
        return Content.builder()
                .id(UUID.randomUUID())
                .type(type)
                .tmdbId(tmdbId)
                .seriesTmdbId(seriesTmdbId)
                .seasonNumber(seasonNumber)
                .episodeNumber(episodeNumber)
                .build();
    }

    private ContentSchedule schedule(ContentScheduleKey key) {
        return new ContentSchedule(key, LocalDate.of(2026, 9, 1), "Ended", List.of(), true, false);
    }

    private ContentStateDTO state(WatchStatus watchStatus) {
        return new ContentStateDTO(watchStatus, ReleaseStatus.RELEASED, ContentProductionStatus.FINISHED, null, null);
    }
}
