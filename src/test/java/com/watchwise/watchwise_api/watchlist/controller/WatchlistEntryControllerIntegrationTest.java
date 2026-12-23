package com.watchwise.watchwise_api.watchlist.controller;

import com.watchwise.watchwise_api.auth.repository.RefreshTokenRepository;
import com.watchwise.watchwise_api.common.security.CookieUtil;
import com.watchwise.watchwise_api.common.security.RequestThrottler;
import com.watchwise.watchwise_api.common.security.RequestThrottlerTestSupport;
import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieReleaseDate;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieReleaseDates;
import com.watchwise.watchwise_api.common.tmdb.TmdbRegionReleaseDates;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvFullDetails;
import com.watchwise.watchwise_api.content.dto.ContentRefCreationDTO;
import com.watchwise.watchwise_api.content.dto.ContentRefDTO;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.content.service.ContentService;
import com.watchwise.watchwise_api.diaryentry.entity.DiaryEntry;
import com.watchwise.watchwise_api.diaryentry.entity.ImportedWatchAssertion;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryEntryCreationDTO;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryRepository;
import com.watchwise.watchwise_api.diaryentry.repository.ImportedWatchAssertionRepository;
import com.watchwise.watchwise_api.diaryentry.service.DiaryEntryService;
import com.watchwise.watchwise_api.contentreleasedatesnapshot.repository.ContentReleaseDateSnapshotRepository;
import com.watchwise.watchwise_api.follower.entity.Follower;
import com.watchwise.watchwise_api.follower.entity.FollowStatus;
import com.watchwise.watchwise_api.follower.repository.FollowerRepository;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.watchlist.entity.WatchlistEntry;
import com.watchwise.watchwise_api.watchlist.repository.WatchlistEntryRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = com.watchwise_test.WatchwiseIntegrationTestApplication.class)
@AutoConfigureMockMvc
@Testcontainers
class WatchlistEntryControllerIntegrationTest {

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
    private UserRepository userRepository;

    @Autowired
    private com.watchwise.watchwise_api.user.service.TestEmailConfirmationSender emailConfirmationSender;

    @Autowired
    private ContentRepository contentRepository;

    @Autowired
    private ContentReleaseDateSnapshotRepository releaseDateSnapshotRepository;

    @Autowired
    private WatchlistEntryRepository watchlistEntryRepository;

    @Autowired private DiaryEntryRepository diaryEntryRepository;
    @Autowired private ImportedWatchAssertionRepository importedWatchAssertionRepository;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private ContentService contentService;
    @Autowired private DiaryEntryService diaryEntryService;
    @Autowired private JdbcTemplate jdbcTemplate;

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
        watchlistEntryRepository.deleteAll();
        importedWatchAssertionRepository.deleteAll();
        diaryEntryRepository.deleteAll();
        releaseDateSnapshotRepository.deleteAll();
        contentRepository.deleteAll();
        followerRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
        RequestThrottlerTestSupport.reset(requestThrottler);

        lenient().when(tmdbClient.getMovieFullDetails(any(), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbMovieFullDetails(
                        null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)));
        lenient().when(tmdbClient.getTvFullDetails(any(), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbTvFullDetails(
                        null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)));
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

