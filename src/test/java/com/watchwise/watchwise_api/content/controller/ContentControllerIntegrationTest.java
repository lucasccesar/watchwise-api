package com.watchwise.watchwise_api.content.controller;

import com.watchwise.watchwise_api.auth.repository.RefreshTokenRepository;
import com.watchwise.watchwise_api.calendar.entity.CalendarScheduleCompleteness;
import com.watchwise.watchwise_api.calendar.entity.CalendarScheduleSnapshot;
import com.watchwise.watchwise_api.calendar.repository.CalendarScheduleCompletenessRepository;
import com.watchwise.watchwise_api.calendar.repository.CalendarScheduleSnapshotRepository;
import com.watchwise.watchwise_api.common.security.CookieUtil;
import com.watchwise.watchwise_api.common.security.RequestThrottler;
import com.watchwise.watchwise_api.common.security.RequestThrottlerTestSupport;
import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbAggregateCredits;
import com.watchwise.watchwise_api.common.tmdb.TmdbAggregateCrewJob;
import com.watchwise.watchwise_api.common.tmdb.TmdbAggregateCrewMember;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbExternalIds;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbGenre;
import com.watchwise.watchwise_api.common.tmdb.TmdbProductionCountry;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieReleaseDates;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvContentRatings;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvFullDetails;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.contentposter.entity.UserContentPoster;
import com.watchwise.watchwise_api.contentposter.repository.UserContentPosterRepository;
import com.watchwise.watchwise_api.contentreview.entity.ContentReview;
import com.watchwise.watchwise_api.contentreview.entity.ReviewContextKind;
import com.watchwise.watchwise_api.contentreview.entity.ReviewPublicationKind;
import com.watchwise.watchwise_api.contentreview.repository.ContentReviewRepository;
import com.watchwise.watchwise_api.diaryentry.entity.DiaryEntry;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryRepository;
import com.watchwise.watchwise_api.dropped.entity.DroppedEntry;
import com.watchwise.watchwise_api.dropped.repository.DroppedEntryRepository;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.user.service.TestEmailConfirmationSender;
import com.watchwise.watchwise_api.userblock.entity.UserBlock;
import com.watchwise.watchwise_api.userblock.repository.UserBlockRepository;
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

import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.nullValue;

@SpringBootTest(classes = com.watchwise_test.WatchwiseIntegrationTestApplication.class)
@AutoConfigureMockMvc
@Testcontainers
class ContentControllerIntegrationTest {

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
    private ContentRepository contentRepository;

    @Autowired
    private ContentReviewRepository contentReviewRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserContentPosterRepository userContentPosterRepository;

    @Autowired
    private UserBlockRepository userBlockRepository;

    @Autowired
    private DiaryEntryRepository diaryEntryRepository;

    @Autowired
    private CalendarScheduleCompletenessRepository calendarScheduleCompletenessRepository;

    @Autowired
    private CalendarScheduleSnapshotRepository calendarScheduleSnapshotRepository;

    @Autowired
    private DroppedEntryRepository droppedEntryRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private RequestThrottler requestThrottler;

    @Autowired
    private TestEmailConfirmationSender emailConfirmationSender;

    @MockitoBean
    private TmdbClient tmdbClient;

    private Cookie accessTokenCookie;
    private Cookie csrfCookie;

