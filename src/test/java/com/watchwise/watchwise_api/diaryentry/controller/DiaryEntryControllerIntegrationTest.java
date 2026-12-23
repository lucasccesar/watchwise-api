package com.watchwise.watchwise_api.diaryentry.controller;

import com.watchwise_test.WatchwiseIntegrationTestApplication;
import com.jayway.jsonpath.JsonPath;
import com.watchwise.watchwise_api.auth.repository.RefreshTokenRepository;
import com.watchwise.watchwise_api.calendar.entity.CalendarScheduleCompleteness;
import com.watchwise.watchwise_api.calendar.repository.CalendarScheduleCompletenessRepository;
import com.watchwise.watchwise_api.common.security.CookieUtil;
import com.watchwise.watchwise_api.common.security.RequestThrottler;
import com.watchwise.watchwise_api.common.security.RequestThrottlerTestSupport;
import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvDisplayDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvFullDetails;
import com.watchwise.watchwise_api.content.dto.ContentRefCreationDTO;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.contentposter.repository.UserContentPosterRepository;
import com.watchwise.watchwise_api.contentrating.entity.ContentRating;
import com.watchwise.watchwise_api.contentrating.repository.ContentRatingRepository;
import com.watchwise.watchwise_api.contentreview.entity.ContentReview;
import com.watchwise.watchwise_api.contentreview.entity.ReviewContextKind;
import com.watchwise.watchwise_api.contentreview.entity.ReviewPublicationKind;
import com.watchwise.watchwise_api.contentreview.repository.ContentReviewRepository;
import com.watchwise.watchwise_api.diaryentry.entity.DiaryEntry;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryEntryCreationDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryEntryCreationResultDTO;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryRepository;
import com.watchwise.watchwise_api.diaryentry.service.DiaryEntryService;
import com.watchwise.watchwise_api.diarycompletion.entity.DiaryCompletionProjection;
import com.watchwise.watchwise_api.diarycompletion.entity.UserSeriesHistoryState;
import com.watchwise.watchwise_api.diarycompletion.repository.DiaryCompletionProjectionRepository;
import com.watchwise.watchwise_api.diarycompletion.repository.UserSeriesHistoryStateRepository;
import com.watchwise.watchwise_api.dropped.entity.DroppedEntry;
import com.watchwise.watchwise_api.dropped.repository.DroppedEntryRepository;
import com.watchwise.watchwise_api.follower.entity.Follower;
import com.watchwise.watchwise_api.follower.entity.FollowStatus;
import com.watchwise.watchwise_api.follower.repository.FollowerRepository;
import com.watchwise.watchwise_api.seriesprogress.entity.SeriesProgressMetadata;
import com.watchwise.watchwise_api.seriesprogress.entity.SeriesProgressSeasonMetadata;
import com.watchwise.watchwise_api.seriesprogress.repository.SeriesProgressMetadataRepository;
import com.watchwise.watchwise_api.seriesprogress.repository.SeriesProgressSeasonMetadataRepository;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.user.service.TestEmailConfirmationSender;
import com.watchwise.watchwise_api.user.service.TestRegistrationHelper;
import com.watchwise.watchwise_api.watchlist.repository.WatchlistEntryRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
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
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = WatchwiseIntegrationTestApplication.class)
@AutoConfigureMockMvc
@Testcontainers
class DiaryEntryControllerIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.docker.compose.enabled", () -> "false");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TestEmailConfirmationSender emailConfirmationSender;

    @Autowired
    private ContentRepository contentRepository;

    @Autowired
    private DiaryEntryRepository diaryEntryRepository;

    @Autowired
    private DiaryCompletionProjectionRepository diaryCompletionProjectionRepository;

    @Autowired
    private UserSeriesHistoryStateRepository userSeriesHistoryStateRepository;

    @Autowired
    private CalendarScheduleCompletenessRepository calendarScheduleCompletenessRepository;

    @Autowired
    private ContentRatingRepository contentRatingRepository;

    @Autowired
    private ContentReviewRepository contentReviewRepository;

    @Autowired
    private DiaryEntryService diaryEntryService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private UserContentPosterRepository userContentPosterRepository;

    @Autowired
    private WatchlistEntryRepository watchlistEntryRepository;

    @Autowired
    private DroppedEntryRepository droppedEntryRepository;

    @Autowired
    private SeriesProgressMetadataRepository seriesProgressMetadataRepository;

    @Autowired
    private SeriesProgressSeasonMetadataRepository seriesProgressSeasonMetadataRepository;

    @Autowired
    private FollowerRepository followerRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private RequestThrottler requestThrottler;

    @MockitoBean
    private TmdbClient tmdbClient;

    @BeforeEach
    void setUp() {
        userContentPosterRepository.deleteAll();
        diaryCompletionProjectionRepository.deleteAll();
        userSeriesHistoryStateRepository.deleteAll();
        calendarScheduleCompletenessRepository.deleteAll();
        diaryEntryRepository.deleteAll();
        contentReviewRepository.deleteAll();
        contentRatingRepository.deleteAll();
        watchlistEntryRepository.deleteAll();
        droppedEntryRepository.deleteAll();
        seriesProgressSeasonMetadataRepository.deleteAll();
        seriesProgressMetadataRepository.deleteAll();
        contentRepository.deleteAll();
        followerRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
        RequestThrottlerTestSupport.reset(requestThrottler);
        when(tmdbClient.getSeasonFullDetails(any(), any(), any())).thenAnswer(invocation ->
                foundSeasonWithEpisodeCount(invocation.getArgument(1, Integer.class), 3, "2020-01-01"));
        when(tmdbClient.getCalendarSeasonDetails(any(), any(), any())).thenAnswer(invocation -> {
            Integer seasonNumber = invocation.getArgument(1, Integer.class);
            return foundSeasonWithEpisodeCount(seasonNumber, 3, "2020-01-01");
        });
        when(tmdbClient.getTvFullDetails(any(), any())).thenAnswer(invocation ->
                foundTv(invocation.getArgument(0, String.class), 0, 3));
        when(tmdbClient.getTvFullDetails(eq("904"), any()))
                .thenReturn(foundTvWithRegularSeasons("904", 2, 2));
        when(tmdbClient.getSeasonFullDetails(eq("904"), eq(1), any()))
                .thenReturn(foundSeasonWithEpisodeCount(1, 2, "2020-01-01"));
        when(tmdbClient.getSeasonFullDetails(eq("904"), eq(2), any()))
                .thenReturn(foundSeasonWithEpisodeCount(2, 2, "2020-01-01"));
        when(tmdbClient.getCalendarSeasonDetails(eq("904"), eq(1), any()))
                .thenReturn(foundSeasonWithEpisodeCount(1, 2, "2020-01-01"));
        when(tmdbClient.getCalendarSeasonDetails(eq("904"), eq(2), any()))
                .thenReturn(foundSeasonWithEpisodeCount(2, 2, "2020-01-01"));
        lenient().when(tmdbClient.getMovieFullDetails(any(), any())).thenReturn(new TmdbLookupResult.Found<>(new TmdbMovieFullDetails(
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)));
        lenient().when(tmdbClient.getEpisodeFullDetails(any(), any(), any(), any())).thenReturn(new TmdbLookupResult.Found<>(new TmdbEpisodeFullDetails(
                null, null, null, null, null, null, null, null, null)));
    }

    private record RegisteredUser(UUID id, Cookie accessToken, Cookie csrfToken) {
    }

    private RegisteredUser registerUser(String username) throws Exception {
        return registerUser(username, true);
    }

    private RegisteredUser registerUser(String username, boolean isProfilePublic) throws Exception {
        TestRegistrationHelper.RegisteredTestUser registered = TestRegistrationHelper.register(
                mockMvc, userRepository, emailConfirmationSender,
                username, username, username + "@email.com", isProfilePublic);
        return new RegisteredUser(registered.id(), registered.accessToken(), registered.csrfToken());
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

    private MockHttpServletRequestBuilder getDiaryRequest(RegisteredUser viewer, UUID targetUserId) {
        return get("/users/" + targetUserId + "/diary").cookie(viewer.accessToken());
    }

    private MockHttpServletRequestBuilder getDiarySeriesOptionsRequest(RegisteredUser viewer, UUID targetUserId) {
        return get("/users/" + targetUserId + "/diary/series").cookie(viewer.accessToken());
    }

    private MockHttpServletRequestBuilder getSeriesInProgressRequest(RegisteredUser viewer, UUID targetUserId) {
        return get("/users/" + targetUserId + "/series-in-progress").cookie(viewer.accessToken());
    }

    private MockHttpServletRequestBuilder createRequest(RegisteredUser actor, String body) {
        return post("/diary")
                .cookie(actor.accessToken(), actor.csrfToken())
                .header("X-XSRF-TOKEN", actor.csrfToken().getValue())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private MockHttpServletRequestBuilder updateRequest(RegisteredUser actor, UUID diaryEntryId, String body) {
        return patch("/diary/" + diaryEntryId)
                .cookie(actor.accessToken(), actor.csrfToken())
                .header("X-XSRF-TOKEN", actor.csrfToken().getValue())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private MockHttpServletRequestBuilder deleteRequest(RegisteredUser actor, UUID diaryEntryId) {
        return delete("/diary/" + diaryEntryId)
                .cookie(actor.accessToken(), actor.csrfToken())
                .header("X-XSRF-TOKEN", actor.csrfToken().getValue());
    }

    private MockHttpServletRequestBuilder deleteAllForSeriesRequest(RegisteredUser actor, String seriesTmdbId) {
        return delete("/diary/series/" + seriesTmdbId)
                .cookie(actor.accessToken(), actor.csrfToken())
                .header("X-XSRF-TOKEN", actor.csrfToken().getValue());
    }

    private MockHttpServletRequestBuilder bulkRequest(RegisteredUser actor, String body) {
        return post("/diary/bulk")
                .cookie(actor.accessToken(), actor.csrfToken())
                .header("X-XSRF-TOKEN", actor.csrfToken().getValue())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private String creationBody(String tmdbId, Integer score) {
        String scoreField = score == null ? "" : (", \"score\": " + score);
        return """
                {
                    "content": { "tmdbId": "%s", "type": "MOVIE" }%s
                }
                """.formatted(tmdbId, scoreField);
    }

    private String creationBody(String tmdbId, String type, Boolean watchedInTheater) {
        return """
                {
                    "content": { "tmdbId": "%s", "type": "%s" },
                    "watchedInTheater": %s
                }
                """.formatted(tmdbId, type, watchedInTheater);
    }

    private String updateBody(Integer score) {
        return """
                {
                    "score": %s
                }
                """.formatted(score);
    }

    private String updateBody(String field, Object value) {
        String formattedValue = value instanceof String stringValue ? "\"" + stringValue + "\"" : String.valueOf(value);
        return """
                {
                    "%s": %s
                }
                """.formatted(field, formattedValue);
    }

    private String episodeBody(String seriesTmdbId, int seasonNumber, int episodeNumber, Boolean isSeasonFinale, Boolean isSeriesFinale) {
        return """
                {
                    "content": {
                        "type": "EPISODE",
                        "seriesTmdbId": "%s",
                        "seasonNumber": %d,
                        "episodeNumber": %d,
                        "isSeasonFinale": %s,
                        "isSeriesFinale": %s
                    }
                }
                """.formatted(seriesTmdbId, seasonNumber, episodeNumber, isSeasonFinale, isSeriesFinale);
    }

    private DiaryEntry persistEntry(User user, Content content) {
        return persistEntry(user, content, null, 1);
    }

    private DiaryEntry persistEntry(User user, Content content, Integer score, int watchNumber) {
        return persistEntry(user, content, score, watchNumber, null);
    }

    private DiaryEntry persistEntry(User user, Content content, Integer score, int watchNumber, String comment) {
        LocalDateTime now = LocalDateTime.now();
        return diaryEntryRepository.save(DiaryEntry.builder()
                .user(user)
                .content(content)
                .score(score)
                .comment(comment)
                .watchNumber(watchNumber)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private Content persistContent(String tmdbId, ContentType type) {
        LocalDateTime now = LocalDateTime.now();
        return contentRepository.save(Content.builder()
                .tmdbId(tmdbId)
                .type(type)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private Content persistEpisode(String seriesTmdbId, int seasonNumber, int episodeNumber,
            Boolean isSeasonFinale, Boolean isSeriesFinale) {
        LocalDateTime now = LocalDateTime.now();
        return contentRepository.save(Content.builder()
                .seriesTmdbId(seriesTmdbId)
                .seasonNumber(seasonNumber)
                .episodeNumber(episodeNumber)
                .isSeasonFinale(isSeasonFinale)
                .isSeriesFinale(isSeriesFinale)
                .type(ContentType.EPISODE)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private Content persistSeries(String seriesTmdbId) {
        return persistContent(seriesTmdbId, ContentType.SERIES);
    }

    private void persistDiarySeriesFixtures(User user) {
        Content episode1399 = persistEpisode("1399", 1, 1, null, null);
        Content episode1396 = persistEpisode("1396", 1, 1, null, null);
        Content movie = persistContent("550", ContentType.MOVIE);

        persistEntry(user, episode1399, 10, 1);
        persistEntry(user, episode1399, 9, 2);
        persistEntry(user, episode1396, 10, 1);
        persistEntry(user, movie, 10, 1);
    }

    private TmdbLookupResult<TmdbTvFullDetails> foundTvWithTitle(String seriesTmdbId, String title) {
        return new TmdbLookupResult.Found<>(new TmdbTvFullDetails(
                seriesTmdbId, title, null, null, null, null, null, List.of(), List.of(), List.of(), List.of(), List.of(),
                null, null, null, null, null, null, List.of(), null, null));
    }

    private Content persistEpisodeWithRuntime(String seriesTmdbId, int seasonNumber, int episodeNumber,
            Integer runtimeMinutes) {
        LocalDateTime now = LocalDateTime.now();
        return contentRepository.save(Content.builder()
                .seriesTmdbId(seriesTmdbId)
                .seasonNumber(seasonNumber)
                .episodeNumber(episodeNumber)
                .runtimeMinutes(runtimeMinutes)
                .type(ContentType.EPISODE)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private void persistFreshSnapshot(String seriesTmdbId, int releasedEpisodes, int totalRuntime,
            int seasonNumber, int seasonRuntime) {
        persistSnapshot(seriesTmdbId, releasedEpisodes, totalRuntime, seasonNumber,
                LocalDate.now(), LocalDateTime.now(), LocalDateTime.now());
    }

    private void persistSnapshot(String seriesTmdbId, int releasedEpisodes, Integer totalRuntime,
            int seasonNumber, LocalDate lastReleasedDate, LocalDateTime refreshedAt, LocalDateTime runtimeVerifiedAt) {
        seriesProgressMetadataRepository.saveAndFlush(SeriesProgressMetadata.builder()
                .seriesTmdbId(seriesTmdbId)
                .regularReleasedEpisodeCount(releasedEpisodes)
                .totalKnownRuntime(totalRuntime)
                .knownRuntimeEpisodeCount(totalRuntime == null ? 0 : releasedEpisodes)
                .lastReleasedEpisodeDate(lastReleasedDate)
                .refreshedAt(refreshedAt)
                .runtimeVerifiedAt(runtimeVerifiedAt)
                .build());
        seriesProgressSeasonMetadataRepository.saveAndFlush(SeriesProgressSeasonMetadata.builder()
                .seriesTmdbId(seriesTmdbId)
                .seasonNumber(seasonNumber)
                .regularReleasedEpisodeCount(releasedEpisodes)
                .totalKnownRuntime(totalRuntime)
                .knownRuntimeEpisodeCount(totalRuntime == null ? 0 : releasedEpisodes)
                .lastReleasedEpisodeDate(lastReleasedDate)
                .refreshedAt(refreshedAt)
                .build());
    }

    private TmdbLookupResult<TmdbTvFullDetails> foundTv(String seriesTmdbId, int specialsEpisodeCount,
            int regularEpisodeCount) {
        return new TmdbLookupResult.Found<>(new TmdbTvFullDetails(
                seriesTmdbId, null, null, null, null, null, null, null, null, null, null,
                List.of(
                        new TmdbSeasonSummary(0, "Specials", null, null, specialsEpisodeCount, null),
                        new TmdbSeasonSummary(1, "Season 1", null, null, regularEpisodeCount, null)),
                null, null, null, null, null, null, null, null, null, null));
    }

    private TmdbLookupResult<TmdbTvDisplayDetails> foundDisplayTv(
            String seriesTmdbId, int specialsEpisodeCount, int regularEpisodeCount) {
        return new TmdbLookupResult.Found<>(new TmdbTvDisplayDetails(
                seriesTmdbId, null, null, null, null,
                List.of(
                        new TmdbSeasonSummary(0, "Specials", null, null, specialsEpisodeCount, null),
                        new TmdbSeasonSummary(1, "Season 1", null, null, regularEpisodeCount, null))));
    }

    private TmdbLookupResult<TmdbSeasonFullDetails> foundSeason(int seasonNumber, TmdbEpisodeSummary... episodes) {
        return new TmdbLookupResult.Found<>(new TmdbSeasonFullDetails(
                null, null, null, null, null, seasonNumber, List.of(episodes), null, null));
    }

    private TmdbLookupResult<TmdbTvFullDetails> foundTvWithRegularSeasons(String seriesTmdbId, int... episodeCounts) {
        List<TmdbSeasonSummary> seasons = IntStream.range(0, episodeCounts.length)
                .mapToObj(index -> new TmdbSeasonSummary(
                        index + 1, "Season " + (index + 1), null, null, episodeCounts[index], null))
                .toList();
        return new TmdbLookupResult.Found<>(new TmdbTvFullDetails(
                seriesTmdbId, null, null, null, null, null, null, null, null, null, null,
                seasons, null, null, null, null, null, null, null, null, null, null));
    }

    private TmdbLookupResult<TmdbSeasonFullDetails> foundSeasonWithEpisodeCount(
            int seasonNumber, int episodeCount, String releaseDate) {
        List<TmdbEpisodeSummary> episodes = IntStream.rangeClosed(1, episodeCount)
                .mapToObj(number -> new TmdbEpisodeSummary(number, null, null, releaseDate, 45, null, null))
                .toList();
        return new TmdbLookupResult.Found<>(new TmdbSeasonFullDetails(
                null, null, null, null, null, seasonNumber, episodes, null, null));
    }

    private void persistSortedSeries(User user, String seriesTmdbId, LocalDate watchedDate,
            LocalDate releasedDate, int watchedEpisode, int runtimeMinutes, int releasedEpisodes, int totalRuntime) {
        Content episode = persistEpisodeWithRuntime(seriesTmdbId, 1, watchedEpisode, runtimeMinutes);
        DiaryEntry entry = persistEntry(user, episode);
        entry.setWatchedDate(watchedDate);
        diaryEntryRepository.save(entry);
        persistSnapshot(seriesTmdbId, releasedEpisodes, totalRuntime, 1,
                releasedDate, LocalDateTime.now(), LocalDateTime.now());
    }

    private Content persistSeason(String seriesTmdbId, int seasonNumber, Boolean isSeriesFinale) {
        LocalDateTime now = LocalDateTime.now();
        return contentRepository.save(Content.builder()
                .seriesTmdbId(seriesTmdbId)
                .seasonNumber(seasonNumber)
                .isSeriesFinale(isSeriesFinale)
                .type(ContentType.SEASON)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    // ---------- GET /users/{userId}/diary ----------

    @Test
    @DisplayName("[getDiaryEntry] Should Return Enriched Entry - When Owner Reads It")
    void shouldReturnEnrichedEntryWhenOwnerReadsIt() throws Exception {
        RegisteredUser user = registerUser("getdiaryentryowner");
        User entity = userRepository.findById(user.id()).orElseThrow();
        DiaryEntry entry = persistEntry(entity, persistContent("550", ContentType.MOVIE));

        mockMvc.perform(get("/diary/" + entry.getId()).cookie(user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(entry.getId().toString()))
                .andExpect(jsonPath("$.commentsCount").value(0))
                .andExpect(jsonPath("$.likedByMe").value(false));
    }

    @Test
    @DisplayName("[getDiaryDailySummary] Should Aggregate Plays And Minutes - When Entries Match The Range")
    void shouldAggregatePlaysAndMinutesWhenEntriesMatchDailySummaryRange() throws Exception {
        RegisteredUser user = registerUser("getdiarydailysummary");
        User entity = userRepository.findById(user.id()).orElseThrow();
        LocalDate watchedDate = LocalDate.of(2026, 9, 22);
        Content movie = contentRepository.save(Content.builder()
                .tmdbId("550")
                .type(ContentType.MOVIE)
                .runtimeMinutes(120)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build());
        Content episode = persistEpisodeWithRuntime("1399", 1, 1, 45);
        DiaryEntry movieEntry = persistEntry(entity, movie);
        movieEntry.setWatchedDate(watchedDate);
        diaryEntryRepository.save(movieEntry);
        DiaryEntry episodeEntry = persistEntry(entity, episode);
        episodeEntry.setWatchedDate(watchedDate);
        diaryEntryRepository.saveAndFlush(episodeEntry);

        mockMvc.perform(get("/users/" + user.id() + "/diary/daily-summary")
                        .cookie(user.accessToken())
                        .param("dateFrom", watchedDate.toString())
                        .param("dateTo", watchedDate.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].date").value(watchedDate.toString()))
                .andExpect(jsonPath("$[0].plays").value(2))
                .andExpect(jsonPath("$[0].totalMinutes").value(165));
    }

    @Test
    @DisplayName("[getDiaryEntries] Should Return The Entries Most Recently Created First - When Entries Exist")
    void shouldReturnTheEntriesMostRecentlyCreatedFirstWhenEntriesExist() throws Exception {
        RegisteredUser user = registerUser("getdiaryok");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content fightClub = persistContent("550", ContentType.MOVIE);
        Content pulpFiction = persistContent("680", ContentType.MOVIE);
        DiaryEntry older = persistEntry(entity, fightClub);
        older.setCreatedAt(LocalDateTime.now().minusDays(1));
        diaryEntryRepository.save(older);
        persistEntry(entity, pulpFiction);

        mockMvc.perform(getDiaryRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].content.tmdbId").value("680"))
                .andExpect(jsonPath("$.content[0].card.type").value("MOVIE"))
                .andExpect(jsonPath("$.content[0].card.previewStatus").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.content[1].content.tmdbId").value("550"))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    @DisplayName("[getDiaryEntries] Should Return Empty Content - When User Has No Entries")
    void shouldReturnEmptyContentWhenUserHasNoEntries() throws Exception {
        RegisteredUser user = registerUser("getdiaryempty");

        mockMvc.perform(getDiaryRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    @DisplayName("[getDiaryEntries] Should Only Return Entries Watched In The Given Year - When Year Is Provided")
    void shouldOnlyReturnEntriesWatchedInTheGivenYearWhenYearIsProvided() throws Exception {
        RegisteredUser user = registerUser("getdiaryyear");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content fightClub = persistContent("550", ContentType.MOVIE);
        Content pulpFiction = persistContent("680", ContentType.MOVIE);
        DiaryEntry watchedIn2023 = persistEntry(entity, fightClub);
        watchedIn2023.setWatchedDate(LocalDate.of(2023, 5, 1));
        diaryEntryRepository.save(watchedIn2023);
        DiaryEntry watchedIn2024 = persistEntry(entity, pulpFiction);
        watchedIn2024.setWatchedDate(LocalDate.of(2024, 5, 1));
        diaryEntryRepository.save(watchedIn2024);

        mockMvc.perform(getDiaryRequest(user, user.id()).param("year", "2024"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].content.tmdbId").value("680"));
    }

    @Test
    @DisplayName("[getDiaryEntries] Should Only Return Entries Of The Given Type - When Type Is Provided")
    void shouldOnlyReturnEntriesOfTheGivenTypeWhenTypeIsProvided() throws Exception {
        RegisteredUser user = registerUser("getdiarytype");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content movie = persistContent("550", ContentType.MOVIE);
        Content episode = contentRepository.save(Content.builder()
                .seriesTmdbId("1399").seasonNumber(1).episodeNumber(1).type(ContentType.EPISODE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        persistEntry(entity, movie);
        persistEntry(entity, episode);

        mockMvc.perform(getDiaryRequest(user, user.id()).param("type", "EPISODE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].content.type").value("EPISODE"));
    }

    @Test
    @DisplayName("[rawDiaryFilters] Should Direct Series And Season Filters To Diary View - When Requested")
    void shouldDirectSeriesAndSeasonFiltersToDiaryViewWhenRequested() throws Exception {
        RegisteredUser user = registerUser("rawdiaryfilterredirect");

        mockMvc.perform(getDiaryRequest(user, user.id()).param("type", "SERIES"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "Raw diary filters only support MOVIE or EPISODE; use /diary/view for derived SERIES and SEASON completions"));

        mockMvc.perform(get("/users/{userId}/diary/daily-summary", user.id())
                        .cookie(user.accessToken())
                        .param("type", "SEASON"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "Raw diary filters only support MOVIE or EPISODE; use /diary/view for derived SERIES and SEASON completions"));
    }

    @Test
    @DisplayName("[getDiaryEntries] Should Only Return Entries With A Review - When HasReview Is True")
    void shouldOnlyReturnEntriesWithAReviewWhenHasReviewIsTrue() throws Exception {
        RegisteredUser user = registerUser("getdiaryhasreview");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content withReview = persistContent("550", ContentType.MOVIE);
        Content withoutReview = persistContent("680", ContentType.MOVIE);
        DiaryEntry reviewedEntry = persistEntry(entity, withReview);
        reviewedEntry.setComment("Great movie");
        diaryEntryRepository.save(reviewedEntry);
        persistEntry(entity, withoutReview);

        mockMvc.perform(getDiaryRequest(user, user.id()).param("hasReview", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].content.tmdbId").value("550"));
    }

    @Test
    @DisplayName("[getDiaryEntries] Should Return BadRequest - When Year Is Combined With DateFrom")
    void shouldReturnBadRequestWhenYearIsCombinedWithDateFrom() throws Exception {
        RegisteredUser user = registerUser("getdiaryyeardatefrom");

        mockMvc.perform(getDiaryRequest(user, user.id()).param("year", "2024").param("dateFrom", "2024-06-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("year cannot be combined with dateFrom/dateTo"));
    }

    @Test
    @DisplayName("[getDiaryEntries] Should Return NotFound - When Target User Does Not Exist")
    void shouldReturnNotFoundWhenTargetUserDoesNotExist() throws Exception {
        RegisteredUser viewer = registerUser("getdiarynotfound");

        mockMvc.perform(getDiaryRequest(viewer, UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("User not found"));
    }

    @Test
    @DisplayName("[getDiaryEntries] Should Return BadRequest - When Year Is Out Of Range")
    void shouldReturnBadRequestWhenYearIsOutOfRange() throws Exception {
        RegisteredUser user = registerUser("getdiaryinvalidyear");

        mockMvc.perform(getDiaryRequest(user, user.id()).param("year", "2147483647"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[getDiaryEntries] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForGet() throws Exception {
        RegisteredUser user = registerUser("getdiarynoauth");

        mockMvc.perform(get("/users/" + user.id() + "/diary"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[getDiaryEntries] Should Return Forbidden - When Target Profile Is Private And Viewer Is Not An Accepted Follower")
    void shouldReturnForbiddenWhenTargetProfileIsPrivateAndViewerIsNotAnAcceptedFollower() throws Exception {
        RegisteredUser viewer = registerUser("getdiaryforbiddenviewer");
        RegisteredUser target = registerUser("getdiaryforbiddentarget", false);

        mockMvc.perform(getDiaryRequest(viewer, target.id()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This user profile is private"));
    }

    @Test
    @DisplayName("[getDiaryEntries] Should Return Entries - When Target Profile Is Private And Viewer Is An Accepted Follower")
    void shouldReturnEntriesWhenTargetProfileIsPrivateAndViewerIsAnAcceptedFollower() throws Exception {
        RegisteredUser viewer = registerUser("getdiaryacceptedviewer");
        RegisteredUser target = registerUser("getdiaryacceptedtarget", false);
        persistFollow(viewer.id(), target.id(), FollowStatus.ACCEPTED);

        mockMvc.perform(getDiaryRequest(viewer, target.id()))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("[getDiaryEntries] Should Return Entries - When Target Profile Is Private And Viewer Is The Target Themselves")
    void shouldReturnEntriesWhenTargetProfileIsPrivateAndViewerIsTheTargetThemselves() throws Exception {
        RegisteredUser target = registerUser("getdiaryselftarget", false);

        mockMvc.perform(getDiaryRequest(target, target.id()))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("[getDiaryEntries] Should Filter Episode Events By Series And Exact Score - When Both Filters Are Provided")
    void shouldFilterEpisodeEventsBySeriesAndExactScoreWhenBothFiltersAreProvided() throws Exception {
        RegisteredUser user = registerUser("getdiaryseriesandscore");
        User entity = userRepository.findById(user.id()).orElseThrow();
        persistDiarySeriesFixtures(entity);

        mockMvc.perform(getDiaryRequest(user, user.id())
                        .param("seriesTmdbId", "1399")
                        .param("score", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].content.type").value("EPISODE"))
                .andExpect(jsonPath("$.content[0].content.seriesTmdbId").value("1399"))
                .andExpect(jsonPath("$.content[0].score").value(10));
    }

    @Test
    @DisplayName("[getDiarySeriesOptions] Should Map Titles And Count Episode Events - When Entries Exist")
    void shouldMapTitlesAndCountEpisodeEventsWhenEntriesExist() throws Exception {
        RegisteredUser user = registerUser("getdiaryseriesoptions");
        User entity = userRepository.findById(user.id()).orElseThrow();
        entity.setPreferredLanguage("pt-BR");
        userRepository.save(entity);
        persistDiarySeriesFixtures(entity);
        when(tmdbClient.getTvFullDetails("1399", "pt-BR"))
                .thenReturn(foundTvWithTitle("1399", "The Office"));
        when(tmdbClient.getTvFullDetails("1396", "pt-BR"))
                .thenReturn(foundTvWithTitle("1396", "Freaks and Geeks"));

        mockMvc.perform(getDiarySeriesOptionsRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].seriesTmdbId").value("1399"))
                .andExpect(jsonPath("$[0].title").value("The Office"))
                .andExpect(jsonPath("$[0].entriesCount").value(2))
                .andExpect(jsonPath("$[1].seriesTmdbId").value("1396"))
                .andExpect(jsonPath("$[1].title").value("Freaks and Geeks"))
                .andExpect(jsonPath("$[1].entriesCount").value(1));
    }

    @Test
    @DisplayName("[getDiarySeriesOptions] Should Return A Null Title - When TMDB Reports NotFound")
    void shouldReturnNullTitleWhenTmdbReportsNotFoundForDiarySeriesOption() throws Exception {
        RegisteredUser user = registerUser("getdiaryseriesnotfound");
        User entity = userRepository.findById(user.id()).orElseThrow();
        persistEntry(entity, persistEpisode("1399", 1, 1, null, null), 10, 1);
        when(tmdbClient.getTvFullDetails("1399", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(new TmdbLookupResult.NotFound<>());

        mockMvc.perform(getDiarySeriesOptionsRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].seriesTmdbId").value("1399"))
                .andExpect(jsonPath("$[0].title").value(nullValue()))
                .andExpect(jsonPath("$[0].entriesCount").value(1));
    }

    @Test
    @DisplayName("[getDiarySeriesOptions] Should Return BadGateway - When TMDB Is Unavailable")
    void shouldReturnBadGatewayWhenTmdbIsUnavailableForDiarySeriesOptions() throws Exception {
        RegisteredUser user = registerUser("getdiaryseriesunavailable");
        User entity = userRepository.findById(user.id()).orElseThrow();
        persistEntry(entity, persistEpisode("1399", 1, 1, null, null), 10, 1);
        when(tmdbClient.getTvFullDetails("1399", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(new TmdbLookupResult.Unavailable<>());

        mockMvc.perform(getDiarySeriesOptionsRequest(user, user.id()))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("TMDB is currently unavailable"));
    }

    @Test
    @DisplayName("[getDiaryEntries] Should Return BadRequest - When Score Is Outside The Allowed Range")
    void shouldReturnBadRequestWhenScoreIsOutsideTheAllowedRange() throws Exception {
        RegisteredUser user = registerUser("getdiaryinvalidscore");

        mockMvc.perform(getDiaryRequest(user, user.id()).param("score", "11"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("score must be between 1 and 10"));
    }

    @Test
    @DisplayName("[getDiaryEntries] Should Return BadRequest - When Series Id Is Blank")
    void shouldReturnBadRequestWhenSeriesIdIsBlank() throws Exception {
        RegisteredUser user = registerUser("getdiaryblankseriesid");

        mockMvc.perform(getDiaryRequest(user, user.id()).param("seriesTmdbId", "   "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("seriesTmdbId cannot be blank"));
    }

    @Test
    @DisplayName("[getDiarySeriesOptions] Should Return NotFound - When Target User Does Not Exist")
    void shouldReturnNotFoundWhenTargetUserDoesNotExistForDiarySeriesOptions() throws Exception {
        RegisteredUser viewer = registerUser("getdiaryseriesmissinguser");

        mockMvc.perform(getDiarySeriesOptionsRequest(viewer, UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("User not found"));
    }

    @Test
    @DisplayName("[getDiarySeriesOptions] Should Return Forbidden - When Target Profile Is Private")
    void shouldReturnForbiddenWhenTargetProfileIsPrivateForDiarySeriesOptions() throws Exception {
        RegisteredUser viewer = registerUser("getdiaryseriesprivateviewer");
        RegisteredUser target = registerUser("getdiaryseriesprivatetarget", false);

        mockMvc.perform(getDiarySeriesOptionsRequest(viewer, target.id()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This user profile is private"));
    }

    @Test
    @DisplayName("[getDiarySeriesOptions] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForDiarySeriesOptions() throws Exception {
        RegisteredUser user = registerUser("getdiaryseriesnoauth");

        mockMvc.perform(get("/users/" + user.id() + "/diary/series"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldSelectFirstPageAfterColdSnapshotMovesRecentlyWatchedSeriesToCompleted() throws Exception {
        RegisteredUser user = registerUser("progresscoldpageorder");
        User entity = userRepository.findById(user.id()).orElseThrow();
        DiaryEntry older = persistEntry(entity, persistEpisodeWithRuntime("progress-still-open", 1, 1, 20));
        older.setWatchedDate(LocalDate.now().minusDays(1));
        diaryEntryRepository.saveAndFlush(older);
        persistEntry(entity, persistEpisodeWithRuntime("progress-completed", 1, 1, 20));
        persistFreshSnapshot("progress-still-open", 3, 60, 1, 20);
        when(tmdbClient.getTvFullDetails("progress-completed", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(foundTv("progress-completed", 1, 1));
        when(tmdbClient.getSeasonFullDetails("progress-completed", 1, TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(foundSeason(1, new TmdbEpisodeSummary(1, null, null,
                        LocalDate.now().minusDays(1).toString(), 20, null, null)));

        mockMvc.perform(getSeriesInProgressRequest(user, user.id()).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].seriesTmdbId").value("progress-still-open"))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.aggregate.totalReleasedEpisodeCount").value(4))
                .andExpect(jsonPath("$.aggregate.watchedEpisodeCount").value(2));
        assertThat(seriesProgressMetadataRepository.findById("progress-completed"))
                .hasValueSatisfying(snapshot -> assertThat(snapshot.getRegularReleasedEpisodeCount()).isEqualTo(1));
        mockMvc.perform(getSeriesInProgressRequest(user, user.id()).param("size", "1").param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].seriesTmdbId").value("progress-completed"))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.aggregate.totalReleasedEpisodeCount").value(4));
    }

    @Test
    void shouldKeepHomeNextEpisodeOrderAndUpdateProgressAfterAnotherWatch() throws Exception {
        RegisteredUser user = registerUser("homeprogresscandidates");
        User entity = userRepository.findById(user.id()).orElseThrow();
        var home = get("/users/" + user.id() + "/summary/home").cookie(user.accessToken());
        mockMvc.perform(home).andExpect(status().isOk())
                .andExpect(jsonPath("$.nextEpisodes.length()").value(0));

        when(tmdbClient.getCardMetadata(any(), any())).thenReturn(new TmdbLookupResult.NotFound<>());
        LocalDate available = LocalDate.now().minusDays(2);
        for (String series : List.of("home-progress-older", "home-progress-recent")) {
            when(tmdbClient.getTvFullDetails(eq(series), any())).thenReturn(foundTv(series, 1, 3));
            when(tmdbClient.getSeasonFullDetails(eq(series), eq(1), any()))
                    .thenReturn(foundSeason(1, IntStream.rangeClosed(1, 3)
                            .mapToObj(n -> new TmdbEpisodeSummary(n, null, "Episode " + n,
                                    available.toString(), 20, null, null))
                            .toArray(TmdbEpisodeSummary[]::new)));
            when(tmdbClient.getTvDisplayDetails(eq(series), any()))
                    .thenReturn(foundDisplayTv(series, 1, 3));
            when(tmdbClient.getSeasonEpisodeDetails(eq(series), eq(1), any()))
                    .thenReturn(foundSeason(1, IntStream.rangeClosed(1, 3)
                            .mapToObj(n -> new TmdbEpisodeSummary(n, null, "Episode " + n,
                                    available.toString(), 20, null, null))
                            .toArray(TmdbEpisodeSummary[]::new)));
            persistFreshSnapshot(series, 3, 60, 1, 20);
        }
        DiaryEntry older = persistEntry(entity, persistEpisodeWithRuntime("home-progress-older", 1, 1, 20));
        older.setWatchedDate(LocalDate.now().minusDays(1));
        diaryEntryRepository.saveAndFlush(older);
        persistEntry(entity, persistEpisodeWithRuntime("home-progress-recent", 1, 1, 20));

        mockMvc.perform(home).andExpect(status().isOk())
                .andExpect(jsonPath("$.nextEpisodes.length()").value(2))
                .andExpect(jsonPath("$.nextEpisodes[0].seriesTmdbId").value("home-progress-recent"))
                .andExpect(jsonPath("$.nextEpisodes[0].maxEpisodeNumber").value(2))
                .andExpect(jsonPath("$.nextEpisodes[0].watchedPercentage").value(100.0 / 3))
                .andExpect(jsonPath("$.nextEpisodes[1].seriesTmdbId").value("home-progress-older"));

        persistEntry(entity, persistEpisodeWithRuntime("home-progress-older", 1, 2, 20));
        mockMvc.perform(home).andExpect(status().isOk())
                .andExpect(jsonPath("$.nextEpisodes.length()").value(2))
                .andExpect(jsonPath("$.nextEpisodes[0].seriesTmdbId").value("home-progress-older"))
                .andExpect(jsonPath("$.nextEpisodes[0].maxEpisodeNumber").value(3))
                .andExpect(jsonPath("$.nextEpisodes[0].watchedEpisodeCount").value(2))
                .andExpect(jsonPath("$.nextEpisodes[0].watchedPercentage").value(200.0 / 3))
                .andExpect(jsonPath("$.nextEpisodes[1].seriesTmdbId").value("home-progress-recent"));
    }


    @Test
    void shouldHideProgressAndHomeSummaryAcrossABlock() throws Exception {
        RegisteredUser owner = registerUser("progressblockowner");
        RegisteredUser visitor = registerUser("progressblockvisitor");

        mockMvc.perform(getSeriesInProgressRequest(visitor, owner.id()))
                .andExpect(status().isOk());
        mockMvc.perform(post("/users/me/blocked/" + visitor.id())
                        .cookie(owner.accessToken(), owner.csrfToken())
                        .header("X-XSRF-TOKEN", owner.csrfToken().getValue()))
                .andExpect(status().isNoContent());

        mockMvc.perform(getSeriesInProgressRequest(visitor, owner.id()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/users/" + owner.id() + "/summary/home").cookie(visitor.accessToken()))
                .andExpect(status().isNotFound());
    }


    // ---------- GET /users/{userId}/series-in-progress ----------

    @Test
    @DisplayName("[getSeriesInProgress] Should Return The Series - When User Watched An Episode But Has Not Completed It")
    void shouldReturnTheSeriesWhenUserWatchedAnEpisodeButHasNotCompletedIt() throws Exception {
        RegisteredUser user = registerUser("seriesinprogressok");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content firstEpisode = contentRepository.save(Content.builder()
                .seriesTmdbId("1399").seasonNumber(1).episodeNumber(1).type(ContentType.EPISODE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        Content secondEpisode = contentRepository.save(Content.builder()
                .seriesTmdbId("1399").seasonNumber(1).episodeNumber(2).type(ContentType.EPISODE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        Content episode = contentRepository.save(Content.builder()
                .seriesTmdbId("1399").seasonNumber(1).episodeNumber(3).type(ContentType.EPISODE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        Content specialEpisode = contentRepository.save(Content.builder()
                .seriesTmdbId("1399").seasonNumber(0).episodeNumber(1).type(ContentType.EPISODE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        persistEntry(entity, firstEpisode);
        persistEntry(entity, secondEpisode);
        persistEntry(entity, episode);
        persistEntry(entity, specialEpisode);
        when(tmdbClient.getTvFullDetails("1399", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbTvFullDetails(
                        "1399", null, null, null, null, null, null, null, null, null, null,
                        List.of(
                                new TmdbSeasonSummary(0, "Specials", null, null, 1, null),
                                new TmdbSeasonSummary(1, "Season 1", null, null, 10, null)),
                        null, null, null, null, 2, 11, null, null, null, null)));
        when(tmdbClient.getSeasonFullDetails("1399", 1, TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbSeasonFullDetails(
                        null, null, null, null, null, 1,
                        IntStream.rangeClosed(1, 10)
                                .mapToObj(episodeNumber -> new TmdbEpisodeSummary(
                                        episodeNumber, null, null, "2020-01-01", null, null, null))
                                .toList(),
                        null, null)));

        mockMvc.perform(getSeriesInProgressRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].seriesTmdbId").value("1399"))
                .andExpect(jsonPath("$.content[0].maxSeasonNumber").value(1))
                .andExpect(jsonPath("$.content[0].maxEpisodeNumber").value(3))
                .andExpect(jsonPath("$.content[0].watchedEpisodeCount").value(3))
                .andExpect(jsonPath("$.content[0].totalEpisodeCount").value(10))
                .andExpect(jsonPath("$.content[0].watchedPercentage").value(30.0))
                .andExpect(jsonPath("$.content[0].seasonProgress.length()").value(1))
                .andExpect(jsonPath("$.content[0].seasonProgress[0].seasonNumber").value(1))
                .andExpect(jsonPath("$.content[0].seasonProgress[0].watchedEpisodeCount").value(3))
                .andExpect(jsonPath("$.content[0].seasonProgress[0].totalEpisodeCount").value(10))
                .andExpect(jsonPath("$.content[0].seasonProgress[0].watchedPercentage").value(30.0));
    }

    @Test
    @DisplayName("[getSeriesInProgress] Should Return BadGateway - When TMDB Is Unavailable")
    void shouldReturnBadGatewayWhenTmdbIsUnavailableForSeriesInProgress() throws Exception {
        RegisteredUser user = registerUser("seriesinprogresstmdbunavailable");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content episode = contentRepository.save(Content.builder()
                .seriesTmdbId("1399").seasonNumber(1).episodeNumber(1).type(ContentType.EPISODE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        persistEntry(entity, episode);
        when(tmdbClient.getTvFullDetails("1399", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(new TmdbLookupResult.Unavailable<>());

        mockMvc.perform(getSeriesInProgressRequest(user, user.id()))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("TMDB is currently unavailable"));
    }

    @Test
    @DisplayName("[getSeriesInProgress] Should Return Empty Content - When User Has No Series In Progress")
    void shouldReturnEmptyContentWhenUserHasNoSeriesInProgress() throws Exception {
        RegisteredUser user = registerUser("seriesinprogressempty");

        mockMvc.perform(getSeriesInProgressRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    @DisplayName("[getSeriesInProgress] Should Include The Series - When User Already Completed It")
    void shouldIncludeTheSeriesWhenUserAlreadyCompletedIt() throws Exception {
        RegisteredUser user = registerUser("seriesinprogresscompleted");
        User entity = userRepository.findById(user.id()).orElseThrow();
        String seriesTmdbId = "completed-series";
        Content series = persistContent(seriesTmdbId, ContentType.SERIES);
        persistEntry(entity, persistEpisodeWithRuntime(seriesTmdbId, 1, 1, 45));
        persistEntry(entity, persistEpisodeWithRuntime(seriesTmdbId, 1, 2, 45));
        DiaryEntry anchor = persistEntry(entity, persistEpisodeWithRuntime(seriesTmdbId, 1, 3, 45));
        Instant validUntil = Instant.parse("2099-01-01T00:00:00Z");
        userSeriesHistoryStateRepository.saveAndFlush(UserSeriesHistoryState.builder()
                .id(new UserSeriesHistoryState.Key(user.id(), seriesTmdbId))
                .historyRevision(1L)
                .computedRevision(1L)
                .scheduleVersion(1L)
                .validUntil(validUntil)
                .build());
        diaryCompletionProjectionRepository.saveAndFlush(DiaryCompletionProjection.builder()
                .userId(user.id())
                .contentId(series.getId())
                .contentType(ContentType.SERIES)
                .watchNumber(1)
                .anchorDiaryEntryId(anchor.getId())
                .completedOn(LocalDate.now())
                .orderedAt(Instant.now())
                .historyRevision(1L)
                .scheduleVersion(1L)
                .validUntil(validUntil)
                .build());
        calendarScheduleCompletenessRepository.saveAndFlush(CalendarScheduleCompleteness.builder()
                .groupType(CalendarScheduleCompleteness.GroupType.SERIES)
                .seriesTmdbId(seriesTmdbId)
                .region(entity.getPreferredRegion())
                .language(entity.getPreferredLanguage())
                .expectedEpisodeCount(3)
                .complete(true)
                .lastCheckedAt(LocalDateTime.now())
                .scopeVersion(1L)
                .build());

        mockMvc.perform(getSeriesInProgressRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].seriesTmdbId").value(seriesTmdbId))
                .andExpect(jsonPath("$.content[0].watchedPercentage").value(100.0))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.aggregate.totalSeriesCount").value(1))
                .andExpect(jsonPath("$.aggregate.watchedEpisodeCount").value(3));
    }

    @Test
    @DisplayName("[getSeriesInProgress] Should Return NotFound - When Target User Does Not Exist")
    void shouldReturnNotFoundWhenTargetUserDoesNotExistForSeriesInProgress() throws Exception {
        RegisteredUser viewer = registerUser("seriesinprogressnotfound");

        mockMvc.perform(getSeriesInProgressRequest(viewer, UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("User not found"));
    }

    @Test
    @DisplayName("[getSeriesInProgress] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForSeriesInProgress() throws Exception {
        RegisteredUser user = registerUser("seriesinprogressnoauth");

        mockMvc.perform(get("/users/" + user.id() + "/series-in-progress"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[getSeriesInProgress] Should Return Forbidden - When Target Profile Is Private And Viewer Is Not An Accepted Follower")
    void shouldReturnForbiddenWhenTargetProfileIsPrivateAndViewerIsNotAnAcceptedFollowerForSeriesInProgress() throws Exception {
        RegisteredUser viewer = registerUser("seriesinprogressforbiddenviewer");
        RegisteredUser target = registerUser("seriesinprogressforbiddentarget", false);

        mockMvc.perform(getSeriesInProgressRequest(viewer, target.id()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This user profile is private"));
    }

    @Test
    @DisplayName("[getSeriesInProgress] Should Return Detailed Envelope And Global Aggregate Without Full Metadata Refresh - When Snapshots Are Fresh")
    void shouldReturnDetailedEnvelopeAndGlobalAggregateWithoutTmdbWhenSnapshotsAreFresh() throws Exception {
        RegisteredUser user = registerUser("seriesinprogressfreshsnapshot");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content firstEpisode = persistEpisodeWithRuntime("fresh-one", 1, 1, 40);
        Content secondEpisode = persistEpisodeWithRuntime("fresh-two", 1, 1, 20);
        DiaryEntry firstEntry = persistEntry(entity, firstEpisode);
        firstEntry.setWatchedDate(LocalDate.now().minusDays(1));
        diaryEntryRepository.save(firstEntry);
        DiaryEntry secondEntry = persistEntry(entity, secondEpisode);
        secondEntry.setWatchedDate(LocalDate.now());
        diaryEntryRepository.save(secondEntry);
        persistFreshSnapshot("fresh-one", 5, 100, 1, 40);
        persistFreshSnapshot("fresh-two", 3, 60, 1, 20);
        when(tmdbClient.getTvDisplayDetails("fresh-two", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(foundDisplayTv("fresh-two", 0, 3));
        when(tmdbClient.getSeasonEpisodeDetails("fresh-two", 1, TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(foundSeason(1,
                        new TmdbEpisodeSummary(1, null, "First", LocalDate.now().minusDays(1).toString(), 20, null, null),
                        new TmdbEpisodeSummary(2, null, "Second", LocalDate.now().toString(), 20, null, null),
                        new TmdbEpisodeSummary(3, null, "Third", LocalDate.now().toString(), 20, null, null)));

        mockMvc.perform(getSeriesInProgressRequest(user, user.id()).param("page", "1").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].seriesTmdbId").value("fresh-two"))
                .andExpect(jsonPath("$.content[0].watchedEpisodeCount").value(1))
                .andExpect(jsonPath("$.content[0].totalReleasedEpisodeCount").value(3))
                .andExpect(jsonPath("$.content[0].remainingEpisodeCount").value(2))
                .andExpect(jsonPath("$.content[0].remainingRuntimeMinutes").value(40))
                .andExpect(jsonPath("$.content[0].seasonProgress[0].seasonNumber").value(1))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.hasNext").value(true))
                .andExpect(jsonPath("$.aggregate.totalSeriesCount").value(2))
                .andExpect(jsonPath("$.aggregate.watchedEpisodeCount").value(2))
                .andExpect(jsonPath("$.aggregate.totalReleasedEpisodeCount").value(8))
                .andExpect(jsonPath("$.aggregate.remainingEpisodeCount").value(6))
                .andExpect(jsonPath("$.aggregate.remainingRuntimeMinutes").value(100));

        verify(tmdbClient, times(1)).getTvDisplayDetails("fresh-two", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE);
        verify(tmdbClient, never()).getTvFullDetails("fresh-two", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE);
        verify(tmdbClient, never()).getSeasonFullDetails(any(), any(), any());
    }

    @Test
    @DisplayName("[getSeriesInProgress] Should Hydrate Cold Snapshot And Exclude Specials And Future Episodes")
    void shouldHydrateColdSnapshotAndExcludeSpecialsAndFutureEpisodes() throws Exception {
        RegisteredUser user = registerUser("seriesinprogresscoldsnapshot");
        User entity = userRepository.findById(user.id()).orElseThrow();
        persistEntry(entity, persistEpisodeWithRuntime("cold-series", 1, 1, 45));
        when(tmdbClient.getTvFullDetails("cold-series", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(foundTv("cold-series", 1, 2));
        when(tmdbClient.getSeasonFullDetails("cold-series", 1, TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(foundSeason(1, new TmdbEpisodeSummary(1, null, null,
                        LocalDate.now().minusDays(1).toString(), 45, null, null),
                        new TmdbEpisodeSummary(2, null, null,
                                LocalDate.now().plusDays(1).toString(), 45, null, null)));
        when(tmdbClient.getTvDisplayDetails("cold-series", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(foundDisplayTv("cold-series", 1, 2));
        when(tmdbClient.getSeasonEpisodeDetails("cold-series", 1, TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(foundSeason(1, new TmdbEpisodeSummary(1, null, null,
                        LocalDate.now().minusDays(1).toString(), 45, null, null),
                        new TmdbEpisodeSummary(2, null, null,
                                LocalDate.now().plusDays(1).toString(), 45, null, null)));

        mockMvc.perform(getSeriesInProgressRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].totalReleasedEpisodeCount").value(1))
                .andExpect(jsonPath("$.content[0].seasonProgress.length()").value(0))
                .andExpect(jsonPath("$.content[0].completedSeasonProgress.length()").value(1))
                .andExpect(jsonPath("$.content[0].completedSeasonProgress[0].seasonNumber").value(1))
                .andExpect(jsonPath("$.content[0].completedSeasonProgress[0].totalEpisodeCount").value(1))
                .andExpect(jsonPath("$.content[0].completedSeasonProgress[0].watchedPercentage").value(100.0))
                .andExpect(jsonPath("$.content[0].nextEpisode.episodeNumber").value(2))
                .andExpect(jsonPath("$.content[0].nextEpisode.availableToWatch").value(false));

        verify(tmdbClient, times(1)).getTvFullDetails("cold-series", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE);
        verify(tmdbClient, times(1)).getSeasonFullDetails("cold-series", 1, TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE);
        verify(tmdbClient, times(1)).getTvDisplayDetails("cold-series", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE);
        verify(tmdbClient, times(1)).getSeasonEpisodeDetails("cold-series", 1, TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE);
        verify(tmdbClient, never()).getSeasonFullDetails(eq("cold-series"), eq(0), any());
        assertThat(seriesProgressMetadataRepository.findById("cold-series")).isPresent();
        assertThat(seriesProgressSeasonMetadataRepository.findBySeriesTmdbIdAndSeasonNumber("cold-series", 1))
                .isPresent();
    }

    @Test
    @DisplayName("[getSeriesInProgress] Should Refresh A Stale Snapshot")
    void shouldRefreshAStaleSnapshot() throws Exception {
        RegisteredUser user = registerUser("seriesinprogressstalesnapshot");
        User entity = userRepository.findById(user.id()).orElseThrow();
        persistEntry(entity, persistEpisodeWithRuntime("stale-series", 1, 1, 30));
        persistSnapshot("stale-series", 1, 30, 1, LocalDate.now().minusDays(1), LocalDateTime.now().minusDays(1), LocalDateTime.now().minusDays(1));
        when(tmdbClient.getTvFullDetails("stale-series", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(foundTv("stale-series", 0, 1));
        when(tmdbClient.getSeasonFullDetails("stale-series", 1, TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(foundSeason(1, new TmdbEpisodeSummary(1, null, null,
                        LocalDate.now().toString(), 50, null, null)));

        mockMvc.perform(getSeriesInProgressRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].totalKnownRuntime").value(30))
                .andExpect(jsonPath("$.content[0].remainingRuntimeMinutes").value(0));

        org.awaitility.Awaitility.await()
                .atMost(5, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(seriesProgressMetadataRepository.findById("stale-series")
                        .orElseThrow()
                        .getTotalKnownRuntime()).isEqualTo(50));

        verify(tmdbClient, atLeastOnce()).getTvFullDetails("stale-series", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE);
        verify(tmdbClient, atLeastOnce()).getSeasonFullDetails("stale-series", 1, TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE);
    }

    @Test
    @DisplayName("[getSeriesInProgress] Should Preserve Null Runtime And Return BadGateway For A Cold TMDB Failure")
    void shouldPreserveNullRuntimeAndReturnBadGatewayForColdTmdbFailure() throws Exception {
        RegisteredUser runtimeUser = registerUser("seriesinprogressnullruntime");
        User runtimeEntity = userRepository.findById(runtimeUser.id()).orElseThrow();
        persistEntry(runtimeEntity, persistEpisodeWithRuntime("null-runtime", 1, 1, null));
        when(tmdbClient.getTvFullDetails("null-runtime", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(foundTv("null-runtime", 0, 1));
        when(tmdbClient.getSeasonFullDetails("null-runtime", 1, TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(foundSeason(1, new TmdbEpisodeSummary(1, null, null,
                        LocalDate.now().toString(), null, null, null)));

        mockMvc.perform(getSeriesInProgressRequest(runtimeUser, runtimeUser.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].totalKnownRuntime").value(nullValue()))
                .andExpect(jsonPath("$.content[0].remainingRuntimeMinutes").value(nullValue()));

        RegisteredUser unavailableUser = registerUser("seriesinprogresscoldfailure");
        User unavailableEntity = userRepository.findById(unavailableUser.id()).orElseThrow();
        persistEntry(unavailableEntity, persistEpisodeWithRuntime("unavailable-series", 1, 1, 30));
        when(tmdbClient.getTvFullDetails("unavailable-series", TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE))
                .thenReturn(new TmdbLookupResult.Unavailable<>());

        mockMvc.perform(getSeriesInProgressRequest(unavailableUser, unavailableUser.id()))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("TMDB is currently unavailable"));
    }

    @Test
    @DisplayName("[getSeriesInProgress] Should Apply Every Sort Direction And Keep Stable Tie Breaks Across Pages")
    void shouldApplyEverySortDirectionAndKeepStableTieBreaksAcrossPages() throws Exception {
        RegisteredUser user = registerUser("seriesinprogresssorts");
        User entity = userRepository.findById(user.id()).orElseThrow();
        persistSortedSeries(entity, "sort-a", LocalDate.of(2024, 1, 1), LocalDate.of(2024, 4, 1), 1, 10, 10, 100);
        persistSortedSeries(entity, "sort-b", LocalDate.of(2024, 2, 1), LocalDate.of(2024, 3, 1), 2, 20, 5, 80);
        persistSortedSeries(entity, "sort-c", LocalDate.of(2024, 3, 1), LocalDate.of(2024, 2, 1), 1, 10, 7, 70);

        assertSortOrder(user, "LAST_WATCHED", "DESC", "sort-c", "sort-b", "sort-a");
        assertSortOrder(user, "LAST_WATCHED", "ASC", "sort-a", "sort-b", "sort-c");
        assertSortOrder(user, "LAST_RELEASED", "DESC", "sort-a", "sort-b", "sort-c");
        assertSortOrder(user, "LAST_RELEASED", "ASC", "sort-c", "sort-b", "sort-a");
        assertSortOrder(user, "REMAINING_EPISODES", "DESC", "sort-a", "sort-c", "sort-b");
        assertSortOrder(user, "REMAINING_EPISODES", "ASC", "sort-b", "sort-c", "sort-a");
        assertSortOrder(user, "REMAINING_RUNTIME", "DESC", "sort-a", "sort-b", "sort-c");
        assertSortOrder(user, "REMAINING_RUNTIME", "ASC", "sort-b", "sort-c", "sort-a");

        RegisteredUser tieUser = registerUser("seriesinprogressties");
        User tieEntity = userRepository.findById(tieUser.id()).orElseThrow();
        persistSortedSeries(tieEntity, "1399", LocalDate.of(2024, 5, 1), LocalDate.of(2024, 5, 1), 1, 10, 5, 50);
        persistSortedSeries(tieEntity, "1396", LocalDate.of(2024, 5, 1), LocalDate.of(2024, 5, 1), 1, 10, 5, 50);
        mockMvc.perform(getSeriesInProgressRequest(tieUser, tieUser.id()).param("page", "1").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].seriesTmdbId").value("1396"));
        mockMvc.perform(getSeriesInProgressRequest(tieUser, tieUser.id()).param("page", "2").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].seriesTmdbId").value("1399"));
    }

    private void assertSortOrder(RegisteredUser user, String sortBy, String direction, String... expected) throws Exception {
        var result = mockMvc.perform(getSeriesInProgressRequest(user, user.id())
                        .param("sortBy", sortBy).param("direction", direction).param("size", "10"))
                .andExpect(status().isOk())
                .andReturn();
        List<String> actualOrder = JsonPath.read(result.getResponse().getContentAsString(), "$.content[*].seriesTmdbId");
        assertThat(actualOrder)
                .containsExactlyElementsOf(List.of(expected));
    }

    @Test
    void shouldFilterUserReviewsBeforeGlobalSortAndPagination() throws Exception {
        RegisteredUser owner = registerUser("globalreviewowner");
        User entity = userRepository.findById(owner.id()).orElseThrow();
        Content film = persistContent("550", ContentType.MOVIE);
        Content episode = persistEpisode("1399", 1, 1, null, null);
        Content special = persistEpisode("1399", 0, 1, null, null);
        Content series = persistContent("1399", ContentType.SERIES);
        for (int pass = 1; pass <= 6; pass++) {
            DiaryEntry entry = persistEntry(entity, film, 9, pass, "Newer film " + pass);
            entry.setWatchedDate(LocalDate.of(2025, 12, pass));
            diaryEntryRepository.save(entry);
        }
        var episodes = new java.util.ArrayList<DiaryEntry>();
        for (int pass = 1; pass <= 5; pass++) {
            DiaryEntry entry = persistEntry(entity, pass == 5 ? special : episode,
                    pass == 5 ? null : 8, pass, "Episode " + pass);
            entry.setWatchedDate(LocalDate.of(2025, 11, 1));
            entry.setWatchedInTheater(pass == 1);
            episodes.add(diaryEntryRepository.save(entry));
        }
        persistEntry(entity, episode, 10, 6, "   ");
        persistEntry(entity, episode, 10, 7, null);
        Instant now = Instant.parse("2025-11-02T11:20:00Z");
        ContentReview written = contentReviewRepository.saveAndFlush(ContentReview.builder()
                .userId(owner.id()).contentId(series.getId()).contentType(ContentType.SERIES)
                .publicationKind(ReviewPublicationKind.WRITTEN_REVIEW)
                .contextKind(ReviewContextKind.MANUAL).watchNumber(1).comment("Written review")
                .scoreAtPublication(7).createdAt(now).updatedAt(now).build());

        String route = "/users/" + owner.id() + "/reviews";
        mockMvc.perform(get(route).param("size", "2").cookie(owner.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].content.type").value("MOVIE"))
                .andExpect(jsonPath("$.totalElements").value(12));

        List<String> expected = episodes.stream()
                .sorted(java.util.Comparator.comparing((DiaryEntry e) -> e.getScore() == null)
                        .thenComparing(e -> e.getId().toString()))
                .map(e -> e.getId().toString()).toList();
        for (int page = 1; page <= 3; page++) {
            var response = mockMvc.perform(get(route).cookie(owner.accessToken())
                            .param("type", "EPISODE").param("sortBy", "RATING_DESC")
                            .param("page", Integer.toString(page)).param("size", "2"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(5))
                    .andExpect(jsonPath("$.totalPages").value(3))
                    .andExpect(jsonPath("$.page").value(page))
                    .andReturn();
            List<String> ids = JsonPath.read(response.getResponse().getContentAsString(), "$.content[*].id");
            assertThat(ids).containsExactlyElementsOf(expected.subList((page - 1) * 2, Math.min(page * 2, 5)));
        }
        mockMvc.perform(get(route).cookie(owner.accessToken())
                        .param("type", "EPISODE").param("scoreFrom", "8")
                        .param("dateFrom", "2025-11-01").param("dateTo", "2025-11-01")
                        .param("theaterOnly", "true").param("sortBy", "OLDEST"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(episodes.getFirst().getId().toString()));
        mockMvc.perform(get(route).cookie(owner.accessToken()).param("type", "SERIES").param("scoreTo", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].source").value("CONTENT_REVIEW"))
                .andExpect(jsonPath("$.content[0].id").value(written.getId().toString()));
        mockMvc.perform(get(route).cookie(owner.accessToken()).param("type", "SEASON"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void shouldKeepReviewVisibilityAndRejectInvalidFilterRanges() throws Exception {
        RegisteredUser owner = registerUser("privateglobalreviews", false);
        RegisteredUser viewer = registerUser("globalreviewsvisitor");
        String route = "/users/" + owner.id() + "/reviews";
        mockMvc.perform(get(route).cookie(viewer.accessToken()).param("type", "EPISODE"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(route).cookie(owner.accessToken()).param("type", "EPISODE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get(route).cookie(owner.accessToken()).param("scoreFrom", "9").param("scoreTo", "2"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(route).cookie(owner.accessToken()).param("dateFrom", "2025-11-02").param("dateTo", "2025-11-01"))
                .andExpect(status().isBadRequest());
    }
    // ---------- GET /contents/{contentId}/reviews ----------

    @Test
    @DisplayName("[getReviewsForContent] Should Return Only Entries With A Comment - When Content Has Reviews And Plain Watches")
    void shouldReturnOnlyEntriesWithACommentWhenContentHasReviewsAndPlainWatches() throws Exception {
        RegisteredUser viewer = registerUser("reviewscontentviewer");
        RegisteredUser reviewer = registerUser("reviewscontentreviewer");
        User reviewerEntity = userRepository.findById(reviewer.id()).orElseThrow();
        Content fightClub = persistContent("550", ContentType.MOVIE);
        DiaryEntry withReview = persistEntry(reviewerEntity, fightClub);
        withReview.setComment("Great movie");
        diaryEntryRepository.save(withReview);
        droppedEntryRepository.save(DroppedEntry.builder()
                .user(reviewerEntity)
                .content(fightClub)
                .type(ContentType.MOVIE)
                .comment("Stopped halfway")
                .createdAt(LocalDateTime.now().plusSeconds(1))
                .updatedAt(LocalDateTime.now().plusSeconds(1))
                .build());
        persistEntry(reviewerEntity, persistContent("680", ContentType.MOVIE));

        mockMvc.perform(get("/contents/" + fightClub.getId() + "/reviews").cookie(viewer.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].source").value("DROPPED"))
                .andExpect(jsonPath("$.content[0].comment").value("Stopped halfway"))
                .andExpect(jsonPath("$.content[0].card.type").value("MOVIE"))
                .andExpect(jsonPath("$.content[0].card.previewStatus").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.content[0].reviewer.id").value(reviewer.id().toString()))
                .andExpect(jsonPath("$.content[0].reviewer.username").value("reviewscontentreviewer"))
                .andExpect(jsonPath("$.content[1].source").value("DIARY"))
                .andExpect(jsonPath("$.content[1].comment").value("Great movie"))
                .andExpect(jsonPath("$.content[1].card.type").value("MOVIE"))
                .andExpect(jsonPath("$.content[1].reviewer.id").value(reviewer.id().toString()));
    }

    @Test
    @DisplayName("[getReviewsForContent] Should Return Page Two With Correct Metadata - When Page Size Is Two")
    void shouldReturnPageTwoWithCorrectMetadataWhenPageSizeIsTwo() throws Exception {
        RegisteredUser viewer = registerUser("reviewspaginationviewer");
        RegisteredUser reviewer = registerUser("reviewspaginationreviewer");
        User reviewerEntity = userRepository.findById(reviewer.id()).orElseThrow();
        Content fightClub = persistContent("550", ContentType.MOVIE);
        LocalDateTime createdAt = LocalDateTime.of(2026, 10, 7, 12, 0);

        for (int watchNumber = 1; watchNumber <= 3; watchNumber++) {
            DiaryEntry entry = persistEntry(reviewerEntity, fightClub, null, watchNumber);
            entry.setComment("Review " + watchNumber);
            entry.setCreatedAt(createdAt.minusHours(watchNumber));
            entry.setUpdatedAt(entry.getCreatedAt());
            diaryEntryRepository.save(entry);
        }

        mockMvc.perform(get("/contents/" + fightClub.getId() + "/reviews")
                        .param("page", "2")
                        .param("size", "2")
                        .cookie(viewer.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].comment").value("Review 3"));
    }

    @Test
    @DisplayName("[getReviewsForContent] Should Break Popular Ties By Review Id - When Likes And Timestamps Match")
    void shouldBreakPopularTiesByReviewIdWhenLikesAndTimestampsMatch() throws Exception {
        RegisteredUser viewer = registerUser("reviewspopulartieviewer");
        RegisteredUser diaryReviewer = registerUser("reviewspopulartiediary");
        RegisteredUser droppedReviewer = registerUser("reviewspopulartiedropped");
        User diaryReviewerEntity = userRepository.findById(diaryReviewer.id()).orElseThrow();
        User droppedReviewerEntity = userRepository.findById(droppedReviewer.id()).orElseThrow();
        Content fightClub = persistContent("550", ContentType.MOVIE);
        LocalDateTime timestamp = LocalDateTime.of(2026, 10, 7, 12, 0);

        DiaryEntry diaryReview = persistEntry(diaryReviewerEntity, fightClub);
        diaryReview.setComment("Diary tie");
        diaryReview.setLikesCount(4);
        diaryReview.setCreatedAt(timestamp);
        diaryReview.setUpdatedAt(timestamp);
        diaryEntryRepository.saveAndFlush(diaryReview);

        DroppedEntry droppedReview = droppedEntryRepository.saveAndFlush(DroppedEntry.builder()
                .user(droppedReviewerEntity)
                .content(fightClub)
                .type(ContentType.MOVIE)
                .comment("Dropped tie")
                .likesCount(4)
                .createdAt(timestamp)
                .updatedAt(timestamp)
                .build());
        String firstReviewId = Stream.of(diaryReview.getId(), droppedReview.getId())
                .map(UUID::toString)
                .max(String::compareTo)
                .orElseThrow();

        mockMvc.perform(get("/contents/" + fightClub.getId() + "/reviews")
                        .param("sort", "POPULAR")
                        .cookie(viewer.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].id").value(firstReviewId))
                .andExpect(jsonPath("$.content[0].likesCount").value(4));
    }

    @Test
    @DisplayName("[getReviewsForContent] Should Return Only Accepted Followed Authors - When Sort Is Following")
    void shouldReturnOnlyAcceptedFollowedAuthorsWhenSortIsFollowing() throws Exception {
        RegisteredUser viewer = registerUser("reviewsfollowingviewer");
        RegisteredUser followedReviewer = registerUser("reviewsfollowingaccepted", false);
        RegisteredUser publicUnfollowedReviewer = registerUser("reviewsfollowingpublic");
        persistFollow(viewer.id(), followedReviewer.id(), FollowStatus.ACCEPTED);
        User followedReviewerEntity = userRepository.findById(followedReviewer.id()).orElseThrow();
        User publicReviewerEntity = userRepository.findById(publicUnfollowedReviewer.id()).orElseThrow();
        Content fightClub = persistContent("550", ContentType.MOVIE);

        DiaryEntry followedReview = persistEntry(followedReviewerEntity, fightClub);
        followedReview.setComment("Followed review");
        diaryEntryRepository.save(followedReview);
        DiaryEntry publicReview = persistEntry(publicReviewerEntity, fightClub);
        publicReview.setComment("Public review");
        diaryEntryRepository.save(publicReview);

        mockMvc.perform(get("/contents/" + fightClub.getId() + "/reviews")
                        .param("sort", "FOLLOWING")
                        .cookie(viewer.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].comment").value("Followed review"));
    }

    @Test
    @DisplayName("[getReviewsForContent] Should Order Reviews By Likes Before Date - When Sort Is Popular")
    void shouldOrderReviewsByLikesBeforeDateWhenSortIsPopular() throws Exception {
        RegisteredUser viewer = registerUser("reviewspopularviewer");
        RegisteredUser olderPopularReviewer = registerUser("reviewspopularolder");
        RegisteredUser newerLessPopularReviewer = registerUser("reviewspopularnewer");
        User olderReviewerEntity = userRepository.findById(olderPopularReviewer.id()).orElseThrow();
        User newerReviewerEntity = userRepository.findById(newerLessPopularReviewer.id()).orElseThrow();
        Content fightClub = persistContent("550", ContentType.MOVIE);

        DiaryEntry olderPopular = persistEntry(olderReviewerEntity, fightClub);
        olderPopular.setComment("Popular review");
        olderPopular.setLikesCount(5);
        olderPopular.setCreatedAt(LocalDateTime.now().minusDays(1));
        diaryEntryRepository.save(olderPopular);

        DiaryEntry newerLessPopular = persistEntry(newerReviewerEntity, fightClub);
        newerLessPopular.setComment("Recent review");
        newerLessPopular.setLikesCount(1);
        newerLessPopular.setCreatedAt(LocalDateTime.now());
        diaryEntryRepository.save(newerLessPopular);

        mockMvc.perform(get("/contents/" + fightClub.getId() + "/reviews")
                        .param("sort", "POPULAR")
                        .cookie(viewer.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].comment").value("Popular review"))
                .andExpect(jsonPath("$.content[0].reviewer.id").value(olderPopularReviewer.id().toString()))
                .andExpect(jsonPath("$.content[1].comment").value("Recent review"));
    }

    @Test
    @DisplayName("[getReviewsForContent] Should Include Only Accepted Followed Authors - When Sort Is Following")
    void shouldIncludeOnlyAcceptedFollowedAuthorsWhenSortIsFollowing() throws Exception {
        RegisteredUser viewer = registerUser("reviewsfollowingviewer");
        RegisteredUser followedReviewer = registerUser("reviewsfollowingaccepted", false);
        RegisteredUser publicUnfollowedReviewer = registerUser("reviewsfollowingpublic");
        persistFollow(viewer.id(), followedReviewer.id(), FollowStatus.ACCEPTED);
        User followedReviewerEntity = userRepository.findById(followedReviewer.id()).orElseThrow();
        User publicReviewerEntity = userRepository.findById(publicUnfollowedReviewer.id()).orElseThrow();
        Content fightClub = persistContent("550", ContentType.MOVIE);

        DiaryEntry followedReview = persistEntry(followedReviewerEntity, fightClub);
        followedReview.setComment("Followed review");
        diaryEntryRepository.save(followedReview);
        DiaryEntry publicReview = persistEntry(publicReviewerEntity, fightClub);
        publicReview.setComment("Public review");
        diaryEntryRepository.save(publicReview);

        mockMvc.perform(get("/contents/" + fightClub.getId() + "/reviews")
                        .param("sort", "FOLLOWING")
                        .cookie(viewer.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].comment").value("Followed review"))
                .andExpect(jsonPath("$.content[0].reviewer.id").value(followedReviewer.id().toString()));
    }

    @Test
    @DisplayName("[getReviewsForContent] Should Return BadRequest For An Unsupported Sort - When Sort Is Invalid")
    void shouldReturnBadRequestForAnUnsupportedSortWhenSortIsInvalid() throws Exception {
        RegisteredUser viewer = registerUser("reviewsinvalidsort");
        Content fightClub = persistContent("550", ContentType.MOVIE);

        mockMvc.perform(get("/contents/" + fightClub.getId() + "/reviews")
                        .param("sort", "UNSUPPORTED")
                        .cookie(viewer.accessToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "Invalid value 'UNSUPPORTED' for parameter 'sort'. Expected type: ContentReviewSort. Accepted values: POPULAR, RECENT, FOLLOWING"))
                .andExpect(jsonPath("$.path").value("/contents/" + fightClub.getId() + "/reviews"));
    }

    @Test
    @DisplayName("[getReviewsForContent] Should Exclude Reviews From Private Users The Viewer Does Not Follow")
    void shouldExcludeReviewsFromPrivateUsersTheViewerDoesNotFollow() throws Exception {
        RegisteredUser viewer = registerUser("reviewsprivateviewer");
        RegisteredUser privateReviewer = registerUser("reviewsprivatereviewer", false);
        User privateReviewerEntity = userRepository.findById(privateReviewer.id()).orElseThrow();
        Content fightClub = persistContent("550", ContentType.MOVIE);
        DiaryEntry withReview = persistEntry(privateReviewerEntity, fightClub);
        withReview.setComment("Secret review");
        diaryEntryRepository.save(withReview);

        mockMvc.perform(get("/contents/" + fightClub.getId() + "/reviews").cookie(viewer.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    @DisplayName("[getReviewsForContent] Should Include Reviews From Private Users The Viewer Follows With Accepted Status")
    void shouldIncludeReviewsFromPrivateUsersTheViewerFollowsWithAcceptedStatus() throws Exception {
        RegisteredUser viewer = registerUser("reviewsacceptedviewer");
        RegisteredUser privateReviewer = registerUser("reviewsacceptedreviewer", false);
        persistFollow(viewer.id(), privateReviewer.id(), FollowStatus.ACCEPTED);
        User privateReviewerEntity = userRepository.findById(privateReviewer.id()).orElseThrow();
        Content fightClub = persistContent("550", ContentType.MOVIE);
        DiaryEntry withReview = persistEntry(privateReviewerEntity, fightClub);
        withReview.setComment("Visible review");
        diaryEntryRepository.save(withReview);

        mockMvc.perform(get("/contents/" + fightClub.getId() + "/reviews").cookie(viewer.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].comment").value("Visible review"));
    }

    @Test
    @DisplayName("[getReviewsForContent] Should Return NotFound - When Content Does Not Exist")
    void shouldReturnNotFoundWhenContentDoesNotExistForReviews() throws Exception {
        RegisteredUser viewer = registerUser("reviewsnotfound");

        mockMvc.perform(get("/contents/" + UUID.randomUUID() + "/reviews").cookie(viewer.accessToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Content not found"));
    }

    @Test
    @DisplayName("[getReviewsForContent] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForReviews() throws Exception {
        Content fightClub = persistContent("550", ContentType.MOVIE);

        mockMvc.perform(get("/contents/" + fightClub.getId() + "/reviews"))
                .andExpect(status().isUnauthorized());
    }

    // ---------- POST /diary ----------

    @Test
    @DisplayName("[createDiaryEntry] Should Return Created And Persist The Entry - When Payload Is Valid")
    void shouldReturnCreatedAndPersistTheEntryWhenPayloadIsValid() throws Exception {
        RegisteredUser user = registerUser("creatediaryok");

        mockMvc.perform(createRequest(user, creationBody("550", 8)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entry.score").value(8))
                .andExpect(jsonPath("$.entry.content.tmdbId").value("550"))
                .andExpect(jsonPath("$.entry.watchNumber").value(1));

        User entity = userRepository.findById(user.id()).orElseThrow();
        assertThat(diaryEntryRepository.findByUserIdOrderByCreatedAtDesc(entity.getId(), PageRequest.of(0, 10)))
                .hasSize(1);
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Roll Back The Episode Event - When The Outer Diary Transaction Rolls Back")
    void shouldRollbackEpisodeEventWhenTheOuterDiaryTransactionRollsBack() throws Exception {
        RegisteredUser user = registerUser("diarycompletionrollback");
        when(tmdbClient.getSeasonFullDetails(eq("atomic-series"), eq(1), any()))
                .thenReturn(foundSeason(1, new TmdbEpisodeSummary(1, null, null, "2020-01-01", 45, null, null)));
        when(tmdbClient.getTvFullDetails(eq("atomic-series"), any()))
                .thenReturn(foundTv("atomic-series", 0, 1));
        DiaryEntryCreationDTO request = new DiaryEntryCreationDTO(
                new ContentRefCreationDTO(null, ContentType.EPISODE, "atomic-series", 1, 1, null, null),
                null, null, LocalDate.of(2021, 1, 1), null, null, null);

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> {
            DiaryEntryCreationResultDTO result = diaryEntryService.createDiaryEntry(user.id(), request);
            assertThat(result.events()).hasSize(1);
            assertThat(result.completions()).isEmpty();
            throw new IllegalStateException("force rollback after episode event");
        })).isInstanceOf(IllegalStateException.class)
                .hasMessage("force rollback after episode event");

        assertThat(diaryEntryRepository.findAll())
                .noneMatch(entry -> entry.getUser().getId().equals(user.id()));
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Return BadRequest And Not Persist - When CustomPosterUrl Receives An Absolute URL")
    void shouldReturnBadRequestAndNotPersistWhenCustomPosterUrlIsAnAbsoluteUrlOnCreate() throws Exception {
        RegisteredUser user = registerUser("creatediaryunsupportedposter");
        String body = """
                {
                    "content": { "tmdbId": "550", "type": "MOVIE" },
                    "customPosterUrl": "https://image.tmdb.org/t/p/w500/poster.png"
                }
                """;

        mockMvc.perform(createRequest(user, body))
                .andExpect(status().isBadRequest());

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Return BadRequest And Not Persist - When Content Is Missing")
    void shouldReturnBadRequestAndNotPersistWhenContentIsMissing() throws Exception {
        RegisteredUser user = registerUser("creatediarymissingcontent");

        mockMvc.perform(createRequest(user, "{ \"score\": 5 }"))
                .andExpect(status().isBadRequest());

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Return BadRequest And Not Persist - When Score Is Above Maximum")
    void shouldReturnBadRequestAndNotPersistWhenScoreIsAboveMaximum() throws Exception {
        RegisteredUser user = registerUser("creatediaryscoretoohigh");

        mockMvc.perform(createRequest(user, creationBody("550", 11)))
                .andExpect(status().isBadRequest());

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Return BadRequest And Not Persist - When WatchedInTheater Is Set And Content Type Is Not Movie")
    void shouldReturnBadRequestAndNotPersistWhenWatchedInTheaterIsSetAndContentTypeIsNotMovie() throws Exception {
        RegisteredUser user = registerUser("creatediarywatchedintheaternotmovie");

        mockMvc.perform(createRequest(user, creationBody("2316", "SERIES", true)))
                .andExpect(status().isBadRequest());

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Return BadRequest And Not Persist - When WatchedDate Is In The Future")
    void shouldReturnBadRequestAndNotPersistWhenWatchedDateIsInTheFuture() throws Exception {
        RegisteredUser user = registerUser("creatediarywatcheddatefuture");
        String body = """
                {
                    "content": { "tmdbId": "550", "type": "MOVIE" },
                    "watchedDate": "2099-01-01"
                }
                """;

        mockMvc.perform(createRequest(user, body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("watchedDate cannot be in the future"));

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Set WatchNumber To 2 And Persist - When User Already Logged This Content")
    void shouldSetWatchNumberToTwoAndPersistWhenUserAlreadyLoggedThisContent() throws Exception {
        RegisteredUser user = registerUser("creatediaryrewatch");
        User entity = userRepository.findById(user.id()).orElseThrow();
        persistEntry(entity, persistContent("550", ContentType.MOVIE));

        mockMvc.perform(createRequest(user, creationBody("550", null)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entry.watchNumber").value(2));

        assertThat(diaryEntryRepository.findByUserIdOrderByCreatedAtDesc(entity.getId(), PageRequest.of(0, 10)))
                .hasSize(2);
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Remove The Movie From The Watchlist - When Logging It")
    void shouldRemoveTheMovieFromTheWatchlistWhenLoggingIt() throws Exception {
        RegisteredUser user = registerUser("creatediaryremovemoviewatchlist");
        mockMvc.perform(post("/users/me/watchlist/MOVIE")
                        .cookie(user.accessToken(), user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"tmdbId\": \"550\" }"))
                .andExpect(status().isCreated());

        mockMvc.perform(createRequest(user, creationBody("550", null)))
                .andExpect(status().isCreated());

        User entity = userRepository.findById(user.id()).orElseThrow();
        assertThat(watchlistEntryRepository.findByUserIdAndTypeOrderByPositionAsc(entity.getId(), ContentType.MOVIE)).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Remove The Movie Dropped Marker - When Logging It")
    void shouldRemoveTheMovieDroppedMarkerWhenLoggingIt() throws Exception {
        RegisteredUser user = registerUser("creatediaryremovemoviedropped");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content movie = persistContent("550", ContentType.MOVIE);
        LocalDateTime now = LocalDateTime.now();
        droppedEntryRepository.save(DroppedEntry.builder()
                .user(entity).content(movie).type(ContentType.MOVIE).createdAt(now).updatedAt(now).build());

        mockMvc.perform(createRequest(user, creationBody("550", null)))
                .andExpect(status().isCreated());

        assertThat(droppedEntryRepository.findByUserIdAndTypeAndContentId(entity.getId(), ContentType.MOVIE, movie.getId()))
                .isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Remove The Series From The Watchlist - When Logging One Of Its Episodes")
    void shouldRemoveTheSeriesFromTheWatchlistWhenLoggingOneOfItsEpisodes() throws Exception {
        RegisteredUser user = registerUser("creatediaryremoveserieswatchlist");
        mockMvc.perform(post("/users/me/watchlist/SERIES")
                        .cookie(user.accessToken(), user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"tmdbId\": \"1396\" }"))
                .andExpect(status().isCreated());

        mockMvc.perform(createRequest(user, episodeBody("1396", 1, 1, null, null)))
                .andExpect(status().isCreated());

        User entity = userRepository.findById(user.id()).orElseThrow();
        assertThat(watchlistEntryRepository.findByUserIdAndTypeOrderByPositionAsc(entity.getId(), ContentType.SERIES)).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Succeed For Both Requests - When Two Users Concurrently Log The Same Not-Yet-Existing Content")
    void shouldSucceedForBothRequestsWhenTwoUsersConcurrentlyLogTheSameNotYetExistingContent() throws Exception {
        RegisteredUser userA = registerUser("racecontentusera");
        RegisteredUser userB = registerUser("racecontentuserb");
        String body = creationBody("999999", null);

        CyclicBarrier barrier = new CyclicBarrier(2);
        Callable<Integer> callA = () -> {
            barrier.await();
            return mockMvc.perform(createRequest(userA, body)).andReturn().getResponse().getStatus();
        };
        Callable<Integer> callB = () -> {
            barrier.await();
            return mockMvc.perform(createRequest(userB, body)).andReturn().getResponse().getStatus();
        };

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> futureA = executor.submit(callA);
            Future<Integer> futureB = executor.submit(callB);

            assertThat(futureA.get(10, TimeUnit.SECONDS)).isEqualTo(HttpStatus.CREATED.value());
            assertThat(futureB.get(10, TimeUnit.SECONDS)).isEqualTo(HttpStatus.CREATED.value());
        } finally {
            executor.shutdownNow();
        }

        assertThat(contentRepository.findByTmdbIdAndType("999999", ContentType.MOVIE)).isPresent();
        assertThat(diaryEntryRepository.findAll()).hasSize(2);
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Return TooManyRequests - When Requests From The Same User Exceed The Configured Max")
    void shouldReturnTooManyRequestsWhenRequestsFromTheSameUserExceedTheConfiguredMax() throws Exception {
        RegisteredUser user = registerUser("creatediaryratelimit");

        for (int i = 0; i < 60; i++) {
            mockMvc.perform(createRequest(user, creationBody("movie" + i, null)))
                    .andExpect(status().isCreated());
        }

        mockMvc.perform(createRequest(user, creationBody("onemore", null)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value("Too many requests. Try again later."));
    }

    @Test
    @DisplayName("[deleteDiaryEntry] Should Return TooManyRequests - When Requests From The Same User Exceed The Configured Max")
    void shouldReturnTooManyRequestsWhenRequestsFromTheSameUserExceedTheConfiguredMaxOnDelete() throws Exception {
        RegisteredUser user = registerUser("deletediaryratelimit");

        MvcResult firstEntry = mockMvc.perform(createRequest(user, creationBody("movie0", null)))
                .andExpect(status().isCreated())
                .andReturn();
        String firstEntryId = JsonPath.read(firstEntry.getResponse().getContentAsString(), "$.entry.id");

        for (int i = 1; i < 60; i++) {
            mockMvc.perform(createRequest(user, creationBody("movie" + i, null)))
                    .andExpect(status().isCreated());
        }

        mockMvc.perform(deleteRequest(user, UUID.fromString(firstEntryId)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value("Too many requests. Try again later."));
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForCreate() throws Exception {
        RegisteredUser user = registerUser("creatediarynoauth");

        mockMvc.perform(post("/diary")
                        .cookie(user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(creationBody("550", null)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Return Forbidden - When Csrf Token Is Missing")
    void shouldReturnForbiddenWhenCsrfTokenIsMissingForCreate() throws Exception {
        RegisteredUser user = registerUser("creatediarynocsrf");

        mockMvc.perform(post("/diary")
                        .cookie(user.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(creationBody("550", null)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Return BadRequest And Not Persist - When EpisodeNumber Is Zero")
    void shouldReturnBadRequestAndNotPersistWhenEpisodeNumberIsZero() throws Exception {
        RegisteredUser user = registerUser("creatediaryepisodezero");

        mockMvc.perform(createRequest(user, episodeBody("999", 1, 0, true, null)))
                .andExpect(status().isBadRequest());

        assertThat(diaryEntryRepository.findAll()).isEmpty();
        assertThat(contentRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Persist A Direct EPISODE Write With Ignore False")
    void shouldPersistDirectEpisodeWriteWithIgnoreFalse() throws Exception {
        RegisteredUser user = registerUser("creatediarydirectepisodeignore");

        mockMvc.perform(createRequest(user, episodeBody("998", 1, 1, null, null)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entry.content.type").value("EPISODE"))
                .andExpect(jsonPath("$.entry.ignore").value(false));

        assertThat(jdbcTemplate.queryForList(
                "SELECT \"ignore\" FROM diary_entries WHERE user_id = ?", Boolean.class, user.id()))
                .containsExactly(false);
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Return BadRequest And Not Persist - When SeasonNumber Is Negative")
    void shouldReturnBadRequestAndNotPersistWhenSeasonNumberIsNegative() throws Exception {
        RegisteredUser user = registerUser("creatediaryseasonnegative");

        mockMvc.perform(createRequest(user, episodeBody("999", -1, 1, true, null)))
                .andExpect(status().isBadRequest());

        assertThat(diaryEntryRepository.findAll()).isEmpty();
        assertThat(contentRepository.findAll()).isEmpty();
    }

    // ---------- watchedWith ----------

    @Test
    @DisplayName("[createDiaryEntry] Should Return The Companion In WatchedWith - When The Companion Is Followed")
    void shouldReturnTheCompanionInWatchedWithWhenTheCompanionIsFollowed() throws Exception {
        RegisteredUser user = registerUser("watchedwithok");
        RegisteredUser companion = registerUser("watchedwithcompanion");
        persistFollow(user.id(), companion.id(), FollowStatus.ACCEPTED);

        String body = """
                {
                    "content": { "tmdbId": "550", "type": "MOVIE" },
                    "watchedWith": ["%s"]
                }
                """.formatted(companion.id());

        mockMvc.perform(createRequest(user, body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entry.watchedWith.length()").value(1))
                .andExpect(jsonPath("$.entry.watchedWith[0].id").value(companion.id().toString()))
                .andExpect(jsonPath("$.entry.watchedWith[0].username").value("watchedwithcompanion"));
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Return BadRequest - When WatchedWith Includes A User Not Followed")
    void shouldReturnBadRequestWhenWatchedWithIncludesAUserNotFollowed() throws Exception {
        RegisteredUser user = registerUser("watchedwithnotfollowed");
        RegisteredUser stranger = registerUser("watchedwithstranger");

        String body = """
                {
                    "content": { "tmdbId": "550", "type": "MOVIE" },
                    "watchedWith": ["%s"]
                }
                """.formatted(stranger.id());

        mockMvc.perform(createRequest(user, body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("watchedWith can only include users you follow"));
    }

    @Test
    @DisplayName("[createDiaryEntry] Should Return BadRequest - When WatchedWith Includes The Owner")
    void shouldReturnBadRequestWhenWatchedWithIncludesTheOwner() throws Exception {
        RegisteredUser user = registerUser("watchedwithself");

        String body = """
                {
                    "content": { "tmdbId": "550", "type": "MOVIE" },
                    "watchedWith": ["%s"]
                }
                """.formatted(user.id());

        mockMvc.perform(createRequest(user, body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("watchedWith cannot include yourself"));
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Apply WatchedWith To Every Episode Event")
    void shouldApplyWatchedWithToEveryEpisodeEvent() throws Exception {
        RegisteredUser user = registerUser("watchedwithbulk");
        RegisteredUser companion = registerUser("watchedwithbulkcompanion");
        persistFollow(user.id(), companion.id(), FollowStatus.ACCEPTED);

        String body = """
                {
                    "content": { "type": "SEASON", "seriesTmdbId": "1500", "seasonNumber": 1 },
                    "finaleEpisodeNumber": 2,
                    "watchedWith": ["%s"]
                }
                """.formatted(companion.id());

        MvcResult result = mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isCreated())
                .andReturn();

        List<String> watchedWithUsernames = JsonPath.read(result.getResponse().getContentAsString(),
                "$.events[*].entry.watchedWith[0].username");
        assertThat(watchedWithUsernames).containsOnly("watchedwithbulkcompanion");
    }

    @Test
    @DisplayName("[updateDiaryEntry] Should Replace WatchedWith - When A New List Is Provided")
    void shouldReplaceWatchedWithWhenANewListIsProvided() throws Exception {
        RegisteredUser user = registerUser("watchedwithupdate");
        RegisteredUser companion = registerUser("watchedwithupdatecompanion");
        persistFollow(user.id(), companion.id(), FollowStatus.ACCEPTED);

        MvcResult createResult = mockMvc.perform(createRequest(user, creationBody("550", null)))
                .andExpect(status().isCreated())
                .andReturn();
        String diaryEntryId = JsonPath.read(createResult.getResponse().getContentAsString(), "$.entry.id");

        String updateBody = """
                {
                    "watchedWith": ["%s"]
                }
                """.formatted(companion.id());

        mockMvc.perform(updateRequest(user, UUID.fromString(diaryEntryId), updateBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.watchedWith.length()").value(1))
                .andExpect(jsonPath("$.watchedWith[0].id").value(companion.id().toString()));
    }

    // ---------- PATCH /diary/{diaryEntryId} ----------

    @Test
    @DisplayName("[updateDiaryEntry] Should Return Ok And Persist The Change - When Owner Updates The Score")
    void shouldReturnOkAndPersistTheChangeWhenOwnerUpdatesTheScore() throws Exception {
        RegisteredUser user = registerUser("updatediaryok");
        User entity = userRepository.findById(user.id()).orElseThrow();
        DiaryEntry entry = persistEntry(entity, persistContent("550", ContentType.MOVIE));

        mockMvc.perform(updateRequest(user, entry.getId(), updateBody(9)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.score").value(9));

        assertThat(diaryEntryRepository.findById(entry.getId()).orElseThrow().getScore()).isEqualTo(9);
    }

    @Test
    @DisplayName("[updateDiaryEntry] Should Return BadRequest And Not Persist - When CustomPosterUrl Receives An Absolute URL")
    void shouldReturnBadRequestAndNotPersistWhenCustomPosterUrlIsAnAbsoluteUrlOnUpdate() throws Exception {
        RegisteredUser user = registerUser("updatediaryunsupportedposter");
        User entity = userRepository.findById(user.id()).orElseThrow();
        DiaryEntry entry = persistEntry(entity, persistContent("550", ContentType.MOVIE));

        mockMvc.perform(updateRequest(user, entry.getId(),
                        updateBody("customPosterUrl", "https://image.tmdb.org/t/p/w500/poster.png")))
                .andExpect(status().isBadRequest());

        assertThat(userContentPosterRepository.findByUserIdAndContentId(user.id(), entry.getContent().getId())).isEmpty();
    }

    @Test
    @DisplayName("[updateDiaryEntry] Should Return NotFound - When Entry Does Not Exist")
    void shouldReturnNotFoundWhenEntryDoesNotExist() throws Exception {
        RegisteredUser user = registerUser("updatediarynotfound");

        mockMvc.perform(updateRequest(user, UUID.randomUUID(), updateBody(9)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Diary entry not found"));
    }

    @Test
    @DisplayName("[updateDiaryEntry] Should Return NotFound - When Entry Belongs To A Different User")
    void shouldReturnNotFoundWhenEntryBelongsToADifferentUser() throws Exception {
        RegisteredUser owner = registerUser("updatediaryowner");
        RegisteredUser intruder = registerUser("updatediaryintruder");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        DiaryEntry entry = persistEntry(ownerEntity, persistContent("550", ContentType.MOVIE));

        mockMvc.perform(updateRequest(intruder, entry.getId(), updateBody(9)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Diary entry not found"));

        assertThat(diaryEntryRepository.findById(entry.getId()).orElseThrow().getScore()).isNull();
    }

    @Test
    @DisplayName("[updateDiaryEntry] Should Return BadRequest And Not Persist - When Score Is Above Maximum")
    void shouldReturnBadRequestAndNotPersistWhenScoreIsAboveMaximumOnUpdate() throws Exception {
        RegisteredUser user = registerUser("updatediaryscoretoohigh");
        User entity = userRepository.findById(user.id()).orElseThrow();
        DiaryEntry entry = persistEntry(entity, persistContent("550", ContentType.MOVIE));

        mockMvc.perform(updateRequest(user, entry.getId(), updateBody(11)))
                .andExpect(status().isBadRequest());

        assertThat(diaryEntryRepository.findById(entry.getId()).orElseThrow().getScore()).isNull();
    }

    @Test
    @DisplayName("[updateDiaryEntry] Should Return BadRequest And Not Persist - When WatchedInTheater Is Set And Content Type Is Not Movie")
    void shouldReturnBadRequestAndNotPersistWhenWatchedInTheaterIsSetAndContentTypeIsNotMovieOnUpdate() throws Exception {
        RegisteredUser user = registerUser("updatediarywatchedintheaternotmovie");
        User entity = userRepository.findById(user.id()).orElseThrow();
        DiaryEntry entry = persistEntry(entity, persistEpisode("2316", 1, 1, null, null));

        mockMvc.perform(updateRequest(user, entry.getId(), updateBody("watchedInTheater", true)))
                .andExpect(status().isBadRequest());

        assertThat(diaryEntryRepository.findById(entry.getId()).orElseThrow().getWatchedInTheater()).isNull();
    }

    @Test
    @DisplayName("[updateDiaryEntry] Should Return BadRequest And Not Persist - When WatchedDate Is In The Future")
    void shouldReturnBadRequestAndNotPersistWhenWatchedDateIsInTheFutureOnUpdate() throws Exception {
        RegisteredUser user = registerUser("updatediarywatcheddatefuture");
        User entity = userRepository.findById(user.id()).orElseThrow();
        DiaryEntry entry = persistEntry(entity, persistContent("550", ContentType.MOVIE));
        LocalDate originalWatchedDate = entry.getWatchedDate();

        mockMvc.perform(updateRequest(user, entry.getId(), updateBody("watchedDate", "2099-01-01")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("watchedDate cannot be in the future"));

        assertThat(diaryEntryRepository.findById(entry.getId()).orElseThrow().getWatchedDate()).isEqualTo(originalWatchedDate);
    }

    @Test
    @DisplayName("[updateDiaryEntry] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForUpdate() throws Exception {
        RegisteredUser user = registerUser("updatediarynoauth");

        mockMvc.perform(patch("/diary/" + UUID.randomUUID())
                        .cookie(user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBody(9)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[updateDiaryEntry] Should Return Forbidden - When Csrf Token Is Missing")
    void shouldReturnForbiddenWhenCsrfTokenIsMissingForUpdate() throws Exception {
        RegisteredUser user = registerUser("updatediarynocsrf");

        mockMvc.perform(patch("/diary/" + UUID.randomUUID())
                        .cookie(user.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBody(9)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("[updateDiaryEntry] Should Ignore IsRewatch And Return WatchNumber - When IsRewatch Is Sent In The Request Body")
    void shouldIgnoreIsRewatchAndReturnWatchNumberWhenSentInTheUpdateRequestBody() throws Exception {
        RegisteredUser user = registerUser("patchisrewatchrejected");
        MvcResult created = mockMvc.perform(createRequest(user, creationBody("550", null))).andReturn();
        UUID entryId = UUID.fromString(JsonPath.read(created.getResponse().getContentAsString(), "$.entry.id"));

        mockMvc.perform(updateRequest(user, entryId, "{ \"isRewatch\": true }"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isRewatch").doesNotExist())
                .andExpect(jsonPath("$.watchNumber").value(1));
    }

    // ---------- DELETE /diary/{diaryEntryId} ----------

    @Test
    @DisplayName("[deleteDiaryEntry] Should Return NoContent And Remove The Row - When Owner Deletes It")
    void shouldReturnNoContentAndRemoveTheRowWhenOwnerDeletesIt() throws Exception {
        RegisteredUser user = registerUser("deletediaryok");
        User entity = userRepository.findById(user.id()).orElseThrow();
        DiaryEntry entry = persistEntry(entity, persistContent("550", ContentType.MOVIE));

        mockMvc.perform(deleteRequest(user, entry.getId()))
                .andExpect(status().isNoContent());

        assertThat(diaryEntryRepository.findById(entry.getId())).isEmpty();
    }

    @Test
    @DisplayName("[deleteDiaryEntry] Should Preserve Sibling Episode Events - When One Event Is Deleted")
    void shouldPreserveSiblingEpisodeEventsWhenOneEventIsDeleted() throws Exception {
        RegisteredUser user = registerUser("deleteoneepisodeevent");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content firstEpisode = persistEpisode("62010", 1, 1, null, null);
        Content siblingEpisode = persistEpisode("62010", 1, 2, null, null);
        DiaryEntry selectedEvent = persistEntry(entity, firstEpisode, 6, 1, "selected event opinion");
        DiaryEntry siblingEvent = persistEntry(entity, siblingEpisode, 8, 1, "sibling event opinion");
        DiaryEntry laterPass = persistEntry(entity, firstEpisode, 9, 2, "later pass opinion");

        mockMvc.perform(deleteRequest(user, selectedEvent.getId()))
                .andExpect(status().isNoContent());

        assertThat(diaryEntryRepository.findById(selectedEvent.getId())).isEmpty();
        assertThat(diaryEntryRepository.findById(siblingEvent.getId()))
                .get()
                .satisfies(entry -> {
                    assertThat(entry.getComment()).isEqualTo("sibling event opinion");
                });
        assertThat(diaryEntryRepository.findById(laterPass.getId()))
                .get()
                .satisfies(entry -> {
                    assertThat(entry.getWatchNumber()).isEqualTo(2);
                    assertThat(entry.getComment()).isEqualTo("later pass opinion");
                });
    }

    @Test
    @DisplayName("[deleteDiaryEntry] Should Return NotFound - When Entry Does Not Exist")
    void shouldReturnNotFoundWhenEntryDoesNotExistOnDelete() throws Exception {
        RegisteredUser user = registerUser("deletediarynotfound");

        mockMvc.perform(deleteRequest(user, UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Diary entry not found"));
    }

    @Test
    @DisplayName("[deleteDiaryEntry] Should Return NotFound - When Entry Belongs To A Different User")
    void shouldReturnNotFoundWhenEntryBelongsToADifferentUserOnDelete() throws Exception {
        RegisteredUser owner = registerUser("deletediaryowner");
        RegisteredUser intruder = registerUser("deletediaryintruder");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        DiaryEntry entry = persistEntry(ownerEntity, persistContent("550", ContentType.MOVIE));

        mockMvc.perform(deleteRequest(intruder, entry.getId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Diary entry not found"));

        assertThat(diaryEntryRepository.findById(entry.getId())).isPresent();
    }

    @Test
    @DisplayName("[deleteDiaryEntry] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForDelete() throws Exception {
        RegisteredUser user = registerUser("deletediarynoauth");

        mockMvc.perform(delete("/diary/" + UUID.randomUUID())
                        .cookie(user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[deleteDiaryEntry] Should Return Forbidden - When Csrf Token Is Missing")
    void shouldReturnForbiddenWhenCsrfTokenIsMissingForDelete() throws Exception {
        RegisteredUser user = registerUser("deletediarynocsrf");

        mockMvc.perform(delete("/diary/" + UUID.randomUUID())
                        .cookie(user.accessToken()))
                .andExpect(status().isForbidden());
    }

    // ---------- DELETE /diary/series/{seriesTmdbId} ----------

    @Test
    void shouldClampRequestedPageSizesForDiaryAndReviews() throws Exception {
        RegisteredUser viewer = registerUser("diarypagecap");
        String base = "/users/" + viewer.id();
        for (String path : List.of("/diary", "/diary/view", "/reviews")) {
            assertPageSize(viewer, base + path, "1000", 100);
            assertPageSize(viewer, base + path, "100", 100);
            assertPageSize(viewer, base + path, "0", 1);
            assertPageSize(viewer, base + path, "-4", 1);
            assertPageSize(viewer, base + path, null, 20);
        }

        mockMvc.perform(get(base + "/diary").cookie(viewer.accessToken())
                        .param("includeCompletions", "true").param("size", "1000"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.size").value(100));
        mockMvc.perform(get(base + "/diary/view").cookie(viewer.accessToken())
                        .param("grouped", "true").param("size", "1000"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.size").value(30));
        mockMvc.perform(get(base + "/diary/view").cookie(viewer.accessToken())
                        .param("grouped", "true").param("size", "0"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.size").value(1));
    }

    private void assertPageSize(RegisteredUser viewer, String path, String requested, int effectiveSize) throws Exception {
        var request = get(path).cookie(viewer.accessToken());
        if (requested != null) {
            request.param("size", requested);
        }
        mockMvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$.size").value(effectiveSize));
    }

    @Test
    void shouldFilterTheaterEventsAndIncludeSummaryOnlyOnTheFirstPage() throws Exception {
        lenient().when(tmdbClient.getCardMetadata(any(), any())).thenReturn(new TmdbLookupResult.Unavailable<>());
        RegisteredUser owner = registerUser("theaterdiary");
        User entity = userRepository.findById(owner.id()).orElseThrow();
        Content watched = persistContent("550", ContentType.MOVIE);
        Content theater = persistContent("680", ContentType.MOVIE);
        persistEntry(entity, watched);
        DiaryEntry theaterEntry = persistEntry(entity, theater);
        theaterEntry.setWatchedInTheater(true);
        diaryEntryRepository.saveAndFlush(theaterEntry);

        for (String suffix : List.of("", "/view")) {
            mockMvc.perform(get("/users/{id}/diary" + suffix, owner.id()).cookie(owner.accessToken())
                            .param("theaterOnly", "true").param("includeSummary", "true"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.summary").isMap());
            mockMvc.perform(get("/users/{id}/diary" + suffix, owner.id()).cookie(owner.accessToken())
                            .param("page", "2").param("theaterOnly", "true").param("includeSummary", "true"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.summary").doesNotExist());
        }
    }

    @Test
    void shouldDeleteOnlyTheOwnersRequestedSeasonAcrossAllPasses() throws Exception {
        RegisteredUser owner = registerUser("wipeseasonowner");
        RegisteredUser other = registerUser("wipeseasonother");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        User otherEntity = userRepository.findById(other.id()).orElseThrow();
        Content special = persistEpisode("63001", 0, 1, null, null);
        Content mainEpisode = persistEpisode("63001", 1, 1, null, null);
        DiaryEntry firstPass = persistEntry(ownerEntity, special, 5, 1);
        DiaryEntry secondPass = persistEntry(ownerEntity, special, 8, 2);
        DiaryEntry otherSeason = persistEntry(ownerEntity, mainEpisode);
        DiaryEntry foreign = persistEntry(otherEntity, special);

        String route = "/diary/series/63001/seasons/0";
        mockMvc.perform(delete(route).cookie(owner.accessToken())).andExpect(status().isForbidden());
        mockMvc.perform(delete(route).cookie(owner.csrfToken())
                        .header("X-XSRF-TOKEN", owner.csrfToken().getValue()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/diary/series/63001/seasons/-1")
                        .cookie(owner.accessToken(), owner.csrfToken())
                        .header("X-XSRF-TOKEN", owner.csrfToken().getValue()))
                .andExpect(status().isBadRequest());
        for (int attempt = 0; attempt < 2; attempt++) {
            mockMvc.perform(delete(route).cookie(owner.accessToken(), owner.csrfToken())
                            .header("X-XSRF-TOKEN", owner.csrfToken().getValue()))
                    .andExpect(status().isNoContent());
        }
        assertThat(diaryEntryRepository.findAllById(List.of(firstPass.getId(), secondPass.getId()))).isEmpty();
        assertThat(diaryEntryRepository.findAllById(List.of(otherSeason.getId(), foreign.getId()))).hasSize(2);
    }

    @Test
    void shouldRejectMixedOwnershipAtomicallyAndDeleteAnOwnedBatch() throws Exception {
        RegisteredUser owner = registerUser("wipediaryowner");
        RegisteredUser other = registerUser("wipediaryother");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        User otherEntity = userRepository.findById(other.id()).orElseThrow();
        Content movie = persistContent("550", ContentType.MOVIE);
        DiaryEntry first = persistEntry(ownerEntity, movie, 5, 1);
        DiaryEntry second = persistEntry(ownerEntity, movie, 8, 2);
        DiaryEntry foreign = persistEntry(otherEntity, movie);

        mockMvc.perform(delete("/diary/bulk").cookie(owner.accessToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[]}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/diary/bulk").cookie(owner.csrfToken())
                        .header("X-XSRF-TOKEN", owner.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[]}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(bulkDeleteRequest(owner, "{\"ids\":[\"not-a-uuid\"]}")).andExpect(status().isBadRequest());
        mockMvc.perform(bulkDeleteRequest(owner, "{\"ids\":[]}")).andExpect(status().isBadRequest());
        mockMvc.perform(bulkDeleteRequest(owner, "{\"ids\":[\"%s\",\"%s\"]}".formatted(first.getId(), foreign.getId())))
                .andExpect(status().isNotFound());
        assertThat(diaryEntryRepository.findAllById(List.of(first.getId(), second.getId(), foreign.getId()))).hasSize(3);

        mockMvc.perform(bulkDeleteRequest(owner, "{\"ids\":[\"%s\",\"%s\"]}".formatted(first.getId(), second.getId())))
                .andExpect(status().isNoContent());
        assertThat(diaryEntryRepository.findAllById(List.of(first.getId(), second.getId()))).isEmpty();
        assertThat(diaryEntryRepository.findById(foreign.getId())).isPresent();
    }

    private MockHttpServletRequestBuilder bulkDeleteRequest(RegisteredUser owner, String body) {
        return delete("/diary/bulk").cookie(owner.accessToken(), owner.csrfToken())
                .header("X-XSRF-TOKEN", owner.csrfToken().getValue())
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    @DisplayName("[deleteAllDiaryEntriesForSeries] Should Remove Every Entry Across All Watch Numbers - When Called")
    void shouldRemoveEveryEntryAcrossAllWatchNumbersWhenDeletingAllForSeries() throws Exception {
        RegisteredUser user = registerUser("wipeallseries");

        mockMvc.perform(createRequest(user, episodeBody("1600", 1, 1, true, true)))
                .andExpect(status().isCreated());
        mockMvc.perform(createRequest(user, episodeBody("1600", 1, 1, true, true)))
                .andExpect(status().isCreated());

        mockMvc.perform(getDiaryRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2));

        mockMvc.perform(deleteAllForSeriesRequest(user, "1600"))
                .andExpect(status().isNoContent());

        mockMvc.perform(getDiaryRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    @DisplayName("[deleteAllDiaryEntriesForSeries] Should Remove All Event Passes And Preserve Independent Opinions - When Called")
    void shouldRemoveAllEventPassesAndPreserveIndependentOpinionsWhenDeletingAllForSeries() throws Exception {
        RegisteredUser user = registerUser("wipepassesopinions");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content series = persistSeries("62011");
        Content firstEpisode = persistEpisode("62011", 1, 1, null, null);
        Content secondEpisode = persistEpisode("62011", 1, 2, null, null);
        DiaryEntry firstPass = persistEntry(entity, firstEpisode, 5, 1, "first pass opinion");
        DiaryEntry secondPass = persistEntry(entity, firstEpisode, 7, 2, "rewatch opinion");
        DiaryEntry siblingEpisodePass = persistEntry(entity, secondEpisode, 9, 1, "sibling opinion");
        Instant now = Instant.now();
        ContentRating rating = contentRatingRepository.saveAndFlush(ContentRating.builder()
                .userId(user.id())
                .contentId(series.getId())
                .contentType(ContentType.SERIES)
                .score(8)
                .createdAt(now)
                .updatedAt(now)
                .build());
        ContentReview review = contentReviewRepository.saveAndFlush(ContentReview.builder()
                .userId(user.id())
                .contentId(series.getId())
                .contentType(ContentType.SERIES)
                .publicationKind(ReviewPublicationKind.WRITTEN_REVIEW)
                .contextKind(ReviewContextKind.MANUAL)
                .comment("independent written review")
                .watchNumber(1)
                .createdAt(now)
                .updatedAt(now)
                .build());

        mockMvc.perform(deleteAllForSeriesRequest(user, "62011"))
                .andExpect(status().isNoContent());

        assertThat(diaryEntryRepository.findById(firstPass.getId())).isEmpty();
        assertThat(diaryEntryRepository.findById(secondPass.getId())).isEmpty();
        assertThat(diaryEntryRepository.findById(siblingEpisodePass.getId())).isEmpty();
        assertThat(contentRatingRepository.findById(rating.getId())).isPresent();
        assertThat(contentReviewRepository.findById(review.getId()))
                .get()
                .extracting(ContentReview::getComment)
                .isEqualTo("independent written review");
    }

    @Test
    @DisplayName("[deleteAllDiaryEntriesForSeries] Should Not Touch Another Series - When Deleting All For One Series")
    void shouldNotTouchAnotherSeriesWhenDeletingAllForOneSeries() throws Exception {
        RegisteredUser user = registerUser("wipeallseriesscope");

        mockMvc.perform(createRequest(user, episodeBody("1601", 1, 1, true, true)))
                .andExpect(status().isCreated());
        mockMvc.perform(createRequest(user, episodeBody("1602", 1, 1, true, true)))
                .andExpect(status().isCreated());

        mockMvc.perform(deleteAllForSeriesRequest(user, "1601"))
                .andExpect(status().isNoContent());

        mockMvc.perform(getDiaryRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[?(@.content.seriesTmdbId == '1601')]").isEmpty());
    }

    @Test
    @DisplayName("[deleteAllDiaryEntriesForSeries] Should Return NoContent - When No Entries Exist For That Series")
    void shouldReturnNoContentWhenNoEntriesExistForThatSeries() throws Exception {
        RegisteredUser user = registerUser("wipeallseriesempty");

        mockMvc.perform(deleteAllForSeriesRequest(user, "999999"))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("[deleteAllDiaryEntriesForSeries] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForDeleteAllForSeries() throws Exception {
        RegisteredUser user = registerUser("wipeallseriesnoauth");

        mockMvc.perform(delete("/diary/series/1600")
                        .cookie(user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[deleteAllDiaryEntriesForSeries] Should Return Forbidden - When Csrf Token Is Missing")
    void shouldReturnForbiddenWhenCsrfTokenIsMissingForDeleteAllForSeries() throws Exception {
        RegisteredUser user = registerUser("wipeallseriesnocsrf");

        mockMvc.perform(delete("/diary/series/1600")
                        .cookie(user.accessToken()))
                .andExpect(status().isForbidden());
    }

    // ---------- POST /diary/bulk ----------

    @Test
    void shouldLogSparseSpecialsWithoutTreatingTheFinaleNumberAsTheEpisodeCount() throws Exception {
        RegisteredUser owner = registerUser("bulksparsespecials");
        lenient().when(tmdbClient.getSeasonFullDetails(eq("1799"), eq(0), any())).thenReturn(foundSeason(0,
                new TmdbEpisodeSummary(1, "First special", null, null, 30, null, null),
                new TmdbEpisodeSummary(4, "Last special", null, null, 60, null, null)));
        String request = """
                {"content":{"type":"SEASON","seriesTmdbId":"1799","seasonNumber":0},"finaleEpisodeNumber":4}
                """;

        mockMvc.perform(bulkRequest(owner, request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.events.length()").value(2))
                .andExpect(jsonPath("$.events[0].entry.content.episodeNumber").value(1))
                .andExpect(jsonPath("$.events[1].entry.content.episodeNumber").value(4))
                .andExpect(jsonPath("$.completions").isEmpty());

        List<Integer> savedEpisodes = jdbcTemplate.queryForList("""
                SELECT c.episode_number FROM diary_entries d JOIN contents c ON c.id = d.content_id
                WHERE d.user_id = ? AND c.series_tmdb_id = '1799' AND c.season_number = 0
                ORDER BY c.episode_number
                """, Integer.class, owner.id());
        assertThat(savedEpisodes).containsExactly(1, 4);
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Create Only Episode Events - When Bulk-Logging A Complete Season")
    void shouldCreateOnlyEpisodeEventsWhenBulkLoggingACompleteSeason() throws Exception {
        RegisteredUser user = registerUser("bulkseasonuser");
        String body = """
                {
                    "content": { "type": "SEASON", "seriesTmdbId": "901", "seasonNumber": 1 },
                    "watchedDate": "2025-03-12",
                    "finaleEpisodeNumber": 3
                }
                """;

        MvcResult bulkResult = mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.events.length()").value(3))
                .andReturn();

        List<String> eventTypes = JsonPath.read(
                bulkResult.getResponse().getContentAsString(), "$.events[*].entry.content.type");
        assertThat(eventTypes).containsOnly("EPISODE");
        List<Boolean> eventIgnoreFlags = JsonPath.read(
                bulkResult.getResponse().getContentAsString(), "$.events[*].entry.ignore");
        assertThat(eventIgnoreFlags).containsOnly(true);

        List<String> persistedTypes = jdbcTemplate.queryForList("""
                SELECT c.type FROM diary_entries d
                JOIN contents c ON c.id = d.content_id
                WHERE d.user_id = ?
                """, String.class, user.id());
        List<Boolean> ignoreFlags = jdbcTemplate.queryForList(
                "SELECT \"ignore\" FROM diary_entries WHERE user_id = ?", Boolean.class, user.id());
        assertThat(persistedTypes).hasSize(3).containsOnly("EPISODE");
        assertThat(ignoreFlags).hasSize(3).containsOnly(true);
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Bulk-Log The Whole Season - When One Episode Was Already Logged Individually Without A Finale Flag")
    void shouldBulkLogTheWholeSeasonWhenOneEpisodeWasAlreadyLoggedIndividuallyWithoutAFinaleFlag() throws Exception {
        RegisteredUser user = registerUser("bulkpreexistingepisode");
        mockMvc.perform(createRequest(user, episodeBody("902", 1, 1, null, null)))
                .andExpect(status().isCreated());

        String bulkBody = """
                {
                    "content": { "type": "SEASON", "seriesTmdbId": "902", "seasonNumber": 1 },
                    "watchedDate": "2025-03-12",
                    "finaleEpisodeNumber": 3
                }
                """;

        MvcResult bulkResult = mockMvc.perform(bulkRequest(user, bulkBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.events.length()").value(2))
                .andReturn();

        List<Integer> createdEpisodeNumbers = JsonPath.read(
                bulkResult.getResponse().getContentAsString(), "$.events[*].entry.content.episodeNumber");
        assertThat(createdEpisodeNumbers).containsExactlyInAnyOrder(2, 3);
        assertThat(diaryEntryRepository.findAll()).hasSize(3);
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Create A New Pass At Watch Number Two - When Bulk-Logging A Complete Season Again")
    void shouldCreateANewPassAtWatchNumberTwoWhenBulkLoggingACompleteSeasonAgain() throws Exception {
        RegisteredUser user = registerUser("bulkseasonpass2");
        String body = """
                {
                    "content": { "type": "SEASON", "seriesTmdbId": "903", "seasonNumber": 1 },
                    "watchedDate": "2025-03-12",
                    "finaleEpisodeNumber": 3
                }
                """;

        mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.events.length()").value(3));

        MvcResult secondPass = mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.events.length()").value(3))
                .andReturn();

        List<Integer> watchNumbers = JsonPath.read(
                secondPass.getResponse().getContentAsString(), "$.events[*].entry.watchNumber");
        assertThat(watchNumbers).containsOnly(2);
        assertThat(diaryEntryRepository.findAll()).hasSize(6);
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Resume The Missing First-Pass Episode Across Seasons - When Bulk-Logging A SERIES")
    void shouldResumeTheMissingFirstPassEpisodeAcrossSeasonsWhenBulkLoggingASeries() throws Exception {
        RegisteredUser user = registerUser("bulkseriescontinuation");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content seasonOneEpisodeOne = persistEpisode("904", 1, 1, null, null);
        Content seasonTwoEpisodeOne = persistEpisode("904", 2, 1, null, null);
        Content seasonTwoEpisodeTwo = persistEpisode("904", 2, 2, true, true);
        persistEntry(entity, seasonOneEpisodeOne);
        persistEntry(entity, seasonTwoEpisodeOne);
        persistEntry(entity, seasonTwoEpisodeTwo);

        String body = """
                {
                    "content": { "type": "SERIES", "tmdbId": "904" },
                    "watchedDate": "2025-03-12",
                    "finaleSeasonNumber": 2,
                    "seasonFinaleEpisodeNumbers": { "1": 2, "2": 2 }
                }
                """;

        MvcResult bulkResult = mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.events.length()").value(1))
                .andReturn();

        List<Integer> createdEpisodeNumbers = JsonPath.read(
                bulkResult.getResponse().getContentAsString(), "$.events[*].entry.content.episodeNumber");
        assertThat(createdEpisodeNumbers).containsExactly(2);
        List<Integer> createdWatchNumbers = JsonPath.read(
                bulkResult.getResponse().getContentAsString(), "$.events[*].entry.watchNumber");
        assertThat(createdWatchNumbers).containsOnly(1);
        List<Boolean> createdIgnoreFlags = JsonPath.read(
                bulkResult.getResponse().getContentAsString(), "$.events[*].entry.ignore");
        assertThat(createdIgnoreFlags).containsOnly(true);
        List<String> createdEntryIds = JsonPath.read(
                bulkResult.getResponse().getContentAsString(), "$.events[*].entry.id");
        assertThat(createdEntryIds).hasSize(1);
        assertThat(createdEntryIds.stream()
                .map(id -> jdbcTemplate.queryForObject(
                        "SELECT \"ignore\" FROM diary_entries WHERE id = ?", Boolean.class, java.util.UUID.fromString(id)))
                .toList())
                .containsOnly(true);
        assertThat(diaryEntryRepository.findAll()).hasSize(4);
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Bulk-Log The Whole Series And Backfill IsSeriesFinale - When The Finale Season Content Already Existed Without It")
    void shouldBulkLogTheWholeSeriesAndBackfillIsSeriesFinaleWhenTheFinaleSeasonContentAlreadyExistedWithoutIt() throws Exception {
        RegisteredUser user = registerUser("bulkpreexistingseason");
        LocalDateTime now = LocalDateTime.now();
        Content finaleSeason = contentRepository.save(Content.builder()
                .type(ContentType.SEASON)
                .seriesTmdbId("904")
                .seasonNumber(2)
                .createdAt(now)
                .updatedAt(now)
                .build());

        String bulkBody = """
                {
                    "content": { "type": "SERIES", "tmdbId": "904" },
                    "watchedDate": "2025-03-12",
                    "finaleSeasonNumber": 2,
                    "seasonFinaleEpisodeNumbers": { "1": 2, "2": 2 }
                }
                """;

        mockMvc.perform(bulkRequest(user, bulkBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.events.length()").value(4));

        Content reloadedFinaleSeason = contentRepository.findById(finaleSeason.getId()).orElseThrow();
        assertThat(reloadedFinaleSeason.getIsSeriesFinale()).isTrue();
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Return TooManyRequests - When The Bulk Rate Limit Is Exceeded")
    void shouldReturnTooManyRequestsWhenTheBulkRateLimitIsExceeded() throws Exception {
        RegisteredUser user = registerUser("bulkratelimit");
        String body = """
                {
                    "content": { "type": "SEASON", "seriesTmdbId": "901", "seasonNumber": 1 },
                    "watchedDate": "2025-03-12",
                    "finaleEpisodeNumber": 3
                }
                """;

        for (int i = 0; i < 10; i++) {
            mockMvc.perform(bulkRequest(user, body.replace("901", "90" + i)))
                    .andExpect(status().isCreated());
        }

        mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value("Too many requests. Try again later."));
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForBulk() throws Exception {
        RegisteredUser user = registerUser("bulknoauth");
        String body = """
                {
                    "content": { "type": "SEASON", "seriesTmdbId": "910", "seasonNumber": 1 },
                    "finaleEpisodeNumber": 2
                }
                """;

        mockMvc.perform(post("/diary/bulk")
                        .cookie(user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Return Forbidden - When Csrf Token Is Missing")
    void shouldReturnForbiddenWhenCsrfTokenIsMissingForBulk() throws Exception {
        RegisteredUser user = registerUser("bulknocsrf");
        String body = """
                {
                    "content": { "type": "SEASON", "seriesTmdbId": "911", "seasonNumber": 1 },
                    "finaleEpisodeNumber": 2
                }
                """;

        mockMvc.perform(post("/diary/bulk")
                        .cookie(user.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Return BadRequest And Not Persist - When The Season Has No Known Finale And FinaleEpisodeNumber Is Absent")
    void shouldReturnBadRequestAndNotPersistWhenTheSeasonHasNoKnownFinaleAndFinaleEpisodeNumberIsAbsent() throws Exception {
        RegisteredUser user = registerUser("bulkmissingfinale");
        when(tmdbClient.getSeasonFullDetails("912", 1, "en-US")).thenReturn(foundSeason(1));
        String body = """
                {
                    "content": { "type": "SEASON", "seriesTmdbId": "912", "seasonNumber": 1 }
                }
                """;

        mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message")
                        .value("finaleEpisodeNumber is required when season 1 has no known finale episode yet"));

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Return BadRequest And Not Persist - When FinaleEpisodeNumber Is Zero")
    void shouldReturnBadRequestAndNotPersistWhenFinaleEpisodeNumberIsZero() throws Exception {
        RegisteredUser user = registerUser("bulkfinalezero");
        String body = """
                {
                    "content": { "type": "SEASON", "seriesTmdbId": "913", "seasonNumber": 1 },
                    "finaleEpisodeNumber": 0
                }
                """;

        mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isBadRequest());

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Return BadRequest And Not Persist - When FinaleEpisodeNumber Exceeds Max")
    void shouldReturnBadRequestAndNotPersistWhenFinaleEpisodeNumberExceedsMax() throws Exception {
        RegisteredUser user = registerUser("bulkfinaleepisodemax");
        String body = """
                {
                    "content": { "type": "SEASON", "seriesTmdbId": "914", "seasonNumber": 1 },
                    "finaleEpisodeNumber": 2001
                }
                """;

        mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isBadRequest());

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Return BadRequest And Not Persist - When FinaleSeasonNumber Exceeds Max")
    void shouldReturnBadRequestAndNotPersistWhenFinaleSeasonNumberExceedsMax() throws Exception {
        RegisteredUser user = registerUser("bulkfinaleseasonmax");
        String body = """
                {
                    "content": { "type": "SERIES", "tmdbId": "915" },
                    "finaleSeasonNumber": 101
                }
                """;

        mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isBadRequest());

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Return BadRequest And Not Persist - When A SeasonFinaleEpisodeNumbers Map Value Exceeds Max")
    void shouldReturnBadRequestAndNotPersistWhenASeasonFinaleEpisodeNumbersMapValueExceedsMax() throws Exception {
        RegisteredUser user = registerUser("bulkseasonmapvaluemax");
        String body = """
                {
                    "content": { "type": "SERIES", "tmdbId": "916" },
                    "finaleSeasonNumber": 2,
                    "seasonFinaleEpisodeNumbers": { "1": 5, "2": 2001 }
                }
                """;

        mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isBadRequest());

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Return BadRequest And Not Persist - When The Content Type Is MOVIE")
    void shouldReturnBadRequestAndNotPersistWhenTheContentTypeIsMovieOnBulk() throws Exception {
        RegisteredUser user = registerUser("bulkmovietype");
        String body = """
                {
                    "content": { "type": "MOVIE", "tmdbId": "550" }
                }
                """;

        mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Bulk logging only supports content of type SEASON or SERIES"));

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Return BadRequest And Not Persist - When WatchedDate Is In The Future")
    void shouldReturnBadRequestAndNotPersistWhenWatchedDateIsInTheFutureOnBulk() throws Exception {
        RegisteredUser user = registerUser("bulkwatcheddatefuture");
        String body = """
                {
                    "content": { "type": "SEASON", "seriesTmdbId": "918", "seasonNumber": 1 },
                    "finaleEpisodeNumber": 2,
                    "watchedDate": "2099-01-01"
                }
                """;

        mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("watchedDate cannot be in the future"));

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Return BadRequest And Not Persist - When A SERIES Bulk WatchedDate Is In The Future")
    void shouldReturnBadRequestAndNotPersistWhenSeriesBulkWatchedDateIsInTheFuture() throws Exception {
        RegisteredUser user = registerUser("bulkserieswatcheddatefuture");
        String body = """
                {
                    "content": { "type": "SERIES", "tmdbId": "9181" },
                    "finaleSeasonNumber": 1,
                    "seasonFinaleEpisodeNumbers": { "1": 2 },
                    "watchedDate": "2099-01-01"
                }
                """;

        mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("watchedDate cannot be in the future"));

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Return BadRequest And Not Persist - When WatchedDate Predates Every Episode's Release Date")
    void shouldReturnBadRequestAndNotPersistWhenWatchedDatePredatesTheFinaleEpisodesReleaseDateOnBulk() throws Exception {
        RegisteredUser user = registerUser("bulkwatcheddatebeforerelease");
        TmdbSeasonFullDetails season919 = new TmdbSeasonFullDetails(
                null, null, null, null, null, 1, List.of(
                        new TmdbEpisodeSummary(1, null, null, "2020-01-01", 45, null, null),
                        new TmdbEpisodeSummary(2, null, null, "2020-01-08", 45, null, null)),
                null, null);
        when(tmdbClient.getSeasonFullDetails("919", 1, "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(season919));
        when(tmdbClient.getCalendarSeasonDetails("919", 1, "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(season919));
        when(tmdbClient.getTvFullDetails(eq("919"), any())).thenReturn(foundTv("919", 0, 2));

        String body = """
                {
                    "content": { "type": "SEASON", "seriesTmdbId": "919", "seasonNumber": 1 },
                    "finaleEpisodeNumber": 2,
                    "watchedDate": "2019-12-31"
                }
                """;

        mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("No episodes in season 1 have been released by 2019-12-31"));

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[createDiaryEntriesInBulk] Should Return BadGateway And Not Persist - When TMDB Is Unavailable While Fetching A Season's Episode Runtimes")
    void shouldReturnBadGatewayAndNotPersistWhenTmdbIsUnavailableOnBulk() throws Exception {
        RegisteredUser user = registerUser("bulktmdbdown");
        when(tmdbClient.getSeasonFullDetails("917", 1, "en-US")).thenReturn(new TmdbLookupResult.Unavailable<>());
        when(tmdbClient.getCalendarSeasonDetails("917", 1, "en-US")).thenReturn(new TmdbLookupResult.Unavailable<>());

        String body = """
                {
                    "content": { "type": "SEASON", "seriesTmdbId": "917", "seasonNumber": 1 },
                    "finaleEpisodeNumber": 2
                }
                """;

        mockMvc.perform(bulkRequest(user, body))
                .andExpect(status().isBadGateway());

        assertThat(diaryEntryRepository.findAll()).isEmpty();
    }
}