    private MockHttpServletRequestBuilder insertRequest(RegisteredUser actor, ContentType type, String body) {
        return post("/users/me/watchlist/" + type)
                .cookie(actor.accessToken(), actor.csrfToken())
                .header("X-XSRF-TOKEN", actor.csrfToken().getValue())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private MockHttpServletRequestBuilder moveRequest(RegisteredUser actor, ContentType type, UUID watchlistEntryId, String body) {
        return patch("/users/me/watchlist/" + type + "/" + watchlistEntryId)
                .cookie(actor.accessToken(), actor.csrfToken())
                .header("X-XSRF-TOKEN", actor.csrfToken().getValue())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private MockHttpServletRequestBuilder removeRequest(RegisteredUser actor, ContentType type, UUID watchlistEntryId) {
        return delete("/users/me/watchlist/" + type + "/" + watchlistEntryId)
                .cookie(actor.accessToken(), actor.csrfToken())
                .header("X-XSRF-TOKEN", actor.csrfToken().getValue());
    }

    private MockHttpServletRequestBuilder getWatchlistRequest(RegisteredUser viewer, UUID targetUserId, ContentType type) {
        MockHttpServletRequestBuilder request = get("/users/" + targetUserId + "/watchlist")
                .cookie(viewer.accessToken());
        if (type != null) {
            request.param("type", type.name());
        }
        return request;
    }

    private MockHttpServletRequestBuilder getWatchlistViewRequest(RegisteredUser viewer, UUID targetUserId) {
        return get("/users/" + targetUserId + "/watchlist/view")
                .cookie(viewer.accessToken());
    }

    private String contentBody(String tmdbId) {
        return """
                {
                    "tmdbId": "%s"
                }
                """.formatted(tmdbId);
    }

    private String positionBody(Integer position) {
        return """
                {
                    "position": %s
                }
                """.formatted(position);
    }

    private WatchlistEntry persistEntry(User user, Content content, ContentType type, int position) {
        LocalDateTime now = LocalDateTime.now();
        return watchlistEntryRepository.save(WatchlistEntry.builder()
                .user(user)
                .content(content)
                .type(type)
                .position(position)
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

    private void persistWatch(User user, Content content, boolean ignore) {
        diaryEntryRepository.saveAndFlush(DiaryEntry.builder()
                .user(user).content(content).watchedDate(LocalDate.of(2025, 1, 1))
                .watchNumber(1).ignore(ignore)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
    }

    private Content persistEpisode(String seriesTmdbId) {
        LocalDateTime now = LocalDateTime.now();
        return contentRepository.save(Content.builder().type(ContentType.EPISODE)
                .seriesTmdbId(seriesTmdbId).seasonNumber(1).episodeNumber(1)
                .createdAt(now).updatedAt(now).build());
    }

    private void awaitBlockedContentStateLock(UUID ownerId) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        String lockIdentity = "content-state:" + ownerId;
        while (System.nanoTime() < deadline) {
            Integer waiters = jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*) FROM pg_locks
                    WHERE locktype = 'advisory' AND granted = false AND objsubid = 1
                      AND classid = CASE WHEN hashtext(?) < 0 THEN 4294967295::oid ELSE 0::oid END
                      AND objid = (hashtext(?)::bigint & 4294967295)::oid
                    """,
                    Integer.class, lockIdentity, lockIdentity);
            if (waiters != null && waiters > 0) {
                return;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting for the competing request to block", e);
            }
        }
        throw new AssertionError("The competing request did not wait on this owner's content-state lock");
    }

    // ---------- GET /users/{userId}/watchlist ----------

    @Test
    @DisplayName("[getWatchlist] Should Return The Entries Ordered By Position - When Entries Exist")
    void shouldReturnTheEntriesOrderedByPositionWhenEntriesExist() throws Exception {
        RegisteredUser user = registerUser("getwatchlistok");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content fightClub = persistContent("550", ContentType.MOVIE);
        Content pulpFiction = persistContent("680", ContentType.MOVIE);
        persistEntry(entity, pulpFiction, ContentType.MOVIE, 2);
        persistEntry(entity, fightClub, ContentType.MOVIE, 1);

        mockMvc.perform(getWatchlistRequest(user, user.id(), ContentType.MOVIE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].content.tmdbId").value("550"))
                .andExpect(jsonPath("$.content[0].position").value(1))
                .andExpect(jsonPath("$.content[1].content.tmdbId").value("680"))
                .andExpect(jsonPath("$.content[1].position").value(2))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.upcomingCount").value(0));
    }

    @Test
    @DisplayName("[getWatchlist] Should Return Both Types In Global Order - When Type Is Omitted")
    void shouldReturnBothTypesInGlobalOrderWhenTypeIsOmitted() throws Exception {
        RegisteredUser user = registerUser("getwatchlistglobal");
        User entity = userRepository.findById(user.id()).orElseThrow();
        persistEntry(entity, persistContent("550", ContentType.MOVIE), ContentType.MOVIE, 1);
        persistEntry(entity, persistContent("1396", ContentType.SERIES), ContentType.SERIES, 2);
        persistEntry(entity, persistContent("680", ContentType.MOVIE), ContentType.MOVIE, 3);

        mockMvc.perform(getWatchlistRequest(user, user.id(), null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].position").value(org.hamcrest.Matchers.contains(1, 2, 3)))
                .andExpect(jsonPath("$.content[*].type")
                        .value(org.hamcrest.Matchers.contains("MOVIE", "SERIES", "MOVIE")))
                .andExpect(jsonPath("$.totalElements").value(3));
    }

    @Test
    @DisplayName("[getWatchlist] Should Resolve Regional Dates And Count Future Series")
    void shouldResolveRegionalDatesAndCountFutureSeries() throws Exception {
        RegisteredUser user = registerUser("getwatchlistdates");
        User entity = userRepository.findById(user.id()).orElseThrow();
        entity.setPreferredRegion("BR");
        userRepository.save(entity);
        LocalDate usMovie = LocalDate.now().plusDays(5);
        LocalDate futureMovie = LocalDate.now().plusDays(10);
        LocalDate futureSeries = LocalDate.now().plusDays(20);
        LocalDate today = LocalDate.now();

        when(tmdbClient.getMovieFullDetails(eq("550"), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbMovieFullDetails(
                        "550", "Fight Club", new TmdbMovieReleaseDates("550", List.of(
                                new TmdbRegionReleaseDates("US", List.of(
                                        new TmdbMovieReleaseDate(null, null, usMovie.toString(), null, 3))),
                                new TmdbRegionReleaseDates("BR", List.of(
                                        new TmdbMovieReleaseDate(null, null, futureMovie.toString(), null, 3))))))));
        when(tmdbClient.getTvFullDetails(eq("1396"), any()))
                .thenReturn(new TmdbLookupResult.Found<>(tvDetails("1396", futureSeries.toString())));
        when(tmdbClient.getTvFullDetails(eq("9999"), any()))
                .thenReturn(new TmdbLookupResult.Found<>(tvDetails("9999", today.toString())));

        persistEntry(entity, persistContent("550", ContentType.MOVIE), ContentType.MOVIE, 1);
        persistEntry(entity, persistContent("1396", ContentType.SERIES), ContentType.SERIES, 2);
        persistEntry(entity, persistContent("9999", ContentType.SERIES), ContentType.SERIES, 3);
        persistEntry(entity, persistContent("680", ContentType.MOVIE), ContentType.MOVIE, 4);

        mockMvc.perform(getWatchlistRequest(user, user.id(), null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].releaseDate").value(futureMovie.toString()))
                .andExpect(jsonPath("$.content[1].releaseDate").value(futureSeries.toString()))
                .andExpect(jsonPath("$.content[2].releaseDate").value(today.toString()))
                .andExpect(jsonPath("$.content[3].releaseDate").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.upcomingCount").value(1));
    }

    private TmdbTvFullDetails tvDetails(String id, String firstAirDate) {
        return new TmdbTvFullDetails(
                id, null, null, null, null, null, firstAirDate,
                null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    @Test
    @DisplayName("[getWatchlist] Should Return Empty Page - When User Has No Entries Of That Type")
    void shouldReturnEmptyPageWhenUserHasNoEntriesOfThatType() throws Exception {
        RegisteredUser user = registerUser("getwatchlistempty");

        mockMvc.perform(getWatchlistRequest(user, user.id(), ContentType.MOVIE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    @DisplayName("[getWatchlist] Should Paginate Results - When Page And Size Are Provided")
    void shouldPaginateResultsWhenPageAndSizeAreProvided() throws Exception {
        RegisteredUser user = registerUser("getwatchlistpage");
        User entity = userRepository.findById(user.id()).orElseThrow();
        persistEntry(entity, persistContent("1", ContentType.MOVIE), ContentType.MOVIE, 1);
        persistEntry(entity, persistContent("2", ContentType.MOVIE), ContentType.MOVIE, 2);
        persistEntry(entity, persistContent("3", ContentType.MOVIE), ContentType.MOVIE, 3);

        mockMvc.perform(getWatchlistRequest(user, user.id(), ContentType.MOVIE).param("page", "2").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].content.tmdbId").value("2"))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.hasNext").value(true));
    }

    @Test
    @DisplayName("[getWatchlist] Should Return NotFound - When Target User Does Not Exist")
    void shouldReturnNotFoundWhenTargetUserDoesNotExist() throws Exception {
        RegisteredUser viewer = registerUser("getwatchlistnotfound");

        mockMvc.perform(getWatchlistRequest(viewer, UUID.randomUUID(), ContentType.MOVIE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("User not found"));
    }

    @Test
    @DisplayName("[getWatchlist] Should Return BadRequest - When Type Is Season")
    void shouldReturnBadRequestWhenTypeIsSeason() throws Exception {
        RegisteredUser user = registerUser("getwatchlistseason");

        mockMvc.perform(getWatchlistRequest(user, user.id(), ContentType.SEASON))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[getWatchlist] Should Return BadRequest - When Type Is Episode")
    void shouldReturnBadRequestWhenTypeIsEpisode() throws Exception {
        RegisteredUser user = registerUser("getwatchlistepisode");

        mockMvc.perform(getWatchlistRequest(user, user.id(), ContentType.EPISODE))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[getWatchlist] Should Return BadRequest - When Page Number Is Negative")
    void shouldReturnBadRequestWhenPageNumberIsNegative() throws Exception {
        RegisteredUser user = registerUser("getwatchlistnegpage");

        mockMvc.perform(getWatchlistRequest(user, user.id(), ContentType.MOVIE).param("page", "-1"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[getWatchlist] Should Return BadRequest With Consistent Body - When Type Is Not A Valid Enum Value")
    void shouldReturnBadRequestWithConsistentBodyWhenTypeIsNotAValidEnumValue() throws Exception {
        RegisteredUser user = registerUser("getwatchlistinvalidenum");

        mockMvc.perform(get("/users/" + user.id() + "/watchlist")
                        .param("type", "NOT_A_TYPE")
                        .cookie(user.accessToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").exists())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Accepted values: MOVIE, SERIES")))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("SEASON"))))
                .andExpect(jsonPath("$.detail").doesNotExist());
    }

    @Test
    @DisplayName("[getWatchlistView] Should Return Visual Page Envelope - When Owner Has Entries")
    void shouldReturnVisualPageEnvelopeWhenOwnerHasEntries() throws Exception {
        RegisteredUser user = registerUser("getwatchlistviewok");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content content = contentRepository.save(Content.builder()
                .tmdbId("550")
                .type(ContentType.MOVIE)
                .runtimeMinutes(120)
                .genres(List.of("Drama"))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build());
        persistEntry(entity, content, ContentType.MOVIE, 1);
        Content otherTypeContent = contentRepository.save(Content.builder()
                .tmdbId("1396")
                .type(ContentType.SERIES)
                .genres(List.of("Comedy"))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build());
        persistEntry(entity, otherTypeContent, ContentType.SERIES, 2);

        long contentCountBefore = contentRepository.count();
        mockMvc.perform(getWatchlistViewRequest(user, user.id())
                        .param("type", "MOVIE")
                        .param("genre", "Drama")
                        .param("status", "ALL")
                        .param("sort", "DATE_ADDED")
                        .param("direction", "DESC")
                        .param("page", "1")
                        .param("size", "30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").exists())
                .andExpect(jsonPath("$.content[0].card.type").value("MOVIE"))
                .andExpect(jsonPath("$.content[0].position").value(1))
                .andExpect(jsonPath("$.content[0].status").value("NEW"))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(30))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.aggregate.totalCount").value(1))
                .andExpect(jsonPath("$.aggregate.movieCount").value(1))
                .andExpect(jsonPath("$.aggregate.seriesCount").value(0))
                .andExpect(jsonPath("$.aggregate.totalRuntimeMinutes").value(120))
                .andExpect(jsonPath("$.aggregate.upcomingCount").value(0))
                .andExpect(jsonPath("$.availableGenres.length()").value(2))
                .andExpect(jsonPath("$.availableGenres[0]").value("Comedy"))
                .andExpect(jsonPath("$.availableGenres[1]").value("Drama"));
        assertThat(contentRepository.count()).isEqualTo(contentCountBefore);
    }

    @Test
    void shouldClassifyOnlyStartedSeriesWithRegularEpisodesRemaining() throws Exception {
        RegisteredUser owner = registerUser("watchstatusowner");
        RegisteredUser visitor = registerUser("watchstatusviewer");
        User entity = userRepository.findById(owner.id()).orElseThrow();
        persistEntry(entity, persistContent("900001", ContentType.SERIES), ContentType.SERIES, 1);
        persistEntry(entity, persistContent("900002", ContentType.SERIES), ContentType.SERIES, 2);
        persistEntry(entity, persistContent("900003", ContentType.SERIES), ContentType.SERIES, 3);
        persistEntry(entity, persistContent("900004", ContentType.SERIES), ContentType.SERIES, 4);
        persistWatch(entity, persistEpisode("900001"), false);
        persistWatch(entity, persistEpisode("900003"), false);
        persistWatch(entity, contentRepository.save(Content.builder().type(ContentType.EPISODE)
                .seriesTmdbId("900004").seasonNumber(0).episodeNumber(1)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build()), false);
        jdbcTemplate.update("""
                INSERT INTO series_progress_metadata
                  (series_tmdb_id, regular_released_episode_count, total_known_runtime,
                   known_runtime_episode_count, refreshed_at)
                VALUES ('900001', 2, 40, 2, now()), ('900003', 1, 20, 1, now())
                """);

        mockMvc.perform(getWatchlistViewRequest(visitor, owner.id())
                        .param("type", "SERIES").param("status", "IN_PROGRESS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.aggregate.totalCount").value(1))
                .andExpect(jsonPath("$.content[0].card.tmdbId").value("900001"))
                .andExpect(jsonPath("$.content[0].status").value("IN_PROGRESS"));

        jdbcTemplate.update("""
                UPDATE series_progress_metadata SET regular_released_episode_count = 2
                WHERE series_tmdb_id = '900003'
                """);
        mockMvc.perform(getWatchlistViewRequest(owner, owner.id())
                        .param("type", "SERIES").param("status", "IN_PROGRESS")
                        .param("sort", "DATE_ADDED").param("direction", "ASC")
                        .param("size", "1").param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content[0].status").value("IN_PROGRESS"));

        jdbcTemplate.update("DELETE FROM series_progress_metadata WHERE series_tmdb_id IN ('900001','900003')");
    }

    @Test
    @DisplayName("[getWatchlistView] Should Return BadRequest - When Sort Or Status Is Invalid")
    void shouldReturnBadRequestWhenSortOrStatusIsInvalid() throws Exception {
        RegisteredUser user = registerUser("getwatchlistviewinvalid");

        mockMvc.perform(getWatchlistViewRequest(user, user.id()).param("sort", "UNKNOWN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Accepted values")))
                .andExpect(jsonPath("$.detail").doesNotExist());

        mockMvc.perform(getWatchlistViewRequest(user, user.id()).param("status", "UNKNOWN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Accepted values")))
                .andExpect(jsonPath("$.detail").doesNotExist());

        mockMvc.perform(getWatchlistViewRequest(user, user.id()).param("direction", "SIDEWAYS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("direction")))
                .andExpect(jsonPath("$.detail").doesNotExist());
    }

    @Test
    @DisplayName("[getWatchlistView] Should Respect Private Profile Visibility")
    void shouldRespectPrivateProfileVisibility() throws Exception {
        RegisteredUser viewer = registerUser("getwatchlistviewviewer");
        RegisteredUser target = registerUser("getwatchlistviewprivate", false);

        mockMvc.perform(getWatchlistViewRequest(viewer, target.id()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This user profile is private"));
    }

    @Test
    @DisplayName("[getWatchlist] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForGet() throws Exception {
        RegisteredUser user = registerUser("getwatchlistnoauth");

        mockMvc.perform(get("/users/" + user.id() + "/watchlist").param("type", "MOVIE"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[getWatchlist] Should Return Forbidden - When Target Profile Is Private And Viewer Is Not An Accepted Follower")
    void shouldReturnForbiddenWhenTargetProfileIsPrivateAndViewerIsNotAnAcceptedFollower() throws Exception {
        RegisteredUser viewer = registerUser("getwatchlistforbiddenviewer");
        RegisteredUser target = registerUser("getwatchlistforbiddentarget", false);

        mockMvc.perform(getWatchlistRequest(viewer, target.id(), ContentType.MOVIE))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This user profile is private"));
    }

    @Test
    @DisplayName("[getWatchlist] Should Return Entries - When Target Profile Is Private And Viewer Is An Accepted Follower")
    void shouldReturnEntriesWhenTargetProfileIsPrivateAndViewerIsAnAcceptedFollower() throws Exception {
        RegisteredUser viewer = registerUser("getwatchlistacceptedviewer");
        RegisteredUser target = registerUser("getwatchlistacceptedtarget", false);
        persistFollow(viewer.id(), target.id(), FollowStatus.ACCEPTED);

        mockMvc.perform(getWatchlistRequest(viewer, target.id(), ContentType.MOVIE))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("[getWatchlist] Should Return Entries - When Target Profile Is Private And Viewer Is The Target Themselves")
    void shouldReturnEntriesWhenTargetProfileIsPrivateAndViewerIsTheTargetThemselves() throws Exception {
        RegisteredUser target = registerUser("getwatchlistselftarget", false);

        mockMvc.perform(getWatchlistRequest(target, target.id(), ContentType.MOVIE))
                .andExpect(status().isOk());
    }

    // ---------- POST /users/me/watchlist/{type} ----------

    @Test
    @DisplayName("[insertEntry] Should Reject Series - When One Episode Was Watched With Ignore")
    void shouldRejectSeriesWhenEpisodeWasWatchedWithIgnore() throws Exception {
        RegisteredUser actor = registerUser("watchedepisodeignore");
        persistWatch(userRepository.getReferenceById(actor.id()), persistEpisode("1396"), true);

        mockMvc.perform(insertRequest(actor, ContentType.SERIES, contentBody("1396")))
                .andExpect(status().isConflict());
        assertThat(watchlistEntryRepository.findByUserIdAndTypeOrderByPositionAsc(actor.id(), ContentType.SERIES))
                .isEmpty();
    }

    @Test
    @DisplayName("[insertEntry] Should Reject Series - When Unknown Import Assertion Exists")
    void shouldRejectSeriesWhenUnknownImportAssertionExists() throws Exception {
        RegisteredUser actor = registerUser("unknownimportwatch");
        importedWatchAssertionRepository.saveAndFlush(ImportedWatchAssertion.builder()
                .user(userRepository.getReferenceById(actor.id())).content(persistEpisode("1396"))
                .sourceNamespace("TRAKT").objectKind("episode").sourceId("episode-1396-1-1")
                .coverage("UNKNOWN").createdAt(LocalDateTime.now()).build());

        mockMvc.perform(insertRequest(actor, ContentType.SERIES, contentBody("1396")))
                .andExpect(status().isConflict());
        assertThat(watchlistEntryRepository.findByUserIdAndTypeOrderByPositionAsc(actor.id(), ContentType.SERIES))
                .isEmpty();
    }

    @Test
    @DisplayName("[insertEntry] Should Reject Movie - When Movie Was Watched")
    void shouldRejectMovieWhenWatched() throws Exception {
        RegisteredUser actor = registerUser("watchedmovieinsert");
        persistWatch(userRepository.getReferenceById(actor.id()), persistContent("550", ContentType.MOVIE), false);

        mockMvc.perform(insertRequest(actor, ContentType.MOVIE, contentBody("550")))
                .andExpect(status().isConflict());
        assertThat(watchlistEntryRepository.findByUserIdAndTypeOrderByPositionAsc(actor.id(), ContentType.MOVIE))
                .isEmpty();
    }

    @Test
    @DisplayName("[insertEntry] Should Reject Concurrent Diary Write - When The Watchlist Insert Waits For Its Lock")
    void shouldRejectConcurrentDiaryWriteWhenWatchlistInsertWaitsForItsLock() throws Exception {
        RegisteredUser actor = registerUser("watchlistdiaryrace");
        ContentRefDTO movie = contentService.getOrCreateReference(new ContentRefCreationDTO(
                "550", ContentType.MOVIE, null, null, null, null, null));
        DiaryEntryCreationDTO diaryRequest = new DiaryEntryCreationDTO(
                new ContentRefCreationDTO("550", ContentType.MOVIE, null, null, null, null, null),
                null, null, LocalDate.of(2025, 1, 1), null, null, null);
        CountDownLatch started = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var insertion = transactionTemplate.execute(ignored -> {
                diaryEntryService.createDiaryEntry(actor.id(), diaryRequest);
                var future = executor.submit(() -> {
                    started.countDown();
                    return mockMvc.perform(insertRequest(actor, ContentType.MOVIE, contentBody("550")))
                            .andReturn().getResponse().getStatus();
                });
                try {
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                    awaitBlockedContentStateLock(actor.id());
                    assertThat(future.isDone()).isFalse();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
                return future;
            });
            assertThat(insertion.get(10, TimeUnit.SECONDS)).isEqualTo(409);
        }
        assertThat(diaryEntryRepository.findWatchedDirectContentIds(actor.id(), List.of(movie.id())))
                .containsExactly(movie.id());
        assertThat(watchlistEntryRepository.findByUserIdAndTypeOrderByPositionAsc(actor.id(), ContentType.MOVIE))
                .isEmpty();
    }

    @Test
    @DisplayName("[insertEntry] Should Return Created And Persist At Position One - When Watchlist Is Empty")
    void shouldReturnCreatedAndPersistAtPositionOneWhenWatchlistIsEmpty() throws Exception {
        RegisteredUser user = registerUser("insertwatchlistempty");

        mockMvc.perform(insertRequest(user, ContentType.MOVIE, contentBody("550")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.position").value(1))
                .andExpect(jsonPath("$.type").value("MOVIE"))
                .andExpect(jsonPath("$.content.tmdbId").value("550"));

        User entity = userRepository.findById(user.id()).orElseThrow();
        assertThat(watchlistEntryRepository.findByUserIdAndTypeOrderByPositionAsc(entity.getId(), ContentType.MOVIE))
                .hasSize(1);
    }

    @Test
    @DisplayName("[insertEntry] Should Append At The Last Position - When Watchlist Already Has Entries")
    void shouldAppendAtTheLastPositionWhenWatchlistAlreadyHasEntries() throws Exception {
        RegisteredUser user = registerUser("insertwatchlistappend");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content fightClub = persistContent("550", ContentType.MOVIE);
        persistEntry(entity, fightClub, ContentType.MOVIE, 1);

        mockMvc.perform(insertRequest(user, ContentType.MOVIE, contentBody("680")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.position").value(2))
                .andExpect(jsonPath("$.content.tmdbId").value("680"));

        var entries = watchlistEntryRepository.findByUserIdAndTypeOrderByPositionAsc(entity.getId(), ContentType.MOVIE);
        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).getContent().getId()).isEqualTo(fightClub.getId());
        assertThat(entries.get(0).getPosition()).isEqualTo(1);
        assertThat(entries.get(1).getPosition()).isEqualTo(2);
    }

    @Test
    @DisplayName("[insertEntry] Should Return Conflict - When Content Is Already In The Watchlist")
    void shouldReturnConflictWhenContentIsAlreadyInTheWatchlist() throws Exception {
        RegisteredUser user = registerUser("insertwatchlistconflict");

        mockMvc.perform(insertRequest(user, ContentType.MOVIE, contentBody("550")))
                .andExpect(status().isCreated());

        mockMvc.perform(insertRequest(user, ContentType.MOVIE, contentBody("550")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("This content is already in your watchlist"));
    }

    @Test
    @DisplayName("[insertEntry] Should Return BadRequest - When Type Is Season")
    void shouldReturnBadRequestWhenInsertingWithTypeSeason() throws Exception {
        RegisteredUser user = registerUser("insertwatchlistseason");

        mockMvc.perform(insertRequest(user, ContentType.SEASON, contentBody("550")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[insertEntry] Should Return BadRequest And Not Persist - When TmdbId Field Is Missing")
    void shouldReturnBadRequestAndNotPersistWhenTmdbIdFieldIsMissing() throws Exception {
        RegisteredUser user = registerUser("insertwatchlistmissing");

        mockMvc.perform(insertRequest(user, ContentType.MOVIE, "{}"))
                .andExpect(status().isBadRequest());

        User entity = userRepository.findById(user.id()).orElseThrow();
        assertThat(watchlistEntryRepository.findByUserIdAndTypeOrderByPositionAsc(entity.getId(), ContentType.MOVIE)).isEmpty();
    }

    @Test
    @DisplayName("[insertEntry] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForInsert() throws Exception {
        RegisteredUser user = registerUser("insertwatchlistnoauth");

        mockMvc.perform(post("/users/me/watchlist/MOVIE")
                        .cookie(user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(contentBody("550")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[insertEntry] Should Return Forbidden - When Csrf Token Is Missing")
    void shouldReturnForbiddenWhenCsrfTokenIsMissingForInsert() throws Exception {
        RegisteredUser user = registerUser("insertwatchlistnocsrf");

        mockMvc.perform(post("/users/me/watchlist/MOVIE")
                        .cookie(user.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(contentBody("550")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("[insertEntry] Should Return TooManyRequests - When Requests From The Same User Exceed The Configured Max")
    void shouldReturnTooManyRequestsWhenRequestsFromTheSameUserExceedTheConfiguredMax() throws Exception {
        RegisteredUser user = registerUser("throttleinsertwatchlist");

        for (int i = 0; i < 20; i++) {
            mockMvc.perform(insertRequest(user, ContentType.MOVIE, contentBody("t" + i)))
                    .andExpect(status().isCreated());
        }

        mockMvc.perform(insertRequest(user, ContentType.MOVIE, contentBody("t20")))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value("Too many requests. Try again later."));
    }

    @Test
    @DisplayName("[insertEntry] Should Not Block A Different User - When Another User Is Rate Limited")
    void shouldNotBlockADifferentUserWhenAnotherUserIsRateLimited() throws Exception {
        RegisteredUser userA = registerUser("watchlistactionuserA");
        RegisteredUser userB = registerUser("watchlistactionuserB");

        for (int i = 0; i < 20; i++) {
            mockMvc.perform(insertRequest(userA, ContentType.MOVIE, contentBody("t" + i)))
                    .andExpect(status().isCreated());
        }
        mockMvc.perform(insertRequest(userA, ContentType.MOVIE, contentBody("t20")))
                .andExpect(status().isTooManyRequests());

        mockMvc.perform(insertRequest(userB, ContentType.MOVIE, contentBody("550")))
                .andExpect(status().isCreated());
    }

    // ---------- PATCH /users/me/watchlist/{type}/{watchlistEntryId} ----------

    @Test
    @DisplayName("[moveEntry] Should Move Forward And Shift Entries Between New And Old Position - When Position Is Earlier")
    void shouldMoveForwardAndShiftEntriesBetweenNewAndOldPositionWhenPositionIsEarlier() throws Exception {
        RegisteredUser user = registerUser("movewatchlistforward");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content content1 = persistContent("1", ContentType.MOVIE);
        Content content2 = persistContent("2", ContentType.MOVIE);
        Content content3 = persistContent("3", ContentType.MOVIE);
        WatchlistEntry a = persistEntry(entity, content1, ContentType.MOVIE, 1);
        WatchlistEntry b = persistEntry(entity, content2, ContentType.MOVIE, 2);
        WatchlistEntry c = persistEntry(entity, content3, ContentType.MOVIE, 3);

        mockMvc.perform(moveRequest(user, ContentType.MOVIE, c.getId(), positionBody(1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.position").value(1))
                .andExpect(jsonPath("$.content.tmdbId").value("3"));

        var entries = watchlistEntryRepository.findByUserIdAndTypeOrderByPositionAsc(entity.getId(), ContentType.MOVIE);
        assertThat(entries).extracting(e -> e.getContent().getId()).containsExactly(content3.getId(), content1.getId(), content2.getId());
        assertThat(entries).extracting(WatchlistEntry::getPosition).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("[moveEntry] Should Move Backward And Shift Entries Between Old And New Position - When Position Is Later")
    void shouldMoveBackwardAndShiftEntriesBetweenOldAndNewPositionWhenPositionIsLater() throws Exception {
        RegisteredUser user = registerUser("movewatchlistbackward");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content content1 = persistContent("1", ContentType.MOVIE);
        Content content2 = persistContent("2", ContentType.MOVIE);
        Content content3 = persistContent("3", ContentType.MOVIE);
        WatchlistEntry a = persistEntry(entity, content1, ContentType.MOVIE, 1);
        WatchlistEntry b = persistEntry(entity, content2, ContentType.MOVIE, 2);
        WatchlistEntry c = persistEntry(entity, content3, ContentType.MOVIE, 3);

        mockMvc.perform(moveRequest(user, ContentType.MOVIE, a.getId(), positionBody(3)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.position").value(3))
                .andExpect(jsonPath("$.content.tmdbId").value("1"));

        var entries = watchlistEntryRepository.findByUserIdAndTypeOrderByPositionAsc(entity.getId(), ContentType.MOVIE);
        assertThat(entries).extracting(e -> e.getContent().getId()).containsExactly(content2.getId(), content3.getId(), content1.getId());
        assertThat(entries).extracting(WatchlistEntry::getPosition).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("[moveEntry] Should Return Ok Without Changing Order - When Position Equals The Current Position")
    void shouldReturnOkWithoutChangingOrderWhenPositionEqualsTheCurrentPosition() throws Exception {
        RegisteredUser user = registerUser("movewatchlistnoop");
        User entity = userRepository.findById(user.id()).orElseThrow();
        Content content1 = persistContent("1", ContentType.MOVIE);
        Content content2 = persistContent("2", ContentType.MOVIE);
        WatchlistEntry a = persistEntry(entity, content1, ContentType.MOVIE, 1);
        WatchlistEntry b = persistEntry(entity, content2, ContentType.MOVIE, 2);

        mockMvc.perform(moveRequest(user, ContentType.MOVIE, a.getId(), positionBody(1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.position").value(1));

        var entries = watchlistEntryRepository.findByUserIdAndTypeOrderByPositionAsc(entity.getId(), ContentType.MOVIE);
        assertThat(entries).extracting(e -> e.getContent().getId()).containsExactly(content1.getId(), content2.getId());
    }

    @Test
    @DisplayName("[moveEntry] Should Return BadRequest - When Position Is Greater Than The Current Entry Count")
    void shouldReturnBadRequestWhenPositionIsGreaterThanTheCurrentEntryCount() throws Exception {
        RegisteredUser user = registerUser("movewatchlisttoofar");
        User entity = userRepository.findById(user.id()).orElseThrow();
        WatchlistEntry a = persistEntry(entity, persistContent("1", ContentType.MOVIE), ContentType.MOVIE, 1);

        mockMvc.perform(moveRequest(user, ContentType.MOVIE, a.getId(), positionBody(2)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[moveEntry] Should Return BadRequest - When Position Is Below One")
    void shouldReturnBadRequestWhenPositionIsBelowOne() throws Exception {
        RegisteredUser user = registerUser("movewatchlistbelowone");
        User entity = userRepository.findById(user.id()).orElseThrow();
        WatchlistEntry a = persistEntry(entity, persistContent("1", ContentType.MOVIE), ContentType.MOVIE, 1);

        mockMvc.perform(moveRequest(user, ContentType.MOVIE, a.getId(), positionBody(0)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[moveEntry] Should Return BadRequest - When Type Is Season")
    void shouldReturnBadRequestWhenMovingWithTypeSeason() throws Exception {
        RegisteredUser user = registerUser("movewatchlistseason");

        mockMvc.perform(moveRequest(user, ContentType.SEASON, UUID.randomUUID(), positionBody(1)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[moveEntry] Should Return NotFound - When Entry Does Not Exist")
    void shouldReturnNotFoundWhenEntryDoesNotExistOnMove() throws Exception {
        RegisteredUser user = registerUser("movewatchlistnotfound");

        mockMvc.perform(moveRequest(user, ContentType.MOVIE, UUID.randomUUID(), positionBody(1)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Watchlist entry not found"));
    }

    @Test
    @DisplayName("[moveEntry] Should Return NotFound - When Entry Belongs To A Different User")
    void shouldReturnNotFoundWhenEntryBelongsToADifferentUserOnMove() throws Exception {
        RegisteredUser owner = registerUser("movewatchlistowner");
        RegisteredUser intruder = registerUser("movewatchlistintruder");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        WatchlistEntry entry = persistEntry(ownerEntity, persistContent("550", ContentType.MOVIE), ContentType.MOVIE, 1);

        mockMvc.perform(moveRequest(intruder, ContentType.MOVIE, entry.getId(), positionBody(1)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Watchlist entry not found"));
    }

    @Test
    @DisplayName("[moveEntry] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForMove() throws Exception {
        RegisteredUser user = registerUser("movewatchlistnoauth");

        mockMvc.perform(patch("/users/me/watchlist/MOVIE/" + UUID.randomUUID())
                        .cookie(user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(positionBody(1)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[moveEntry] Should Return Forbidden - When Csrf Token Is Missing")
    void shouldReturnForbiddenWhenCsrfTokenIsMissingForMove() throws Exception {
        RegisteredUser user = registerUser("movewatchlistnocsrf");

        mockMvc.perform(patch("/users/me/watchlist/MOVIE/" + UUID.randomUUID())
                        .cookie(user.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(positionBody(1)))
                .andExpect(status().isForbidden());
    }

    // ---------- DELETE /users/me/watchlist/{type}/{watchlistEntryId} ----------

    @Test
    void shouldDeleteByTmdbIdForTheCurrentOwnerAndClosePositionsOnlyOnce() throws Exception {
        RegisteredUser owner = registerUser("watchlisttmdbowner");
        RegisteredUser other = registerUser("watchlisttmdbother");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        User otherEntity = userRepository.findById(other.id()).orElseThrow();
        Content movie = persistContent("550", ContentType.MOVIE);
        Content series = persistContent("550", ContentType.SERIES);
        WatchlistEntry removed = persistEntry(ownerEntity, movie, ContentType.MOVIE, 1);
        WatchlistEntry sameIdDifferentType = persistEntry(ownerEntity, series, ContentType.SERIES, 2);
        WatchlistEntry foreign = persistEntry(otherEntity, movie, ContentType.MOVIE, 1);

        String path = "/users/me/watchlist/MOVIE/by-tmdb/550";
        mockMvc.perform(delete(path).cookie(owner.accessToken())).andExpect(status().isForbidden());
        mockMvc.perform(delete(path).cookie(owner.csrfToken()).header("X-XSRF-TOKEN", owner.csrfToken().getValue()))
                .andExpect(status().isUnauthorized());
        for (int attempt = 0; attempt < 2; attempt++) {
            mockMvc.perform(delete(path).cookie(owner.accessToken(), owner.csrfToken())
                            .header("X-XSRF-TOKEN", owner.csrfToken().getValue()))
                    .andExpect(status().isNoContent());
        }
        assertThat(watchlistEntryRepository.findById(removed.getId())).isEmpty();
        assertThat(watchlistEntryRepository.findById(sameIdDifferentType.getId()).orElseThrow().getPosition()).isEqualTo(1);
        assertThat(watchlistEntryRepository.findById(foreign.getId())).isPresent();
    }

    @Test
    @DisplayName("[removeEntry] Should Return NoContent And Close The Gap - When Entry Exists")
    void shouldReturnNoContentAndCloseTheGapWhenEntryExists() throws Exception {
        RegisteredUser user = registerUser("removewatchlistok");
        User entity = userRepository.findById(user.id()).orElseThrow();
        WatchlistEntry toRemove = persistEntry(entity, persistContent("550", ContentType.MOVIE), ContentType.MOVIE, 1);
        Content pulpFiction = persistContent("680", ContentType.MOVIE);
        persistEntry(entity, pulpFiction, ContentType.MOVIE, 2);

        mockMvc.perform(removeRequest(user, ContentType.MOVIE, toRemove.getId()))
                .andExpect(status().isNoContent());

        var entries = watchlistEntryRepository.findByUserIdAndTypeOrderByPositionAsc(entity.getId(), ContentType.MOVIE);
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).getContent().getId()).isEqualTo(pulpFiction.getId());
        assertThat(entries.get(0).getPosition()).isEqualTo(1);
    }

    @Test
    @DisplayName("[removeEntry] Should Return NotFound - When Entry Does Not Exist")
    void shouldReturnNotFoundWhenEntryDoesNotExist() throws Exception {
        RegisteredUser user = registerUser("removewatchlistnotfound");

        mockMvc.perform(removeRequest(user, ContentType.MOVIE, UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Watchlist entry not found"));
    }

    @Test
    @DisplayName("[removeEntry] Should Return NotFound - When Entry Belongs To A Different User")
    void shouldReturnNotFoundWhenEntryBelongsToADifferentUser() throws Exception {
        RegisteredUser owner = registerUser("removewatchlistowner");
        RegisteredUser intruder = registerUser("removewatchlistintruder");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        WatchlistEntry entry = persistEntry(ownerEntity, persistContent("550", ContentType.MOVIE), ContentType.MOVIE, 1);

        mockMvc.perform(removeRequest(intruder, ContentType.MOVIE, entry.getId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Watchlist entry not found"));

        assertThat(watchlistEntryRepository.findById(entry.getId())).isPresent();
    }

    @Test
    @DisplayName("[removeEntry] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForRemove() throws Exception {
        RegisteredUser user = registerUser("removewatchlistnoauth");

        mockMvc.perform(delete("/users/me/watchlist/MOVIE/" + UUID.randomUUID())
                        .cookie(user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[removeEntry] Should Return Forbidden - When Csrf Token Is Missing")
    void shouldReturnForbiddenWhenCsrfTokenIsMissingForRemove() throws Exception {
        RegisteredUser user = registerUser("removewatchlistnocsrf");

        mockMvc.perform(delete("/users/me/watchlist/MOVIE/" + UUID.randomUUID())
                        .cookie(user.accessToken()))
                .andExpect(status().isForbidden());
    }
}