    @BeforeEach
    void setUp() throws Exception {
        userBlockRepository.deleteAll();
        userContentPosterRepository.deleteAll();
        diaryEntryRepository.deleteAll();
        contentReviewRepository.deleteAllInBatch();
        droppedEntryRepository.deleteAll();
        contentRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
        RequestThrottlerTestSupport.reset(requestThrottler);
        emailConfirmationSender.clear();

        MvcResult registerResult = mockMvc.perform(registerRequest("contentuser", "contentuser@email.com"))
                .andExpect(status().isAccepted())
                .andReturn();

        Cookie registrationProof = registerResult.getResponse().getCookie(CookieUtil.REGISTRATION_PROOF_COOKIE);
        MvcResult confirmation = mockMvc.perform(post("/auth/confirm-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + emailConfirmationSender.tokenFor("contentuser@email.com") + "\"}")
                        .cookie(registrationProof))
                .andExpect(status().isNoContent())
                .andReturn();

        accessTokenCookie = confirmation.getResponse().getCookie(CookieUtil.ACCESS_TOKEN_COOKIE);
        csrfCookie = registerResult.getResponse().getCookie(CookieUtil.CSRF_TOKEN_COOKIE);
        assertThat(accessTokenCookie).isNotNull();
        assertThat(csrfCookie).isNotNull();

        lenient().when(tmdbClient.getMovieFullDetails(any(), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbMovieFullDetails(
                        null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)));
        lenient().when(tmdbClient.getTvFullDetails(any(), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbTvFullDetails(
                        null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)));
        lenient().when(tmdbClient.getSeasonFullDetails(any(), any(), any()))
                .thenReturn(new TmdbLookupResult.Unavailable<>());
        lenient().when(tmdbClient.getEpisodeFullDetails(any(), any(), any(), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbEpisodeFullDetails(
                        null, null, null, null, null, null, null, null, null)));
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Create And Return New Reference - When Type Is Movie")
    void shouldCreateAndReturnNewReferenceWhenTypeIsMovie() throws Exception {
        mockMvc.perform(referenceRequest("{ \"tmdbId\": \"550\", \"type\": \"MOVIE\" }"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.tmdbId").value("550"))
                .andExpect(jsonPath("$.type").value("MOVIE"));

        assertThat(contentRepository.findByTmdbIdAndType("550", ContentType.MOVIE)).isPresent();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Create And Return New Reference - When Type Is Series")
    void shouldCreateAndReturnNewReferenceWhenTypeIsSeries() throws Exception {
        mockMvc.perform(referenceRequest("{ \"tmdbId\": \"1399\", \"type\": \"SERIES\" }"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tmdbId").value("1399"))
                .andExpect(jsonPath("$.type").value("SERIES"));

        assertThat(contentRepository.findByTmdbIdAndType("1399", ContentType.SERIES)).isPresent();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Expose Persisted Total Runtime - When Existing Series Has Aggregate")
    void shouldExposePersistedTotalRuntimeWhenExistingSeriesHasAggregate() throws Exception {
        contentRepository.save(Content.builder()
                .tmdbId("1397").type(ContentType.SERIES)
                .runtimeMinutes(48).totalRuntimeMinutes(4_800)
                .runtimeMinutesEpisodeCount(100).runtimeReportedEpisodeCount(100)
                .runtimeAggregateVerifiedAt(LocalDateTime.now())
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());

        mockMvc.perform(referenceRequest("{ \"tmdbId\": \"1397\", \"type\": \"SERIES\" }"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("SERIES"))
                .andExpect(jsonPath("$.runtimeMinutes").value(48))
                .andExpect(jsonPath("$.totalRuntimeMinutes").value(4_800));
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Create And Return New Reference - When Type Is Season")
    void shouldCreateAndReturnNewReferenceWhenTypeIsSeason() throws Exception {
        mockMvc.perform(referenceRequest("{ \"seriesTmdbId\": \"1399\", \"type\": \"SEASON\", \"seasonNumber\": 1 }"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seriesTmdbId").value("1399"))
                .andExpect(jsonPath("$.seasonNumber").value(1))
                .andExpect(jsonPath("$.type").value("SEASON"));

        assertThat(contentRepository
                .findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("1399", 1, null, ContentType.SEASON))
                .isPresent();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Create And Return New Reference - When Type Is Episode")
    void shouldCreateAndReturnNewReferenceWhenTypeIsEpisode() throws Exception {
        mockMvc.perform(referenceRequest(
                        "{ \"seriesTmdbId\": \"1399\", \"type\": \"EPISODE\", \"seasonNumber\": 1, \"episodeNumber\": 3 }"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seriesTmdbId").value("1399"))
                .andExpect(jsonPath("$.seasonNumber").value(1))
                .andExpect(jsonPath("$.episodeNumber").value(3))
                .andExpect(jsonPath("$.type").value("EPISODE"));

        assertThat(contentRepository
                .findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("1399", 1, 3, ContentType.EPISODE))
                .isPresent();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return NotFound And Not Persist - When TmdbId Does Not Exist On TMDB")
    void shouldReturnNotFoundAndNotPersistWhenTmdbIdDoesNotExistOnTmdb() throws Exception {
        when(tmdbClient.getMovieFullDetails("999999999", "en-US")).thenReturn(new TmdbLookupResult.NotFound<>());

        mockMvc.perform(referenceRequest("{ \"tmdbId\": \"999999999\", \"type\": \"MOVIE\" }"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("No movie found on TMDB for the given id"));

        assertThat(contentRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return BadGateway And Not Persist - When TMDB Is Unavailable While Verifying Existence")
    void shouldReturnBadGatewayAndNotPersistWhenTmdbIsUnavailableWhileVerifyingExistence() throws Exception {
        when(tmdbClient.getMovieFullDetails("550", "en-US")).thenReturn(new TmdbLookupResult.Unavailable<>());

        mockMvc.perform(referenceRequest("{ \"tmdbId\": \"550\", \"type\": \"MOVIE\" }"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("TMDB is currently unavailable"));

        assertThat(contentRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return Same Id And Not Duplicate Row - When Called Twice With The Same Movie Payload")
    void shouldReturnSameIdAndNotDuplicateRowWhenCalledTwiceWithTheSameMoviePayload() throws Exception {
        mockMvc.perform(referenceRequest("{ \"tmdbId\": \"680\", \"type\": \"MOVIE\" }"))
                .andExpect(status().isOk());

        Content existing = contentRepository.findByTmdbIdAndType("680", ContentType.MOVIE).orElseThrow();

        mockMvc.perform(referenceRequest("{ \"tmdbId\": \"680\", \"type\": \"MOVIE\" }"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(existing.getId().toString()));

        assertThat(contentRepository.findAll()).hasSize(1);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return Same Id And Not Duplicate Row - When Called Twice With The Same Season Payload")
    void shouldReturnSameIdAndNotDuplicateRowWhenCalledTwiceWithTheSameSeasonPayload() throws Exception {
        String body = "{ \"seriesTmdbId\": \"1396\", \"type\": \"SEASON\", \"seasonNumber\": 2 }";

        mockMvc.perform(referenceRequest(body))
                .andExpect(status().isOk());

        Content existing = contentRepository
                .findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("1396", 2, null, ContentType.SEASON)
                .orElseThrow();
        Content parent = contentRepository.findByTmdbIdAndType("1396", ContentType.SERIES).orElseThrow();

        mockMvc.perform(referenceRequest(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(existing.getId().toString()));

        Content parentAfterRepeat = contentRepository.findByTmdbIdAndType("1396", ContentType.SERIES).orElseThrow();
        assertThat(parentAfterRepeat.getId()).isEqualTo(parent.getId());
        assertThat(contentRepository.findAll()).extracting(Content::getType)
                .containsExactlyInAnyOrder(ContentType.SERIES, ContentType.SEASON);
        assertThat(contentRepository.findByTmdbIdAndType("1396", ContentType.SERIES))
                .get().extracting(Content::getId).isEqualTo(parent.getId());
        assertThat(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType(
                "1396", 2, null, ContentType.SEASON)).get().extracting(Content::getId).isEqualTo(existing.getId());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Transfer IsSeriesFinale To New Season - When A Previous Season Already Had It")
    void shouldTransferIsSeriesFinaleToNewSeasonWhenAPreviousSeasonAlreadyHadIt() throws Exception {
        mockMvc.perform(referenceRequest(
                        "{ \"seriesTmdbId\": \"1399\", \"type\": \"SEASON\", \"seasonNumber\": 5, \"isSeriesFinale\": true }"))
                .andExpect(status().isOk());

        mockMvc.perform(referenceRequest(
                        "{ \"seriesTmdbId\": \"1399\", \"type\": \"SEASON\", \"seasonNumber\": 6, \"isSeriesFinale\": true }"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isSeriesFinale").value(true));

        Content oldSeason = contentRepository
                .findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("1399", 5, null, ContentType.SEASON)
                .orElseThrow();
        Content newSeason = contentRepository
                .findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("1399", 6, null, ContentType.SEASON)
                .orElseThrow();

        assertThat(oldSeason.getIsSeriesFinale()).isFalse();
        assertThat(newSeason.getIsSeriesFinale()).isTrue();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return Conflict - When Another Episode Is Already Marked As The Season Finale And The New One Is Not Later")
    void shouldReturnConflictWhenAnotherEpisodeIsAlreadyMarkedAsTheSeasonFinaleAndTheNewOneIsNotLater() throws Exception {
        mockMvc.perform(referenceRequest(
                        "{ \"seriesTmdbId\": \"1399\", \"type\": \"EPISODE\", \"seasonNumber\": 1, \"episodeNumber\": 8, \"isSeasonFinale\": true }"))
                .andExpect(status().isOk());

        mockMvc.perform(referenceRequest(
                        "{ \"seriesTmdbId\": \"1399\", \"type\": \"EPISODE\", \"seasonNumber\": 1, \"episodeNumber\": 5, \"isSeasonFinale\": true }"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Another episode is already marked as this season's finale"));
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return Conflict - When Resending An Existing Episode With A Different IsSeasonFinale Value")
    void shouldReturnConflictWhenResendingAnExistingEpisodeWithADifferentIsSeasonFinaleValue() throws Exception {
        mockMvc.perform(referenceRequest(
                        "{ \"seriesTmdbId\": \"1399\", \"type\": \"EPISODE\", \"seasonNumber\": 1, \"episodeNumber\": 3, \"isSeasonFinale\": false }"))
                .andExpect(status().isOk());

        mockMvc.perform(referenceRequest(
                        "{ \"seriesTmdbId\": \"1399\", \"type\": \"EPISODE\", \"seasonNumber\": 1, \"episodeNumber\": 3, \"isSeasonFinale\": true }"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("This content is already registered with a different isSeasonFinale value"));
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Transfer IsSeasonFinale To New Episode - When A Previous Episode Already Had It")
    void shouldTransferIsSeasonFinaleToNewEpisodeWhenAPreviousEpisodeAlreadyHadIt() throws Exception {
        mockMvc.perform(referenceRequest(
                        "{ \"seriesTmdbId\": \"1399\", \"type\": \"EPISODE\", \"seasonNumber\": 1, \"episodeNumber\": 8, \"isSeasonFinale\": true }"))
                .andExpect(status().isOk());

        mockMvc.perform(referenceRequest(
                        "{ \"seriesTmdbId\": \"1399\", \"type\": \"EPISODE\", \"seasonNumber\": 1, \"episodeNumber\": 11, \"isSeasonFinale\": true }"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isSeasonFinale").value(true));

        Content oldEpisode = contentRepository
                .findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("1399", 1, 8, ContentType.EPISODE)
                .orElseThrow();
        Content newEpisode = contentRepository
                .findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("1399", 1, 11, ContentType.EPISODE)
                .orElseThrow();

        assertThat(oldEpisode.getIsSeasonFinale()).isFalse();
        assertThat(newEpisode.getIsSeasonFinale()).isTrue();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Also Clear IsSeriesFinale On The Old Episode - When Its Season Finale Status Is Superseded")
    void shouldAlsoClearIsSeriesFinaleOnTheOldEpisodeWhenItsSeasonFinaleStatusIsSuperseded() throws Exception {
        mockMvc.perform(referenceRequest(
                        "{ \"seriesTmdbId\": \"1399\", \"type\": \"EPISODE\", \"seasonNumber\": 1, \"episodeNumber\": 8, \"isSeasonFinale\": true, \"isSeriesFinale\": true }"))
                .andExpect(status().isOk());

        mockMvc.perform(referenceRequest(
                        "{ \"seriesTmdbId\": \"1399\", \"type\": \"EPISODE\", \"seasonNumber\": 1, \"episodeNumber\": 11, \"isSeasonFinale\": true }"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isSeasonFinale").value(true));

        Content oldEpisode = contentRepository
                .findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("1399", 1, 8, ContentType.EPISODE)
                .orElseThrow();

        assertThat(oldEpisode.getIsSeasonFinale()).isFalse();
        assertThat(oldEpisode.getIsSeriesFinale()).isFalse();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return TooManyRequests - When Requests From The Same User Exceed The Configured Max")
    void shouldReturnTooManyRequestsWhenRequestsFromTheSameUserExceedTheConfiguredMax() throws Exception {
        for (int i = 0; i < 60; i++) {
            mockMvc.perform(referenceRequest("{ \"tmdbId\": \"550\", \"type\": \"MOVIE\" }"))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(referenceRequest("{ \"tmdbId\": \"550\", \"type\": \"MOVIE\" }"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value("Too many requests. Try again later."));
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return BadRequest - When Type Is Missing")
    void shouldReturnBadRequestWhenTypeIsMissing() throws Exception {
        mockMvc.perform(referenceRequest("{ \"tmdbId\": \"550\" }"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return BadRequest - When Type Is Movie And TmdbId Is Missing")
    void shouldReturnBadRequestWhenTypeIsMovieAndTmdbIdIsMissing() throws Exception {
        mockMvc.perform(referenceRequest("{ \"type\": \"MOVIE\" }"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("tmdbId must be provided when type is MOVIE or SERIES"));
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return BadRequest - When Type Is Season And TmdbId Is Present")
    void shouldReturnBadRequestWhenTypeIsSeasonAndTmdbIdIsPresent() throws Exception {
        mockMvc.perform(referenceRequest(
                        "{ \"tmdbId\": \"550\", \"seriesTmdbId\": \"1399\", \"type\": \"SEASON\", \"seasonNumber\": 1 }"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("tmdbId and episodeNumber must not be provided when type is SEASON"));

        assertThat(contentRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return BadRequest With Accepted Values - When Type Value Is Not A Valid Enum Constant")
    void shouldReturnBadRequestWithAcceptedValuesWhenTypeValueIsNotAValidEnumConstant() throws Exception {
        mockMvc.perform(referenceRequest("{ \"tmdbId\": \"550\", \"type\": \"movie\" }"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "Invalid value 'movie' for field 'type'. Accepted values: MOVIE, SERIES, SEASON, EPISODE"));

        assertThat(contentRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return UnsupportedMediaType With Supported Types - When Content-Type Is Not JSON")
    void shouldReturnUnsupportedMediaTypeWithSupportedTypesWhenContentTypeIsNotJson() throws Exception {
        mockMvc.perform(post("/contents/reference")
                        .cookie(accessTokenCookie, csrfCookie)
                        .header("X-XSRF-TOKEN", csrfCookie.getValue())
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("{ \"tmdbId\": \"550\", \"type\": \"MOVIE\" }"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.message").value(
                        "Content-Type 'text/plain;charset=UTF-8' is not supported. Supported: application/json, application/*+json"));

        assertThat(contentRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresent() throws Exception {
        mockMvc.perform(post("/contents/reference")
                        .cookie(csrfCookie)
                        .header("X-XSRF-TOKEN", csrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"tmdbId\": \"550\", \"type\": \"MOVIE\" }"))
                .andExpect(status().isUnauthorized());

        assertThat(contentRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return Forbidden - When Csrf Token Is Missing")
    void shouldReturnForbiddenWhenCsrfTokenIsMissing() throws Exception {
        mockMvc.perform(post("/contents/reference")
                        .cookie(accessTokenCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"tmdbId\": \"550\", \"type\": \"MOVIE\" }"))
                .andExpect(status().isForbidden());

        assertThat(contentRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("[getStats] Should Return Zeroed Stats - When Content Has No Diary Entries Or Comments")
    void shouldReturnZeroedStatsWhenContentHasNoDiaryEntriesOrComments() throws Exception {
        Content content = contentRepository.save(Content.builder()
                .tmdbId("550").type(ContentType.MOVIE)
                .createdAt(java.time.LocalDateTime.now()).updatedAt(java.time.LocalDateTime.now()).build());

        mockMvc.perform(get("/contents/" + content.getId() + "/stats").cookie(accessTokenCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.averageScore").doesNotExist())
                .andExpect(jsonPath("$.playsCount").value(0))
                .andExpect(jsonPath("$.reviewsCount").value(0))
                .andExpect(jsonPath("$.commentsCount").value(0));
    }

    @Test
    @DisplayName("[getStats] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForStats() throws Exception {
        mockMvc.perform(get("/contents/" + UUID.randomUUID() + "/stats"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[getStatsBatch] Should Return One Entry Per Requested Id, Preserving Order - When Called")
    void shouldReturnOneEntryPerRequestedIdPreservingOrderWhenCalled() throws Exception {
        Content first = contentRepository.save(Content.builder()
                .tmdbId("550").type(ContentType.MOVIE)
                .createdAt(java.time.LocalDateTime.now()).updatedAt(java.time.LocalDateTime.now()).build());
        Content second = contentRepository.save(Content.builder()
                .tmdbId("680").type(ContentType.MOVIE)
                .createdAt(java.time.LocalDateTime.now()).updatedAt(java.time.LocalDateTime.now()).build());

        mockMvc.perform(get("/contents/stats")
                        .cookie(accessTokenCookie)
                        .param("ids", first.getId().toString(), second.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].contentId").value(first.getId().toString()))
                .andExpect(jsonPath("$[1].contentId").value(second.getId().toString()));
    }

    @Test
    @DisplayName("[getStatsBatch] Should Return BadRequest - When Ids Exceed The Batch Limit")
    void shouldReturnBadRequestWhenIdsExceedTheBatchLimit() throws Exception {
        String[] ids = java.util.stream.Stream.generate(() -> UUID.randomUUID().toString())
                .limit(101)
                .toArray(String[]::new);

        mockMvc.perform(get("/contents/stats").cookie(accessTokenCookie).param("ids", ids))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Cannot request stats for more than 100 contents at once"));
    }

    @Test
    @DisplayName("[getDetails] Should Return Movie Details Resolved Via TmdbClient - When Content Exists")
    void shouldReturnMovieDetailsResolvedViaTmdbClientWhenContentExists() throws Exception {
        Content content = contentRepository.save(Content.builder()
                .tmdbId("603").type(ContentType.MOVIE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        when(tmdbClient.getMovieFullDetails("603", "en-US")).thenReturn(new TmdbLookupResult.Found<>(new TmdbMovieFullDetails(
                "603", "The Matrix", "The Matrix", "A hacker discovers reality is a simulation",
                "/poster.jpg", "/backdrop.jpg", "1999-03-31", 136,
                List.of(), List.of(), null, null, null,
                null, null, null, null, null,
                new TmdbExternalIds("tt0133093", "thematrixmovie", "thematrixmovie", "thematrixmovie"))));

        mockMvc.perform(get("/contents/" + content.getId() + "/details").cookie(accessTokenCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contentId").value(content.getId().toString()))
                .andExpect(jsonPath("$.type").value("MOVIE"))
                .andExpect(jsonPath("$.title").value("The Matrix"))
                .andExpect(jsonPath("$.releaseDate").value("1999-03-31"))
                .andExpect(jsonPath("$.runtimeMinutes").value(136))
                .andExpect(jsonPath("$.imdb_id").value("tt0133093"))
                .andExpect(jsonPath("$.facebook_id").value("thematrixmovie"))
                .andExpect(jsonPath("$.instagram_id").value("thematrixmovie"))
                .andExpect(jsonPath("$.twitter_id").value("thematrixmovie"));
    }

    @Test
    @DisplayName("[getDetails] Should Hide A Blocked Public Poster Owner Before Poster Or TMDB Lookup")
    void shouldHideBlockedPublicPosterOwnerBeforePosterOrTmdbLookup() throws Exception {
        User requester = userRepository.findByUsernameIgnoreCase("contentuser").orElseThrow();
        User posterOwner = registerUserEntity("publicposterowner", true);
        Content content = contentRepository.save(Content.builder()
                .tmdbId("603").type(ContentType.MOVIE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        userContentPosterRepository.save(UserContentPoster.builder()
                .user(posterOwner)
                .content(content)
                .customPosterUrl("/custom-poster.jpg")
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build());
        userBlockRepository.saveAndFlush(UserBlock.builder()
                .blocker(requester)
                .blocked(posterOwner)
                .createdAt(LocalDateTime.now())
                .build());

        mockMvc.perform(get("/contents/" + content.getId() + "/details")
                        .cookie(accessTokenCookie)
                        .param("posterUserId", posterOwner.getId().toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Resource not found"));

        mockMvc.perform(get("/contents/details")
                        .cookie(accessTokenCookie)
                        .param("ids", content.getId().toString())
                        .param("posterUserId", posterOwner.getId().toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Resource not found"));

        verify(tmdbClient, never()).getMovieFullDetails("603", "en-US");
    }

    @Test
    @DisplayName("[getDetails] Should Return Persisted Series Runtime Aggregate - When Baseline Is Recent")
    void shouldReturnPersistedSeriesRuntimeAggregateWhenBaselineIsRecent() throws Exception {
        Content content = contentRepository.save(Content.builder()
                .tmdbId("1396").type(ContentType.SERIES)
                .totalRuntimeMinutes(4_800).runtimeMinutes(48).runtimeMinutesEpisodeCount(100)
                .runtimeReportedEpisodeCount(100).runtimeAggregateVerifiedAt(LocalDateTime.now())
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        when(tmdbClient.getTvFullDetails("1396", "en-US")).thenReturn(new TmdbLookupResult.Found<>(new TmdbTvFullDetails(
                "1396", "Breaking Bad", "Breaking Bad", null, null, null, "2008-01-20", null,
                List.of(), List.of(), null,
                List.of(new TmdbSeasonSummary(1, "Season 1", null, "2008-01-20", 100, null)),
                null, null, null, null, 1, 100, null, null, "Ended")));

        mockMvc.perform(get("/contents/" + content.getId() + "/details").cookie(accessTokenCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("SERIES"))
                .andExpect(jsonPath("$.runtimeMinutes").value(48))
                .andExpect(jsonPath("$.totalRuntimeMinutes").value(4_800));
    }

    @Test
    @DisplayName("[getDetails] Should Preserve The Aggregate Without Retrying Seasons - When Reconciliation Cannot Load Them")
    void shouldPreserveTheAggregateWithoutRetryingSeasonsWhenReconciliationCannotLoadThem() throws Exception {
        Content content = contentRepository.save(Content.builder()
                .tmdbId("1396").type(ContentType.SERIES)
                .totalRuntimeMinutes(4_800).runtimeMinutes(48).runtimeMinutesEpisodeCount(100)
                .runtimeReportedEpisodeCount(100).runtimeAggregateVerifiedAt(LocalDateTime.now().minusDays(8))
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        when(tmdbClient.getTvFullDetails("1396", "en-US")).thenReturn(new TmdbLookupResult.Found<>(new TmdbTvFullDetails(
                "1396", "Breaking Bad", "Breaking Bad", null, null, null, "2008-01-20", null,
                List.of(), List.of(), null,
                List.of(new TmdbSeasonSummary(1, "Season 1", null, "2008-01-20", 100, null)),
                null, null, null, null, 1, 100, null, null, "Ended")));

        mockMvc.perform(get("/contents/" + content.getId() + "/details").cookie(accessTokenCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runtimeMinutes").value(48))
                .andExpect(jsonPath("$.totalRuntimeMinutes").value(4_800));

        verify(tmdbClient, times(1)).getSeasonFullDetails("1396", 1, "en-US");
    }

    @Test
    @DisplayName("[getDetails] Should Return NotFound - When Content Does Not Exist")
    void shouldReturnNotFoundWhenContentDoesNotExistForDetails() throws Exception {
        mockMvc.perform(get("/contents/" + UUID.randomUUID() + "/details").cookie(accessTokenCookie))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("[getDetails] Should Return BadGateway - When TMDB Is Unavailable")
    void shouldReturnBadGatewayWhenTmdbIsUnavailableForDetails() throws Exception {
        Content content = contentRepository.save(Content.builder()
                .tmdbId("603").type(ContentType.MOVIE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        when(tmdbClient.getMovieFullDetails("603", "en-US")).thenReturn(new TmdbLookupResult.Unavailable<>());

        mockMvc.perform(get("/contents/" + content.getId() + "/details").cookie(accessTokenCookie))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("TMDB is currently unavailable"));
    }

    @Test
    void shouldRenderAnUnreferencedMovieWithoutWritingContent() throws Exception {
        String id = "999999";
        mockMovie(id, "en-US", "Unreferenced movie", "Action", 110, "2020-03-12", "US");
        long count = contentRepository.count();
        String path = "/contents/by-tmdb/movie/" + id + "/page";

        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(path).cookie(accessTokenCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.details.contentId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.details.tmdbId").value(id))
                .andExpect(jsonPath("$.details.title").value("Unreferenced movie"))
                .andExpect(jsonPath("$.stats.ratingsCount").value(0))
                .andExpect(jsonPath("$.visibleReviewsCount").value(0))
                .andExpect(jsonPath("$.viewerState.watchStatus").value("UNWATCHED"))
                .andExpect(jsonPath("$.viewerState.inWatchlist").value(false))
                .andExpect(jsonPath("$.viewerState.lists").isEmpty());

        assertThat(contentRepository.count()).isEqualTo(count);
        assertThat(contentRepository.findByTmdbIdAndType(id, ContentType.MOVIE)).isEmpty();
    }

    @Test
    void shouldReturnTheExistingIdWithoutBackfillingMetadataOnTheNaturalKeyPage() throws Exception {
        Content movie = movieReference("603");
        mockMovie("603", "en-US", "The Matrix", "Action", 136, "1999-03-31", "US");

        mockMvc.perform(get("/contents/by-tmdb/movie/603/page").cookie(accessTokenCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.details.contentId").value(movie.getId().toString()))
                .andExpect(jsonPath("$.details.runtimeMinutes").value(136));

        Content current = contentRepository.findById(movie.getId()).orElseThrow();
        assertThat(current.getRuntimeMinutes()).isNull();
        assertThat(current.getUpdatedAt()).isEqualTo(movie.getUpdatedAt());
    }

    @Test
    void moviePageCompletesExistingReferenceAndPreservesItOnReload() throws Exception {
        Content movie = movieReference("603");
        mockMovie("603", "en-US", "The Matrix", "Action", 136, "1999-03-31", "us");

        readMoviePage(movie, "The Matrix");
        Content repaired = contentRepository.findById(movie.getId()).orElseThrow();
        assertThat(repaired.getRuntimeMinutes()).isEqualTo(136);
        assertThat(repaired.getGenres()).containsExactly("Action");
        assertThat(repaired.getReleaseYear()).isEqualTo(1999);
        assertThat(repaired.getCountries()).containsExactly("US");
        assertThat(repaired.getCreatedAt()).isEqualTo(movie.getCreatedAt());

        readMoviePage(movie, "The Matrix");
        assertThat(contentRepository.findById(movie.getId()).orElseThrow().getUpdatedAt())
                .isEqualTo(repaired.getUpdatedAt());
        assertThat(contentRepository.count()).isEqualTo(1);
        verify(tmdbClient, times(4)).getMovieFullDetails("603", "en-US");
    }

    @Test
    void moviePageKeepsLocalizedPresentationAndPersistsCanonicalMetadata() throws Exception {
        Content movie = movieReference("603");
        var viewer = userRepository.findByUsernameIgnoreCase("contentuser").orElseThrow();
        viewer.setPreferredLanguage("pt-BR");
        userRepository.saveAndFlush(viewer);
        mockMovie("603", "pt-BR", "Matrix", "Ação", 136, "1999-03-31", "US");
        mockMovie("603", "en-US", "The Matrix", "Action", 136, "1999-03-31", "US");

        readMoviePage(movie, "Matrix");
        assertThat(contentRepository.findById(movie.getId()).orElseThrow().getGenres()).containsExactly("Action");

        readMoviePage(movie, "Matrix");
        verify(tmdbClient, times(4)).getMovieFullDetails("603", "pt-BR");
        verify(tmdbClient, times(1)).getMovieFullDetails("603", "en-US");
    }

    @Test
    void moviePageLeavesUnavailableFactsUnchangedOnRepeatedReads() throws Exception {
        Content movie = movieReference("603");
        mockMovie("603", "en-US", "The Matrix", null, null, "", null);

        readMoviePage(movie, "The Matrix");
        readMoviePage(movie, "The Matrix");

        Content current = contentRepository.findById(movie.getId()).orElseThrow();
        assertThat(current.getRuntimeMinutes()).isNull();
        assertThat(current.getGenres()).isNull();
        assertThat(current.getReleaseYear()).isNull();
        assertThat(current.getCountries()).isNull();
        assertThat(current.getUpdatedAt()).isEqualTo(movie.getUpdatedAt());
        assertThat(contentRepository.count()).isEqualTo(1);
        verify(tmdbClient, times(4)).getMovieFullDetails("603", "en-US");
    }

    private Content movieReference(String tmdbId) {
        var initialTime = LocalDateTime.of(2025, 1, 1, 0, 0);
        return contentRepository.saveAndFlush(Content.builder().type(ContentType.MOVIE).tmdbId(tmdbId)
                .createdAt(initialTime).updatedAt(initialTime).build());
    }

    private void mockMovie(String id, String language, String title, String genre, Integer runtime, String date,
            String country) {
        when(tmdbClient.getMovieFullDetails(id, language)).thenReturn(new TmdbLookupResult.Found<>(
                new TmdbMovieFullDetails(id, title, title, null, null, null, date, runtime,
                        genre == null ? List.of() : List.of(new TmdbGenre(28, genre)),
                        country == null ? List.of() : List.of(new TmdbProductionCountry(country, "United States")),
                        null, null, null, null, null, null, null)));
        when(tmdbClient.getMovieReleaseDates(id, language))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbMovieReleaseDates(id, List.of())));
    }

    private void readMoviePage(Content movie, String title) throws Exception {
        mockMvc.perform(get("/contents/{contentId}/page", movie.getId()).cookie(accessTokenCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.details.contentId").value(movie.getId().toString()))
                .andExpect(jsonPath("$.details.title").value(title));
    }

    @Test
    @DisplayName("[getPage] Should Return A Movie Page Without Creating Child References And With Viewer Poster")
    void shouldReturnMoviePageWithoutCreatingChildReferencesAndWithViewerPoster() throws Exception {
        Content content = contentRepository.save(Content.builder()
                .tmdbId("603").type(ContentType.MOVIE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        var viewer = userRepository.findByUsernameIgnoreCase("contentuser").orElseThrow();
        userContentPosterRepository.save(UserContentPoster.builder()
                .user(viewer)
                .content(content)
                .customPosterUrl("/viewer-poster.jpg")
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build());
        when(tmdbClient.getMovieFullDetails("603", "en-US")).thenReturn(new TmdbLookupResult.Found<>(
                new TmdbMovieFullDetails(
                        "603", "The Matrix", "The Matrix", "A hacker discovers reality is a simulation",
                        "/poster.jpg", "/backdrop.jpg", "1999-03-31", 136,
                        List.of(), List.of(), null, null, null, null, null, null, null, null, null)));
        when(tmdbClient.getMovieReleaseDates("603", "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbMovieReleaseDates("603", null)));

        long contentCountBefore = contentRepository.count();

        mockMvc.perform(get("/contents/" + content.getId() + "/page").cookie(accessTokenCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.details.contentId").value(content.getId().toString()))
                .andExpect(jsonPath("$.details.customPosterUrl")
                        .value("/viewer-poster.jpg"))
                .andExpect(jsonPath("$.stats.contentId").value(content.getId().toString()))
                .andExpect(jsonPath("$.visibleReviewsCount").value(0))
                .andExpect(jsonPath("$.sections.seasons").isEmpty())
                .andExpect(jsonPath("$.sections.episodes").isEmpty())
                .andExpect(jsonPath("$.sections.recentEpisodes").isEmpty());

        assertThat(contentRepository.count()).isEqualTo(contentCountBefore);
    }

    @Test
    @DisplayName("[getPage] Should Count Only Visible Diary And Dropped Reviews - When Visible And Hidden Reviews Exist")
    void shouldCountOnlyVisibleDiaryAndDroppedReviewsWhenVisibleAndHiddenReviewsExist() throws Exception {
        Content content = contentRepository.save(Content.builder()
                .tmdbId("603").type(ContentType.MOVIE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        User publicReviewer = registerUserEntity("visiblepagereviewer", true);
        User privateReviewer = registerUserEntity("hiddenpagereviewer", false);
        LocalDateTime now = LocalDateTime.now();

        diaryEntryRepository.save(DiaryEntry.builder()
                .user(publicReviewer).content(content).watchNumber(1).comment("Visible diary")
                .createdAt(now).updatedAt(now).build());
        diaryEntryRepository.save(DiaryEntry.builder()
                .user(privateReviewer).content(content).watchNumber(1).comment("Hidden diary")
                .createdAt(now.plusSeconds(1)).updatedAt(now.plusSeconds(1)).build());
        droppedEntryRepository.save(DroppedEntry.builder()
                .user(publicReviewer).content(content).type(ContentType.MOVIE).comment("Visible dropped")
                .createdAt(now.plusSeconds(2)).updatedAt(now.plusSeconds(2)).build());
        droppedEntryRepository.save(DroppedEntry.builder()
                .user(privateReviewer).content(content).type(ContentType.MOVIE).comment("Hidden dropped")
                .createdAt(now.plusSeconds(3)).updatedAt(now.plusSeconds(3)).build());

        when(tmdbClient.getMovieFullDetails("603", "en-US")).thenReturn(new TmdbLookupResult.Found<>(
                new TmdbMovieFullDetails(
                        "603", "The Matrix", "The Matrix", "A hacker discovers reality is a simulation",
                        "/poster.jpg", "/backdrop.jpg", "1999-03-31", 136,
                        List.of(), List.of(), null, null, null, null, null, null, null, null, null)));
        when(tmdbClient.getMovieReleaseDates("603", "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbMovieReleaseDates("603", null)));

        mockMvc.perform(get("/contents/" + content.getId() + "/page").cookie(accessTokenCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.visibleReviewsCount").value(2));
    }

    @Test
    @DisplayName("[getPage] Should Compose A Season Page Without A Persisted Series Reference")
    void shouldComposeASeasonPageWithoutAPersistedSeriesReference() throws Exception {
        String seriesTmdbId = "990001";
        int seasonNumber = 1;
        LocalDateTime now = LocalDateTime.now();
        Content season = contentRepository.save(Content.builder()
                .seriesTmdbId(seriesTmdbId).seasonNumber(seasonNumber).type(ContentType.SEASON)
                .createdAt(now).updatedAt(now).build());
        Content episode = contentRepository.save(Content.builder()
                .seriesTmdbId(seriesTmdbId).seasonNumber(seasonNumber).episodeNumber(1).type(ContentType.EPISODE)
                .createdAt(now).updatedAt(now).build());
        User viewer = userRepository.findByUsernameIgnoreCase("contentuser").orElseThrow();
        diaryEntryRepository.save(DiaryEntry.builder()
                .user(viewer).content(episode).watchNumber(1).watchedDate(LocalDate.now().minusDays(1))
                .createdAt(now).updatedAt(now).build());
        calendarScheduleCompletenessRepository.save(CalendarScheduleCompleteness.builder()
                .groupType(CalendarScheduleCompleteness.GroupType.SEASON)
                .seriesTmdbId(seriesTmdbId).seasonNumber(seasonNumber).region("US").language("en-US")
                .expectedEpisodeCount(1).complete(true).scopeVersion(1L)
                .lastCheckedAt(now).lastDiscoveredAt(now).build());
        calendarScheduleSnapshotRepository.save(CalendarScheduleSnapshot.builder()
                .eventType(CalendarScheduleSnapshot.EventType.EPISODE)
                .seriesTmdbId(seriesTmdbId).seasonNumber(seasonNumber).episodeNumber(1)
                .region("US").language("en-US").releaseDate(LocalDate.of(2008, 1, 20))
                .title("Pilot").lastCheckedAt(now).nextCheckAt(now.plusDays(1))
                .presentInLastTmdbSnapshot(true).build());
        when(tmdbClient.getSeasonFullDetails(seriesTmdbId, seasonNumber, "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(
                new TmdbSeasonFullDetails(
                        101, "Season 1", null, "/season.jpg", "2008-01-20", 1,
                        List.of(new TmdbEpisodeSummary(1, "Pilot", null, "2008-01-20", 45, "/still.jpg", null)),
                        null, null)));
        when(tmdbClient.getTvFullDetails(seriesTmdbId, "en-US")).thenReturn(new TmdbLookupResult.Found<>(
                new TmdbTvFullDetails(
                        seriesTmdbId, "Breaking Bad", "Breaking Bad", null, null, null, "2008-01-20", null,
                        List.of(), List.of(), null,
                        List.of(new TmdbSeasonSummary(1, "Season 1", null, "2008-01-20", 1, "/season.jpg")),
                        null, null, null, null, 1, 1, null, null, "Ended", null)));
        when(tmdbClient.getTvContentRatings(seriesTmdbId, "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbTvContentRatings(seriesTmdbId, null)));

        long contentCountBefore = contentRepository.count();

        mockMvc.perform(get("/contents/" + season.getId() + "/page").cookie(accessTokenCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.details.type").value("SEASON"))
                .andExpect(jsonPath("$.viewerState.watchStatus").value("WATCHED"))
                .andExpect(jsonPath("$.viewerState.watchedEpisodeCount").value(1))
                .andExpect(jsonPath("$.sections.seasons[0].seasonNumber").value(1))
                .andExpect(jsonPath("$.sections.seasons[0].airedEpisodeCount").value(1))
                .andExpect(jsonPath("$.sections.seasons[0].viewerState.watchStatus").value("WATCHED"))
                .andExpect(jsonPath("$.sections.recentEpisodes").isEmpty())
                .andExpect(jsonPath("$.sections.episodes[0].seriesTmdbId").value(seriesTmdbId))
                .andExpect(jsonPath("$.sections.episodes[0].episodeNumber").value(1))
                .andExpect(jsonPath("$.navigation").value(nullValue()));

        assertThat(contentRepository.count()).isEqualTo(contentCountBefore);
        assertThat(contentRepository.findByTmdbIdAndType(seriesTmdbId, ContentType.SERIES)).isEmpty();
    }

    @Test
    @DisplayName("[getPage] Should Return Root Episode Data Without A Persisted Season Reference")
    void shouldReturnRootEpisodeDataWithoutAPersistedSeasonReference() throws Exception {
        Content episode = contentRepository.save(Content.builder()
                .seriesTmdbId("1399").seasonNumber(1).episodeNumber(2).type(ContentType.EPISODE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        when(tmdbClient.getEpisodeFullDetails("1399", 1, 2, "en-US")).thenReturn(new TmdbLookupResult.Found<>(
                new TmdbEpisodeFullDetails(
                        201, "Cat's in the Bag...", "Overview", "2008-01-27", 2, 1, 48,
                        "/episode-still.jpg", List.of())));
        when(tmdbClient.getSeasonEpisodeDetails("1399", 1, "en-US"))
                .thenReturn(new TmdbLookupResult.Unavailable<>());
        when(tmdbClient.getTvFullDetails("1399", "en-US")).thenReturn(new TmdbLookupResult.Found<>(
                new TmdbTvFullDetails(
                        "1399", "Breaking Bad", "Breaking Bad", null, null, null, "2008-01-20", null,
                        List.of(), List.of(), null, List.of(), null,
                        new TmdbAggregateCredits(
                                List.of(),
                                List.of(new TmdbAggregateCrewMember(
                                        42, "Vince Gilligan", "/vince.jpg",
                                        List.of(new TmdbAggregateCrewJob("Executive Producer"))))),
                        null, null, 1, 3, null, null, "Ended", null)));
        when(tmdbClient.getTvContentRatings("1399", "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbTvContentRatings("1399", null)));
        long contentCountBefore = contentRepository.count();

        mockMvc.perform(get("/contents/" + episode.getId() + "/page").cookie(accessTokenCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metadata.presentationPosterPath").value("/episode-still.jpg"))
                .andExpect(jsonPath("$.metadata.presentationCrew[0].name").value("Vince Gilligan"))
                .andExpect(jsonPath("$.metadata.crewInherited").value(true))
                .andExpect(jsonPath("$.details.parentTitle").value("Breaking Bad"))
                .andExpect(jsonPath("$.sections.seasons").isEmpty())
                .andExpect(jsonPath("$.sections.episodes").isEmpty())
                .andExpect(jsonPath("$.sections.recentEpisodes").isEmpty())
                .andExpect(jsonPath("$.navigation").value(nullValue()));

        assertThat(contentRepository.count()).isEqualTo(contentCountBefore);
        assertThat(contentRepository.findByTmdbIdAndType("1399", ContentType.SERIES)).isEmpty();
        assertThat(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType(
                "1399", 1, null, ContentType.SEASON)).isEmpty();
        verify(tmdbClient, never()).getSeasonFullDetails("1399", 1, "en-US");
    }

    @Test
    @DisplayName("[getPage] Should Compose Episode Presentation From Persisted Season")
    void shouldComposeEpisodePresentationFromPersistedSeason() throws Exception {
        Content episode = contentRepository.save(Content.builder()
                .seriesTmdbId("1399").seasonNumber(1).episodeNumber(2).type(ContentType.EPISODE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        Content season = contentRepository.save(Content.builder()
                .seriesTmdbId("1399").seasonNumber(1).type(ContentType.SEASON)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        TmdbTvFullDetails seriesDetails = new TmdbTvFullDetails(
                "1399", "Breaking Bad", "Breaking Bad", null, null, null, "2008-01-20", null,
                List.of(), List.of(), null, List.of(), null,
                new TmdbAggregateCredits(
                        List.of(),
                        List.of(new TmdbAggregateCrewMember(
                                42, "Vince Gilligan", "/vince.jpg",
                                List.of(new TmdbAggregateCrewJob("Executive Producer"))))),
                null, null, 1, 2, null, null, "Ended", null);
        when(tmdbClient.getEpisodeFullDetails("1399", 1, 2, "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbEpisodeFullDetails(
                        201, "Cat's in the Bag...", "Overview", "2008-01-27", 2, 1, 48,
                        "/episode-still.jpg", List.of())));
        when(tmdbClient.getSeasonEpisodeDetails("1399", 1, "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbSeasonFullDetails(
                        101, "Season 1", null, "/season-poster.jpg", "2008-01-20", 2,
                        List.of(
                                new TmdbEpisodeSummary(1, "Pilot", null, "2008-01-20", 45, "/pilot-still.jpg", null),
                                new TmdbEpisodeSummary(2, "Cat's in the Bag...", null, "2008-01-27", 48,
                                        "/episode-still.jpg", null)),
                        null, null)));
        when(tmdbClient.getTvFullDetails("1399", "en-US")).thenReturn(new TmdbLookupResult.Found<>(seriesDetails));
        when(tmdbClient.getTvContentRatings("1399", "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbTvContentRatings("1399", null)));
        long contentCountBefore = contentRepository.count();

        mockMvc.perform(get("/contents/" + episode.getId() + "/page").cookie(accessTokenCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metadata.presentationPosterPath").value("/season-poster.jpg"))
                .andExpect(jsonPath("$.metadata.presentationCrew[0].name").value("Vince Gilligan"))
                .andExpect(jsonPath("$.metadata.crewInherited").value(true))
                .andExpect(jsonPath("$.details.posterPath").value("/season-poster.jpg"))
                .andExpect(jsonPath("$.details.backdropPath").value("/episode-still.jpg"))
                .andExpect(jsonPath("$.details.crew[0].name").value("Vince Gilligan"))
                .andExpect(jsonPath("$.navigation.episodeNumber").value(2));

        assertThat(contentRepository.count()).isEqualTo(contentCountBefore);
        assertThat(contentRepository.findById(season.getId())).isPresent();
    }

    @Test
    @DisplayName("[getPage] Should Return Existing Season Reference In A Series Page")
    void shouldReturnExistingSeasonReferenceInSeriesPage() throws Exception {
        Content series = contentRepository.save(Content.builder()
                .tmdbId("1399").type(ContentType.SERIES)
                .totalRuntimeMinutes(45).runtimeMinutes(45).runtimeMinutesEpisodeCount(1)
                .runtimeReportedEpisodeCount(1).runtimeAggregateVerifiedAt(LocalDateTime.now())
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        Content season = contentRepository.save(Content.builder()
                .seriesTmdbId("1399").seasonNumber(1).type(ContentType.SEASON)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        User viewer = userRepository.findByUsernameIgnoreCase("contentuser").orElseThrow();
        Content episode = contentRepository.save(Content.builder().type(ContentType.EPISODE)
                .seriesTmdbId("1399").seasonNumber(1).episodeNumber(1)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        diaryEntryRepository.save(DiaryEntry.builder().user(viewer).content(episode).watchNumber(1)
                .watchedDate(LocalDate.now().minusDays(1))
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        Instant now = Instant.now();
        ContentReview review = contentReviewRepository.saveAndFlush(ContentReview.builder()
                .userId(viewer.getId()).contentId(series.getId()).contentType(ContentType.SERIES)
                .publicationKind(ReviewPublicationKind.WRITTEN_REVIEW).contextKind(ReviewContextKind.MANUAL)
                .watchNumber(1).comment("The first pass").createdAt(now).updatedAt(now).build());
        when(tmdbClient.getTvFullDetails("1399", "en-US")).thenReturn(new TmdbLookupResult.Found<>(
                new TmdbTvFullDetails(
                        "1399", "Breaking Bad", "Breaking Bad", null, null, null, "2008-01-20", null,
                        List.of(), List.of(), null,
                        List.of(new TmdbSeasonSummary(1, "Season 1", null, "2008-01-20", 1, "/season.jpg")),
                        null, null, null, null, 1, 1, null, null, "Ended", null)));
        when(tmdbClient.getSeasonFullDetails("1399", 1, "en-US")).thenReturn(new TmdbLookupResult.Found<>(
                new TmdbSeasonFullDetails(
                        101, "Season 1", null, "/season.jpg", "2008-01-20", 1,
                        List.of(new TmdbEpisodeSummary(1, "Pilot", null, "2008-01-20", 45, "/still.jpg", null)),
                        null, null)));
        when(tmdbClient.getTvContentRatings("1399", "en-US"))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbTvContentRatings("1399", null)));

        long contentCountBefore = contentRepository.count();

        mockMvc.perform(get("/contents/by-tmdb/series/1399/page").cookie(accessTokenCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.details.contentId").value(series.getId().toString()))
                .andExpect(jsonPath("$.viewerState.seriesProgress.watchedEpisodeCount").value(1))
                .andExpect(jsonPath("$.viewerState.myReviewId").value(review.getId().toString()))
                .andExpect(jsonPath("$.viewerState.myReviewComment").value("The first pass"));

        mockMvc.perform(get("/contents/" + series.getId() + "/page").cookie(accessTokenCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.details.type").value("SERIES"))
                .andExpect(jsonPath("$.sections.seasons[0].contentId").value(season.getId().toString()))
                .andExpect(jsonPath("$.sections.seasons[0].seriesTmdbId").value("1399"))
                .andExpect(jsonPath("$.sections.seasons[0].seasonNumber").value(1))
                .andExpect(jsonPath("$.sections.seasons[0].airedEpisodeCount").value(1));

        assertThat(contentRepository.count()).isEqualTo(contentCountBefore);
    }

    @Test
    @DisplayName("[getPage] Should Return NotFound - When Content Does Not Exist")
    void shouldReturnNotFoundWhenContentDoesNotExistForPage() throws Exception {
        mockMvc.perform(get("/contents/" + UUID.randomUUID() + "/page").cookie(accessTokenCookie))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("[getPage] Should Return BadGateway - When TMDB Is Unavailable")
    void shouldReturnBadGatewayWhenTmdbIsUnavailableForPage() throws Exception {
        Content content = contentRepository.save(Content.builder()
                .tmdbId("603").type(ContentType.MOVIE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        when(tmdbClient.getMovieFullDetails("603", "en-US"))
                .thenReturn(new TmdbLookupResult.Unavailable<>());

        mockMvc.perform(get("/contents/" + content.getId() + "/page").cookie(accessTokenCookie))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("TMDB is currently unavailable"));
    }

    @Test
    @DisplayName("[getPage] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForPage() throws Exception {
        mockMvc.perform(get("/contents/" + UUID.randomUUID() + "/page"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[getDetails] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForDetails() throws Exception {
        mockMvc.perform(get("/contents/" + UUID.randomUUID() + "/details"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[getDetailsBatch] Should Return One Entry Per Requested Id, Preserving Order - When Called")
    void shouldReturnOneEntryPerRequestedIdPreservingOrderWhenDetailsBatchCalled() throws Exception {
        Content first = contentRepository.save(Content.builder()
                .tmdbId("603").type(ContentType.MOVIE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        Content second = contentRepository.save(Content.builder()
                .tmdbId("604").type(ContentType.MOVIE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        when(tmdbClient.getMovieFullDetails("603", "en-US")).thenReturn(new TmdbLookupResult.Found<>(new TmdbMovieFullDetails(
                "603", "First", "First", null, null, null, null, null, List.of(), List.of(), null, null, null, null, null, null, null)));
        when(tmdbClient.getMovieFullDetails("604", "en-US")).thenReturn(new TmdbLookupResult.Found<>(new TmdbMovieFullDetails(
                "604", "Second", "Second", null, null, null, null, null, List.of(), List.of(), null, null, null, null, null, null, null)));

        mockMvc.perform(get("/contents/details")
                        .cookie(accessTokenCookie)
                        .param("ids", first.getId().toString(), second.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].title").value("First"))
                .andExpect(jsonPath("$[1].title").value("Second"));
    }

    @Test
    @DisplayName("[getDetailsBatch] Should Return BadRequest - When Ids Exceed The Batch Limit")
    void shouldReturnBadRequestWhenIdsExceedTheBatchLimitForDetails() throws Exception {
        String[] ids = java.util.stream.Stream.generate(() -> UUID.randomUUID().toString())
                .limit(101)
                .toArray(String[]::new);

        mockMvc.perform(get("/contents/details").cookie(accessTokenCookie).param("ids", ids))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Cannot request details for more than 100 contents at once"));
    }

    private MockHttpServletRequestBuilder referenceRequest(String body) {
        return post("/contents/reference")
                .cookie(accessTokenCookie, csrfCookie)
                .header("X-XSRF-TOKEN", csrfCookie.getValue())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private MockHttpServletRequestBuilder registerRequest(String username, String email) {
        String body = """
                {
                    "username": "%s",
                    "name": "%s",
                    "email": "%s",
                    "password": "Password123"
                }
                """.formatted(username, username, email);

        return post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private User registerUserEntity(String username, boolean isProfilePublic) throws Exception {
        String email = username + "@email.com";
        MvcResult registration = mockMvc.perform(registerRequest(username, email))
                .andExpect(status().isAccepted())
                .andReturn();
        Cookie registrationProof = registration.getResponse().getCookie(CookieUtil.REGISTRATION_PROOF_COOKIE);
        mockMvc.perform(post("/auth/confirm-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + emailConfirmationSender.tokenFor(email) + "\"}")
                        .cookie(registrationProof))
                .andExpect(status().isNoContent());
        User user = userRepository.findByUsernameIgnoreCase(username).orElseThrow();
        user.setIsProfilePublic(isProfilePublic);
        return userRepository.save(user);
    }
}
