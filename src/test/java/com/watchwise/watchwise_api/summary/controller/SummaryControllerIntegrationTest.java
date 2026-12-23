package com.watchwise.watchwise_api.summary.controller;

import com.watchwise_test.WatchwiseIntegrationTestApplication;
import com.watchwise.watchwise_api.auth.repository.RefreshTokenRepository;
import com.watchwise.watchwise_api.calendar.dto.CalendarEventDTO;
import com.watchwise.watchwise_api.calendar.dto.CalendarEventType;
import com.watchwise.watchwise_api.calendar.dto.CalendarSource;
import com.watchwise.watchwise_api.calendar.dto.MovieCalendarContentDTO;
import com.watchwise.watchwise_api.calendar.entity.CalendarScheduleCompleteness;
import com.watchwise.watchwise_api.calendar.entity.CalendarScheduleSnapshot;
import com.watchwise.watchwise_api.calendar.repository.CalendarScheduleCompletenessRepository;
import com.watchwise.watchwise_api.calendar.repository.CalendarScheduleSnapshotRepository;
import com.watchwise.watchwise_api.calendar.service.CalendarService;
import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.exception.TmdbUnavailableException;
import com.watchwise.watchwise_api.common.security.CookieUtil;
import com.watchwise.watchwise_api.common.security.RequestThrottler;
import com.watchwise.watchwise_api.common.security.RequestThrottlerTestSupport;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.dto.ReleaseStatus;
import com.watchwise.watchwise_api.content.dto.WatchStatus;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.contentrating.entity.ContentRating;
import com.watchwise.watchwise_api.contentrating.repository.ContentRatingRepository;
import com.watchwise.watchwise_api.contentposter.service.UserContentPosterService;
import com.watchwise.watchwise_api.diarycompletion.repository.DiaryCompletionProjectionRepository;
import com.watchwise.watchwise_api.diaryentry.entity.DiaryEntry;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryRepository;
import com.watchwise.watchwise_api.follower.entity.FollowStatus;
import com.watchwise.watchwise_api.follower.entity.Follower;
import com.watchwise.watchwise_api.follower.repository.FollowerRepository;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressMetadataRefreshService;
import com.watchwise.watchwise_api.summary.service.EpisodeRatingsMetadata;
import com.watchwise.watchwise_api.summary.service.EpisodeRatingsMetadataService;
import com.watchwise.watchwise_api.summary.service.impl.EpisodeRatingsReleasedEpisodes;
import com.watchwise.watchwise_api.top5entry.entity.Top5Entry;
import com.watchwise.watchwise_api.top5entry.repository.Top5EntryRepository;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(classes = WatchwiseIntegrationTestApplication.class)
@AutoConfigureMockMvc
@Testcontainers
class SummaryControllerIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> {
            assertThat(postgres.getMappedPort(5432)).isNotIn(15432, 15433);
            return postgres.getJdbcUrl();
        });
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.docker.compose.enabled", () -> "false");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private com.watchwise.watchwise_api.user.service.TestEmailConfirmationSender emailConfirmationSender;

    @Autowired
    private ContentRepository contentRepository;

    @Autowired
    private DiaryEntryRepository diaryEntryRepository;

    @Autowired
    private CalendarScheduleCompletenessRepository scheduleCompletenessRepository;

    @Autowired
    private CalendarScheduleSnapshotRepository scheduleSnapshotRepository;

    @Autowired
    private DiaryCompletionProjectionRepository completionProjectionRepository;

    @Autowired
    private ContentRatingRepository contentRatingRepository;

    @Autowired
    private Top5EntryRepository top5EntryRepository;

    @Autowired
    private FollowerRepository followerRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private RequestThrottler requestThrottler;

    @MockitoBean
    private TmdbClient tmdbClient;

    @MockitoBean
    private CalendarService calendarService;

    @MockitoBean
    private SeriesProgressMetadataRefreshService seriesProgressMetadataRefreshService;

    @MockitoBean
    private EpisodeRatingsMetadataService episodeRatingsMetadataService;

    @MockitoBean
    private EpisodeRatingsReleasedEpisodes episodeRatingsReleasedEpisodes;

    @MockitoBean
    private UserContentPosterService userContentPosterService;

    @BeforeEach
    void setUp() {
        completionProjectionRepository.deleteAllInBatch();
        diaryEntryRepository.deleteAll();
        contentRatingRepository.deleteAll();
        top5EntryRepository.deleteAll();
        contentRepository.deleteAll();
        followerRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
        RequestThrottlerTestSupport.reset(requestThrottler);
        when(tmdbClient.getCardMetadata(any(), anyString())).thenReturn(new TmdbLookupResult.Unavailable<>());
        when(tmdbClient.getMovieFullDetails(anyString(), anyString()))
                .thenReturn(new TmdbLookupResult.Unavailable<>());
        when(tmdbClient.getTvFullDetails(anyString(), anyString()))
                .thenReturn(new TmdbLookupResult.Unavailable<>());
        when(userContentPosterService.findByUserAndContentIds(any(), any())).thenReturn(Map.of());
        when(calendarService.getUpcoming(any(), eq(6))).thenReturn(java.util.List.of());
    }

    private record RegisteredUser(UUID id, Cookie accessToken, Cookie csrfToken) {
    }

    private RegisteredUser registerUser(String username) throws Exception {
        return registerUser(username, true);
    }

    private RegisteredUser registerUser(String username, boolean isProfilePublic) throws Exception {
        var user = com.watchwise.watchwise_api.user.service.TestRegistrationHelper.register(
                mockMvc, userRepository, emailConfirmationSender,
                username, username, username + "@email.com", isProfilePublic);
        return new RegisteredUser(user.id(), user.accessToken(), user.csrfToken());
    }

    private MockHttpServletRequestBuilder registerRequest(String username, boolean isProfilePublic) {
        String body = """
                {
                    "username": "%s",
                    "name": "%s",
                    "email": "%s@email.com",
                    "password": "Password123",
                    "isProfilePublic": %s
                }
                """.formatted(username, username, username, isProfilePublic);

        return post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private void persistFollow(UUID followerId, UUID followedId, FollowStatus status) {
        followerRepository.save(Follower.builder()
                .follower(userRepository.getReferenceById(followerId))
                .followed(userRepository.getReferenceById(followedId))
                .status(status)
                .createdAt(LocalDateTime.now())
                .build());
    }

    private MockHttpServletRequestBuilder getSummaryRequest(RegisteredUser viewer, UUID targetUserId) {
        return get("/users/" + targetUserId + "/summary").cookie(viewer.accessToken());
    }

    private Content persistContent(String tmdbId, ContentType type, Integer runtimeMinutes) {
        LocalDateTime now = LocalDateTime.now();
        return contentRepository.save(Content.builder()
                .tmdbId(tmdbId)
                .type(type)
                .runtimeMinutes(runtimeMinutes)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private Content persistSeries(String tmdbId) {
        LocalDateTime now = LocalDateTime.now();
        return contentRepository.save(Content.builder()
                .tmdbId(tmdbId)
                .type(ContentType.SERIES)
                .genres(java.util.List.of("Drama"))
                .releaseYear(2020)
                .countries(java.util.List.of("US"))
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private Content persistEpisode(String seriesTmdbId, int seasonNumber, int episodeNumber, int runtimeMinutes) {
        LocalDateTime now = LocalDateTime.now();
        return contentRepository.save(Content.builder()
                .seriesTmdbId(seriesTmdbId)
                .seasonNumber(seasonNumber)
                .episodeNumber(episodeNumber)
                .type(ContentType.EPISODE)
                .runtimeMinutes(runtimeMinutes)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private void persistEntry(User user, Content content) {
        persistEntry(user, content, null, false);
    }

    private void persistEntry(User user, Content content, Integer score, boolean watchedInTheater) {
        persistEntryOn(user, content, score, watchedInTheater, LocalDate.now());
    }

    private void persistEntryOn(User user, Content content, Integer score, boolean watchedInTheater, LocalDate watchedDate) {
        LocalDateTime now = LocalDateTime.now();
        diaryEntryRepository.save(DiaryEntry.builder()
                .user(user)
                .content(content)
                .score(score)
                .watchedInTheater(watchedInTheater)
                .watchedDate(watchedDate)
                .watchNumber(1)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private void persistRatedEntry(User user, Content content, Integer score, int watchNumber) {
        LocalDateTime now = LocalDateTime.now();
        diaryEntryRepository.save(DiaryEntry.builder()
                .user(user)
                .content(content)
                .watchedDate(LocalDate.now())
                .score(score)
                .watchNumber(watchNumber)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private MockHttpServletRequestBuilder getEpisodeRatingsGridRequest(RegisteredUser viewer, UUID targetUserId) {
        return get("/users/" + targetUserId + "/series/1399/episode-ratings").cookie(viewer.accessToken());
    }

    private void stubUsableEpisodeRatingsMetadata(UUID targetUserId) {
        when(episodeRatingsMetadataService.resolve(eq("1399"), anyString()))
                .thenReturn(new EpisodeRatingsMetadata(
                        "1399", "Breaking Bad", 2008, "/poster.jpg", "/backdrop.jpg", List.of(1)));
        when(episodeRatingsReleasedEpisodes.load(eq("1399"), eq(List.of(1)), any(LocalDate.class)))
                .thenReturn(Map.of(1, List.of(1, 2, 3, 4, 5)));
        LocalDateTime refreshedAt = LocalDateTime.now();
        SeriesProgressMetadataRefreshService.Snapshot snapshot = new SeriesProgressMetadataRefreshService.Snapshot(
                new SeriesProgressMetadataRefreshService.SeriesSnapshot(
                        "1399", 5, null, 0, LocalDate.now(), refreshedAt, null),
                List.of(new SeriesProgressMetadataRefreshService.SeasonSnapshot(
                        "1399", 1, 5, null, 0, LocalDate.now(), refreshedAt)));
        when(seriesProgressMetadataRefreshService.getSnapshotsForRead(eq(List.of("1399")), any(LocalDate.class)))
                .thenReturn(Map.of("1399", snapshot));
        when(userContentPosterService.findSeriesPosters(targetUserId, List.of("1399")))
                .thenReturn(Map.of("1399", "/custom-target-poster.jpg"));
    }

    @Test
    @DisplayName("[getEpisodeRatingsGrid] Should Return Metadata, Personal Scores And Public Aggregates")
    void shouldReturnEpisodeRatingsGridWithPersonalAndPublicData() throws Exception {
        RegisteredUser target = registerUser("episodegridtarget", false);
        RegisteredUser publicRaterOne = registerUser("episodegridpublicone");
        RegisteredUser publicRaterTwo = registerUser("episodegridpublictwo");
        RegisteredUser privateRater = registerUser("episodegridprivate", false);
        User targetEntity = userRepository.findById(target.id()).orElseThrow();
        User publicOneEntity = userRepository.findById(publicRaterOne.id()).orElseThrow();
        User publicTwoEntity = userRepository.findById(publicRaterTwo.id()).orElseThrow();
        User privateEntity = userRepository.findById(privateRater.id()).orElseThrow();
        Content episode1 = persistEpisode("1399", 1, 1, 45);
        Content episode3 = persistEpisode("1399", 1, 3, 45);
        persistRatedEntry(targetEntity, episode1, 6, 1);
        persistRatedEntry(targetEntity, episode1, 9, 2);
        persistRatedEntry(targetEntity, episode3, 6, 1);
        persistRatedEntry(publicOneEntity, episode1, 2, 1);
        persistRatedEntry(publicOneEntity, episode1, 8, 2);
        persistRatedEntry(publicOneEntity, episode3, 4, 1);
        persistRatedEntry(publicTwoEntity, episode1, 6, 1);
        persistRatedEntry(privateEntity, episode1, 10, 1);
        stubUsableEpisodeRatingsMetadata(target.id());

        mockMvc.perform(getEpisodeRatingsGridRequest(target, target.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seriesTmdbId").value("1399"))
                .andExpect(jsonPath("$.title").value("Breaking Bad"))
                .andExpect(jsonPath("$.releaseYear").value(2008))
                .andExpect(jsonPath("$.posterPath").value("/poster.jpg"))
                .andExpect(jsonPath("$.backdropPath").value("/backdrop.jpg"))
                .andExpect(jsonPath("$.customPosterUrl").value("/custom-target-poster.jpg"))
                .andExpect(jsonPath("$.episodes.length()").value(5))
                .andExpect(jsonPath("$.episodes[0].seasonNumber").value(1))
                .andExpect(jsonPath("$.episodes[0].episodeNumber").value(1))
                .andExpect(jsonPath("$.episodes[0].score").value(9))
                .andExpect(jsonPath("$.episodes[0].averageScore").value(7.0))
                .andExpect(jsonPath("$.episodes[0].ratingCount").value(2))
                .andExpect(jsonPath("$.episodes[1].score").value(nullValue()))
                .andExpect(jsonPath("$.episodes[1].averageScore").value(nullValue()))
                .andExpect(jsonPath("$.episodes[1].ratingCount").value(0))
                .andExpect(jsonPath("$.episodes[2].score").value(6))
                .andExpect(jsonPath("$.episodes[2].averageScore").value(4.0))
                .andExpect(jsonPath("$.episodes[2].ratingCount").value(1))
                .andExpect(jsonPath("$.overallAverageScore").value(6.0))
                .andExpect(jsonPath("$.overallRatingCount").value(3));
    }

    @Test
    @DisplayName("[getEpisodeRatingsGrid] Should Keep The Latest Existing Score When A Later Rewatch Has No Score")
    void shouldRetainLatestRatedScoreWhenLatestRewatchHasNoScore() throws Exception {
        RegisteredUser target = registerUser("episodegridmissingrewatchscore", false);
        User targetEntity = userRepository.findById(target.id()).orElseThrow();
        Content episode1 = persistEpisode("1399", 1, 1, 45);
        persistRatedEntry(targetEntity, episode1, 8, 1);
        persistRatedEntry(targetEntity, episode1, null, 2);
        stubUsableEpisodeRatingsMetadata(target.id());

        mockMvc.perform(getEpisodeRatingsGridRequest(target, target.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.episodes[0].episodeNumber").value(1))
                .andExpect(jsonPath("$.episodes[0].score").value(8));
    }

    @Test
    @DisplayName("[getEpisodeRatingsGrid] Should Return Forbidden For An Inaccessible Private Profile")
    void shouldReturnForbiddenForPrivateEpisodeRatingsGrid() throws Exception {
        RegisteredUser viewer = registerUser("episodegridforbiddenviewer");
        RegisteredUser target = registerUser("episodegridforbiddentarget", false);

        mockMvc.perform(getEpisodeRatingsGridRequest(viewer, target.id()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This user profile is private"));
    }

    @Test
    @DisplayName("[getEpisodeRatingsGrid] Should Return NotFound For An Unknown User")
    void shouldReturnNotFoundForEpisodeRatingsGridWhenUserDoesNotExist() throws Exception {
        RegisteredUser viewer = registerUser("episodegridnotfoundviewer");

        mockMvc.perform(getEpisodeRatingsGridRequest(viewer, UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("User not found"));
    }

    @Test
    @DisplayName("[getEpisodeRatingsGrid] Should Return BadGateway When Series Metadata Cannot Be Hydrated")
    void shouldReturnBadGatewayWhenEpisodeRatingsMetadataIsUnavailable() throws Exception {
        RegisteredUser target = registerUser("episodegridmetadatadown");
        when(episodeRatingsMetadataService.resolve(eq("1399"), anyString()))
                .thenThrow(new TmdbUnavailableException("TMDB is currently unavailable"));

        mockMvc.perform(getEpisodeRatingsGridRequest(target, target.id()))
                .andExpect(status().isBadGateway());
    }

    @Test
    @DisplayName("[getEpisodeRatingsGrid] Should Return BadGateway When An Uncached Progress Snapshot Cannot Be Hydrated")
    void shouldReturnBadGatewayWhenEpisodeRatingsSnapshotIsUnavailable() throws Exception {
        RegisteredUser target = registerUser("episodegridsnapshotdown");
        when(episodeRatingsMetadataService.resolve(eq("1399"), anyString()))
                .thenReturn(new EpisodeRatingsMetadata("1399", "Breaking Bad", 2008, null, null));
        when(seriesProgressMetadataRefreshService.getSnapshotsForRead(eq(List.of("1399")), any(LocalDate.class)))
                .thenThrow(new TmdbUnavailableException("TMDB is currently unavailable"));

        mockMvc.perform(getEpisodeRatingsGridRequest(target, target.id()))
                .andExpect(status().isBadGateway());
    }

    @Test
    @DisplayName("[getSummary] Should Return WatchTime Computed From Movie Entries - When Type Is MOVIE")
    void shouldReturnWatchTimeComputedFromMovieEntriesWhenTypeIsMovie() throws Exception {
        RegisteredUser user = registerUser("summaryok");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content movie = persistContent("550", ContentType.MOVIE, 139);
        persistEntry(entity, movie);

        mockMvc.perform(getSummaryRequest(user, user.id()).param("type", "MOVIE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.watchTime.totalMinutesWatched").value(139));
    }

    @Test
    @DisplayName("[getSummary] Should Return Empty Top 5 - When User Has No Entries")
    void shouldReturnEmptyTop5WhenUserHasNoEntries() throws Exception {
        RegisteredUser user = registerUser("summaryemptytop5");

        mockMvc.perform(getSummaryRequest(user, user.id()).param("type", "MOVIE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.top5").isArray())
                .andExpect(jsonPath("$.top5").isEmpty());
    }

    @Test
    @DisplayName("[getSummary] Should Return Top 5 Card And Watched State - When Top 5 Movie Has Diary Event")
    void shouldReturnTopFiveCardAndWatchedStateWhenMovieHasDiaryEvent() throws Exception {
        RegisteredUser user = registerUser("summarytop5watched");
        User owner = userRepository.findById(user.id()).orElseThrow();
        Content movie = persistContent("550", ContentType.MOVIE, 139);
        persistEntry(owner, movie);
        LocalDateTime now = LocalDateTime.now();
        top5EntryRepository.saveAndFlush(Top5Entry.builder()
                .user(owner).content(movie).type(ContentType.MOVIE).position(1)
                .createdAt(now).updatedAt(now).build());

        mockMvc.perform(getSummaryRequest(user, user.id()).param("type", "MOVIE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.top5").isArray())
                .andExpect(jsonPath("$.top5.length()").value(1))
                .andExpect(jsonPath("$.top5[0].type").value("MOVIE"))
                .andExpect(jsonPath("$.top5[0].hasWatched").value(true))
                .andExpect(jsonPath("$.top5[0].score").value(nullValue()))
                .andExpect(jsonPath("$.top5[0].card").isMap())
                .andExpect(jsonPath("$.top5[0].card.contentId").value(movie.getId().toString()));
    }

    @Test
    void shouldReturnMovieAndSeriesSummaryWithoutDroppingSpecialsFromTheDiary() throws Exception {
        RegisteredUser owner = registerUser("summaryspecialowner");
        RegisteredUser visitor = registerUser("summaryspecialvisitor");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        String seriesId = "199309910";
        Content series = persistSeries(seriesId);
        LocalDateTime now = LocalDateTime.now();
        Content regularSeason = contentRepository.save(Content.builder()
                .type(ContentType.SEASON).seriesTmdbId(seriesId).seasonNumber(1)
                .createdAt(now).updatedAt(now).build());
        var seriesMarker = CalendarScheduleCompleteness.builder()
                .groupType(CalendarScheduleCompleteness.GroupType.SERIES)
                .seriesTmdbId(seriesId).region(ownerEntity.getPreferredRegion())
                .language(ownerEntity.getPreferredLanguage()).expectedEpisodeCount(1)
                .complete(true).lastCheckedAt(now).build();
        scheduleCompletenessRepository.saveAllAndFlush(List.of(seriesMarker, seriesMarker.toBuilder()
                .groupType(CalendarScheduleCompleteness.GroupType.SEASON).seasonNumber(1).build()));
        scheduleSnapshotRepository.saveAndFlush(CalendarScheduleSnapshot.builder()
                .eventType(CalendarScheduleSnapshot.EventType.EPISODE)
                .seriesTmdbId(seriesId).seasonNumber(1).episodeNumber(1)
                .region(ownerEntity.getPreferredRegion()).language(ownerEntity.getPreferredLanguage())
                .title("Regular episode").releaseDate(now.toLocalDate().minusDays(1))
                .lastCheckedAt(now).nextCheckAt(now.plusDays(1)).presentInLastTmdbSnapshot(true).build());
        persistEntry(ownerEntity, persistEpisode(seriesId, 0, 1, 20));
        persistEntry(ownerEntity, persistEpisode(seriesId, 0, 2, 25));
        persistEntry(ownerEntity, persistEpisode(seriesId, 1, 1, 45));

        for (RegisteredUser viewer : List.of(owner, visitor)) {
            mockMvc.perform(getSummaryRequest(viewer, owner.id()).param("type", "MOVIE"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.watchTime.totalWatchedCount").value(0));
            mockMvc.perform(getSummaryRequest(viewer, owner.id()).param("type", "SERIES"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.watchTime.totalWatchedCount").value(3))
                    .andExpect(jsonPath("$.watchTime.totalMinutesWatched").value(90))
                    .andExpect(jsonPath("$.recentEpisodes[?(@.content.seasonNumber == 0)]").value(hasSize(2)));
        }

        assertThat(completionProjectionRepository
                .findByUserIdAndContentIdOrderByWatchNumber(owner.id(), regularSeason.getId())).hasSize(1);
        assertThat(completionProjectionRepository
                .findByUserIdAndContentIdOrderByWatchNumber(owner.id(), series.getId())).hasSize(1);

        mockMvc.perform(get("/users/" + owner.id() + "/diary")
                        .cookie(owner.accessToken())
                        .param("page", "1")
                        .param("size", "10")
                        .param("type", "EPISODE")
                        .param("includeCompletions", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[?(@.content.seasonNumber == 0)]").value(hasSize(2)));
    }

    @Test
    @DisplayName("[getSummary] Should Return Series Rating Version Only On Owner Cards - When Series Ratings Exist")
    void shouldReturnSeriesRatingVersionOnlyOnOwnerCardsWhenSeriesRatingsExist() throws Exception {
        RegisteredUser ownerUser = registerUser("summaryseriesratingowner");
        RegisteredUser visitor = registerUser("summaryseriesratingvisitor");
        User owner = userRepository.findById(ownerUser.id()).orElseThrow();
        User visitorEntity = userRepository.findById(visitor.id()).orElseThrow();
        Content ratedSeries = persistSeries("1399");
        Content unratedSeries = persistSeries("1400");
        var rating = contentRatingRepository.saveAndFlush(com.watchwise.watchwise_api.contentrating.entity.ContentRating
                .builder().userId(ownerUser.id()).contentId(ratedSeries.getId()).contentType(ContentType.SERIES)
                .score(8).createdAt(java.time.Instant.now()).updatedAt(java.time.Instant.now()).build());
        contentRatingRepository.saveAndFlush(com.watchwise.watchwise_api.contentrating.entity.ContentRating
                .builder().userId(visitor.id()).contentId(ratedSeries.getId()).contentType(ContentType.SERIES)
                .score(4).createdAt(java.time.Instant.now()).updatedAt(java.time.Instant.now()).build());
        assertThat(rating.getVersion()).isZero();
        LocalDateTime now = LocalDateTime.now();
        top5EntryRepository.saveAllAndFlush(java.util.List.of(
                Top5Entry.builder().user(owner).content(ratedSeries).type(ContentType.SERIES)
                        .position(1).createdAt(now).updatedAt(now).build(),
                Top5Entry.builder().user(owner).content(unratedSeries).type(ContentType.SERIES)
                        .position(2).createdAt(now).updatedAt(now).build()));

        mockMvc.perform(getSummaryRequest(ownerUser, ownerUser.id()).param("type", "SERIES"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.top5[0].score").value(8))
                .andExpect(jsonPath("$.top5[0].hasWatched").value(false))
                .andExpect(jsonPath("$.top5[0].card.viewerState.myRating").value(8))
                .andExpect(jsonPath("$.top5[0].card.viewerState.currentRatingVersion")
                        .value(0))
                .andExpect(jsonPath("$.top5[0].card.viewerState.reviewsCount").value(nullValue()))
                .andExpect(jsonPath("$.top5[0].card.viewerState.reviewIds").value(nullValue()))
                .andExpect(jsonPath("$.top5[1].score").value(nullValue()))
                .andExpect(jsonPath("$.top5[1].card.viewerState.myRating").value(nullValue()))
                .andExpect(jsonPath("$.top5[1].card.viewerState.currentRatingVersion").value(nullValue()));

        mockMvc.perform(getSummaryRequest(visitor, ownerUser.id()).param("type", "SERIES"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.top5[0].score").value(8))
                .andExpect(jsonPath("$.top5[0].card.viewerState").value(nullValue()));
    }

    @Test
    @DisplayName("[getSummary] Should Return BadRequest - When Type Is Missing")
    void shouldReturnBadRequestWhenTypeIsMissing() throws Exception {
        RegisteredUser user = registerUser("summarynotype");

        mockMvc.perform(getSummaryRequest(user, user.id()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("type must be one of: MOVIE, SERIES"));
    }

    @Test
    @DisplayName("[getSummary] Should Return BadRequest - When Type Is Not MOVIE Or SERIES")
    void shouldReturnBadRequestWhenTypeIsNotMovieOrSeries() throws Exception {
        RegisteredUser user = registerUser("summarybadtype");

        mockMvc.perform(getSummaryRequest(user, user.id()).param("type", "EPISODE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("type must be one of: MOVIE, SERIES"));
    }

    @Test
    @DisplayName("[getSummary] Should Return NotFound - When Target User Does Not Exist")
    void shouldReturnNotFoundWhenTargetUserDoesNotExist() throws Exception {
        RegisteredUser viewer = registerUser("summarynotfound");

        mockMvc.perform(getSummaryRequest(viewer, UUID.randomUUID()).param("type", "MOVIE"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("User not found"));
    }

    @Test
    @DisplayName("[getSummary] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresent() throws Exception {
        RegisteredUser user = registerUser("summarynoauth");

        mockMvc.perform(get("/users/" + user.id() + "/summary").param("type", "MOVIE"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[getSummary] Should Return Forbidden - When Target Profile Is Private And Viewer Is Not An Accepted Follower")
    void shouldReturnForbiddenWhenTargetProfileIsPrivateAndViewerIsNotAnAcceptedFollower() throws Exception {
        RegisteredUser viewer = registerUser("summaryforbiddenviewer");
        RegisteredUser target = registerUser("summaryforbiddentarget", false);

        mockMvc.perform(getSummaryRequest(viewer, target.id()).param("type", "MOVIE"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This user profile is private"));
    }

    @Test
    @DisplayName("[getSummary] Should Return Ok - When Target Profile Is Private And Viewer Is An Accepted Follower")
    void shouldReturnOkWhenTargetProfileIsPrivateAndViewerIsAnAcceptedFollower() throws Exception {
        RegisteredUser viewer = registerUser("summaryacceptedviewer");
        RegisteredUser target = registerUser("summaryacceptedtarget", false);
        persistFollow(viewer.id(), target.id(), FollowStatus.ACCEPTED);

        mockMvc.perform(getSummaryRequest(viewer, target.id()).param("type", "MOVIE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.heroBackdropPath").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    @DisplayName("[getHomeSummary] Should Return Totals Computed From Persisted Diary Entries - When Called")
    void shouldReturnTotalsComputedFromPersistedDiaryEntriesWhenGettingHomeSummary() throws Exception {
        RegisteredUser user = registerUser("homesummaryok");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content movie = persistContent("550", ContentType.MOVIE, 139);
        Content episode = persistEpisode("1399", 1, 1, 55);
        persistEntry(entity, movie);
        persistEntry(entity, episode);

        mockMvc.perform(get("/users/" + user.id() + "/summary/home").cookie(user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalMinutesWatchedMovies").value(139))
                .andExpect(jsonPath("$.totalMinutesWatchedEpisodes").value(55))
                .andExpect(jsonPath("$.totalMoviesWatched").value(1))
                .andExpect(jsonPath("$.totalEpisodesWatched").value(1))
                .andExpect(jsonPath("$.distinctSeriesWatched").value(1))
                .andExpect(jsonPath("$.upcomingReleases").isArray())
                .andExpect(jsonPath("$.upcomingReleases").isEmpty());
    }

    @Test
    @DisplayName("[getHomeSummary] Should Serialize Upcoming Releases")
    void shouldSerializeUpcomingReleasesWhenCalendarReturnsEvents() throws Exception {
        RegisteredUser user = registerUser("homesummaryupcoming");
        CalendarEventDTO event = new CalendarEventDTO(
                LocalDate.of(2026, 10, 20),
                CalendarEventType.MOVIE,
                ReleaseStatus.UPCOMING,
                WatchStatus.UNWATCHED,
                java.util.Set.of(CalendarSource.WATCHLIST),
                new MovieCalendarContentDTO("550", "Movie 550", "/movie-550.jpg"));
        when(calendarService.getUpcoming(user.id(), 6)).thenReturn(java.util.List.of(event));

        mockMvc.perform(get("/users/" + user.id() + "/summary/home").cookie(user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.upcomingReleases").isArray())
                .andExpect(jsonPath("$.upcomingReleases[0].eventType").value("MOVIE"))
                .andExpect(jsonPath("$.upcomingReleases[0].date").value("2026-10-20"))
                .andExpect(jsonPath("$.upcomingReleases[0].content.tmdbId").value("550"))
                .andExpect(jsonPath("$.upcomingReleases[0].sources[0]").value("WATCHLIST"));
    }

    @Test
    @DisplayName("[getHomeSummary] Should Keep Recently Watched Row When Card Metadata Is Unavailable")
    void shouldKeepRecentlyWatchedRowWhenCardMetadataIsUnavailable() throws Exception {
        when(tmdbClient.getCardMetadata(any(), anyString())).thenReturn(new TmdbLookupResult.Unavailable<>());

        RegisteredUser user = registerUser("homesummarycardunavailable");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content movie = persistContent("home-card-unavail", ContentType.MOVIE, 139);
        persistEntry(entity, movie);

        mockMvc.perform(get("/users/" + user.id() + "/summary/home").cookie(user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recentlyWatched").isArray())
                .andExpect(jsonPath("$.recentlyWatched[0].content.tmdbId").value("home-card-unavail"))
                .andExpect(jsonPath("$.recentlyWatched[0].card").exists())
                .andExpect(jsonPath("$.recentlyWatched[0].card.previewStatus").value("PARTIAL"));
    }

    @Test
    @DisplayName("[getSummary] Should Keep Recent Activity Row When Card Metadata Is Unavailable")
    void shouldKeepRecentActivityRowWhenCardMetadataIsUnavailable() throws Exception {
        when(tmdbClient.getCardMetadata(any(), anyString())).thenReturn(new TmdbLookupResult.Unavailable<>());
        when(tmdbClient.getMovieFullDetails(anyString(), anyString())).thenReturn(new TmdbLookupResult.Unavailable<>());

        RegisteredUser user = registerUser("profilesummarycardunavailable");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content movie = persistContent("profile-card-unavail", ContentType.MOVIE, 139);
        persistEntry(entity, movie, 8, false);

        mockMvc.perform(getSummaryRequest(user, user.id()).param("type", "MOVIE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recentActivity").isArray())
                .andExpect(jsonPath("$.recentActivity[0].content.tmdbId").value("profile-card-unavail"))
                .andExpect(jsonPath("$.recentActivity[0].card").exists())
                .andExpect(jsonPath("$.recentActivity[0].card.previewStatus").value("UNAVAILABLE"));
    }

    @Test
    @DisplayName("[getAllTimeStats] Should Return Movie And Episode Watch Time Separately - When Called")
    void shouldReturnMovieAndEpisodeWatchTimeSeparatelyWhenGettingAllTimeStats() throws Exception {
        RegisteredUser user = registerUser("alltimesummaryok");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content movie = persistContent("550", ContentType.MOVIE, 139);
        Content episode = persistEpisode("1399", 1, 1, 55);
        persistEntry(entity, movie);
        persistEntry(entity, episode);

        mockMvc.perform(get("/users/" + user.id() + "/summary/all-time").cookie(user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalMinutesWatchedMovies").value(139))
                .andExpect(jsonPath("$.totalMinutesWatchedEpisodes").value(55));
    }

    @Test
    @DisplayName("[getAllTimeStatsEdition] Should Return Movie Aggregates - When Type Is Movie")
    void shouldReturnMovieAggregatesWhenAllTimeEditionTypeIsMovie() throws Exception {
        RegisteredUser user = registerUser("alltimeeditionmovie");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content movie = persistContent("550", ContentType.MOVIE, 139);
        persistEntry(entity, movie, 8, true);

        mockMvc.perform(get("/users/" + user.id() + "/summary/all-time/edition")
                        .param("type", "MOVIE")
                        .cookie(user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("MOVIE"))
                .andExpect(jsonPath("$.watchedCount").value(1))
                .andExpect(jsonPath("$.minutesWatched").value(139))
                .andExpect(jsonPath("$.totalTheaterVisits").value(1))
                .andExpect(jsonPath("$.ratingsDistribution[0].score").value(8))
                .andExpect(jsonPath("$.ratingsDistribution[0].count").value(1))
                .andExpect(jsonPath("$.mostLoggedContent[0].count").value(1))
                .andExpect(jsonPath("$.mostLoggedContent[0].card.previewStatus").value("PARTIAL"))
                .andExpect(jsonPath("$.topRated[0].card.previewStatus").value("PARTIAL"));

        verify(tmdbClient, never()).getMovieFullDetails(anyString(), anyString());
    }

    @Test
    @DisplayName("[getMonthInReview] Should Keep Ranking Rows And Totals When Card Metadata Is Unavailable")
    void shouldKeepMonthRankingRowsAndTotalsWhenCardMetadataIsUnavailable() throws Exception {
        RegisteredUser user = registerUser("monthreviewcardunavailable");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content movie = persistContent("month-review-card", ContentType.MOVIE, 139);
        persistEntryOn(entity, movie, 8, false, LocalDate.of(2026, 10, 15));

        mockMvc.perform(get("/users/" + user.id() + "/summary/month")
                        .param("type", "MOVIE")
                        .param("month", "2026-10")
                        .cookie(user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.watchCount").value(1))
                .andExpect(jsonPath("$.minutesWatched").value(139))
                .andExpect(jsonPath("$.recentWatched[0].card.previewStatus").value("PARTIAL"))
                .andExpect(jsonPath("$.topRated[0].card.previewStatus").value("PARTIAL"))
                .andExpect(jsonPath("$.topLongestMovies[0].tmdbId").value("month-review-card"))
                .andExpect(jsonPath("$.topLongestMovieCards[0].previewStatus").value("PARTIAL"));

        verify(tmdbClient, never()).getMovieFullDetails(anyString(), anyString());
    }

    @Test
    @DisplayName("[getYearInReview] Should Keep Runtime Ranking Rows When Card Metadata Is Unavailable")
    void shouldKeepYearRuntimeRankingRowsWhenCardMetadataIsUnavailable() throws Exception {
        RegisteredUser user = registerUser("yearreviewcardunavailable");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content movie = persistContent("year-review-card", ContentType.MOVIE, 181);
        persistEntry(entity, movie, 9, false);

        mockMvc.perform(get("/users/" + user.id() + "/summary/year")
                        .param("type", "MOVIE")
                        .param("year", "2026")
                        .cookie(user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.watchCount").value(1))
                .andExpect(jsonPath("$.minutesWatched").value(181))
                .andExpect(jsonPath("$.longestWatched[0].totalMinutesWatched").value(181))
                .andExpect(jsonPath("$.longestWatched[0].card.previewStatus").value("PARTIAL"))
                .andExpect(jsonPath("$.topRated[0].card.previewStatus").value("PARTIAL"));

        verify(tmdbClient, never()).getMovieFullDetails(anyString(), anyString());
    }

    @Test
    @DisplayName("[getAllTimeStatsEdition] Should Deduplicate Series Titles - When Type Is Series")
    void shouldDeduplicateSeriesTitlesWhenAllTimeEditionTypeIsSeries() throws Exception {
        RegisteredUser user = registerUser("alltimeeditionseries");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content series = persistSeries("1399");
        Content firstEpisode = persistEpisode("1399", 1, 1, 55);
        Content secondEpisode = persistEpisode("1399", 1, 2, 45);
        persistEntry(entity, firstEpisode, 9, false);
        persistEntry(entity, secondEpisode, 8, false);
        contentRatingRepository.saveAndFlush(ContentRating.builder()
                .userId(entity.getId())
                .contentId(series.getId())
                .contentType(ContentType.SERIES)
                .score(8)
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build());

        mockMvc.perform(get("/users/" + user.id() + "/summary/all-time/edition")
                        .param("type", "SERIES")
                        .cookie(user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("SERIES"))
                .andExpect(jsonPath("$.watchedCount").value(2))
                .andExpect(jsonPath("$.minutesWatched").value(100))
                .andExpect(jsonPath("$.mostLoggedContent[0].content.id").value(series.getId().toString()))
                .andExpect(jsonPath("$.mostLoggedContent[0].count").value(2))
                .andExpect(jsonPath("$.ratingsDistribution[0].score").value(8))
                .andExpect(jsonPath("$.ratingsDistribution[0].count").value(1));
    }

    @Test
    @DisplayName("[getAllTimeStatsEdition] Should Return BadRequest - When Type Is Missing")
    void shouldReturnBadRequestWhenAllTimeEditionTypeIsMissing() throws Exception {
        RegisteredUser user = registerUser("alltimeeditionnotype");

        mockMvc.perform(get("/users/" + user.id() + "/summary/all-time/edition")
                        .cookie(user.accessToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("type must be one of: MOVIE, SERIES"));
    }

    @Test
    @DisplayName("[getAllTimeStatsEdition] Should Return BadRequest - When Type Is Not Movie Or Series")
    void shouldReturnBadRequestWhenAllTimeEditionTypeIsNotMovieOrSeries() throws Exception {
        RegisteredUser user = registerUser("alltimeeditionbadtype");

        mockMvc.perform(get("/users/" + user.id() + "/summary/all-time/edition")
                        .param("type", "EPISODE")
                        .cookie(user.accessToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("type must be one of: MOVIE, SERIES"));
    }

    @Test
    @DisplayName("[getAllTimeStatsEdition] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenAllTimeEditionHasNoAccessTokenCookie() throws Exception {
        RegisteredUser user = registerUser("alltimeeditionnoauth");

        mockMvc.perform(get("/users/" + user.id() + "/summary/all-time/edition")
                        .param("type", "MOVIE"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[getAllTimeStatsEdition] Should Return Forbidden - When Target Profile Is Private")
    void shouldReturnForbiddenWhenAllTimeEditionTargetProfileIsPrivate() throws Exception {
        RegisteredUser viewer = registerUser("alltimeeditionviewer");
        RegisteredUser target = registerUser("alltimeeditionprivate", false);

        mockMvc.perform(get("/users/" + target.id() + "/summary/all-time/edition")
                        .param("type", "MOVIE")
                        .cookie(viewer.accessToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This user profile is private"));
    }

    @Test
    @DisplayName("[getAllTimeStatsEdition] Should Return Empty Movie Edition - When User Has No Entries")
    void shouldReturnEmptyMovieEditionWhenUserHasNoEntries() throws Exception {
        RegisteredUser user = registerUser("alltimeeditionempty");

        mockMvc.perform(get("/users/" + user.id() + "/summary/all-time/edition")
                        .param("type", "MOVIE")
                        .cookie(user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("MOVIE"))
                .andExpect(jsonPath("$.watchedCount").value(0))
                .andExpect(jsonPath("$.minutesWatched").value(0))
                .andExpect(jsonPath("$.totalTheaterVisits").value(0))
                .andExpect(jsonPath("$.ratingsDistribution").isEmpty());
    }

    @Test
    @DisplayName("[getHomeSummary] Should Return NotFound - When Target User Does Not Exist")
    void shouldReturnNotFoundWhenTargetUserDoesNotExistForHomeSummary() throws Exception {
        RegisteredUser viewer = registerUser("homesummarynotfound");

        mockMvc.perform(get("/users/" + UUID.randomUUID() + "/summary/home").cookie(viewer.accessToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("User not found"));
    }

    @Test
    @DisplayName("[getHomeSummary] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForHomeSummary() throws Exception {
        RegisteredUser user = registerUser("homesummarynoauth");

        mockMvc.perform(get("/users/" + user.id() + "/summary/home"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[getHomeSummary] Should Return Forbidden - When Target Profile Is Private And Viewer Is Not An Accepted Follower")
    void shouldReturnForbiddenWhenTargetProfileIsPrivateForHomeSummary() throws Exception {
        RegisteredUser viewer = registerUser("homesummaryforbiddenviewer");
        RegisteredUser target = registerUser("homesummaryforbiddentarget", false);

        mockMvc.perform(get("/users/" + target.id() + "/summary/home").cookie(viewer.accessToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This user profile is private"));
    }
}
