package com.watchwise.watchwise_api.diaryentry.repository;

import com.watchwise.watchwise_api.calendar.entity.CalendarScheduleCompleteness;
import com.watchwise.watchwise_api.calendar.repository.CalendarScheduleCompletenessRepository;
import com.watchwise.watchwise_api.common.security.CookieUtil;
import com.watchwise.watchwise_api.content.dto.MediaReference;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.contentrating.entity.ContentRating;
import com.watchwise.watchwise_api.contentrating.repository.ContentRatingRepository;
import com.watchwise.watchwise_api.contentreview.entity.ContentReview;
import com.watchwise.watchwise_api.contentreview.entity.ReviewContextKind;
import com.watchwise.watchwise_api.contentreview.entity.ReviewPublicationKind;
import com.watchwise.watchwise_api.contentreview.repository.ContentReviewRepository;
import com.watchwise.watchwise_api.diarycompletion.entity.UserSeriesHistoryState;
import com.watchwise.watchwise_api.diarycompletion.entity.DiaryCompletionProjection;
import com.watchwise.watchwise_api.diarycompletion.model.CompletionScope;
import com.watchwise.watchwise_api.diarycompletion.model.EpisodeCoordinate;
import com.watchwise.watchwise_api.diarycompletion.model.VersionedCompletionScope;
import com.watchwise.watchwise_api.diarycompletion.repository.UserSeriesHistoryStateRepository;
import com.watchwise.watchwise_api.diarycompletion.repository.DiaryCompletionProjectionRepository;
import com.watchwise.watchwise_api.diarycompletion.service.CompletionScopeLoader;
import com.watchwise.watchwise_api.diaryentry.entity.DiaryEntry;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryViewFilter;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryRepository;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryViewRepository;
import com.watchwise.watchwise_api.platformimport.parser.impl.LetterboxdItemCsvParserImpl;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.user.service.TestEmailConfirmationSender;
import com.watchwise.watchwise_api.user.service.TestRegistrationHelper;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = com.watchwise_test.WatchwiseIntegrationTestApplication.class)
@AutoConfigureMockMvc
@Testcontainers
class DiaryViewRepositoryTest {

    private static final String SERIES_TMDB_ID = "1396";
    private static final LocalDateTime EPISODE_RECORDED_AT = LocalDateTime.of(2026, 10, 20, 12, 0);

    @Test
    void shouldSeparateEntryCursorFilterFromUnionInGroupedCandidates() throws Exception {
        var owner = registerUser();
        var cursor = new DiaryViewRepository.DiaryViewCursorPosition(
                Instant.parse("2026-11-18T00:00:00Z"), UUID.randomUUID(), 1, 2,
                Instant.parse("2026-11-17T00:00:00Z"), UUID.randomUUID(), null);

        var candidates = diaryViewRepository.findGroupedCandidates(owner.id(), "US", "en-US", Instant.now(),
                new DiaryViewFilter(null, null, null, null, null, null), cursor, 10);

        assertThat(candidates).isEmpty();
    }

    @Test
    @DisplayName("[findSeasonScheduleRepairCandidates] Should Resume In Activity Order - When Season Ids And Dates Differ")
    void shouldReadSeasonRepairCandidatesInActivityOrder() throws Exception {
        RegisteredUser owner = registerUser();
        User user = userRepository.findById(owner.id()).orElseThrow();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String olderSeries = "1" + suffix;
        String newerSeries = "9" + suffix;
        LocalDate latestDate = LocalDate.of(2026, 1, 3);
        persistEntry(user, persistContent(ContentType.EPISODE, null, olderSeries, 1, 1), latestDate.minusDays(2), EPISODE_RECORDED_AT);
        persistEntry(user, persistContent(ContentType.EPISODE, null, newerSeries, 1, 1), latestDate, EPISODE_RECORDED_AT);
        persistEntry(user, persistContent(ContentType.EPISODE, null, newerSeries, 2, 1), latestDate, EPISODE_RECORDED_AT);

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        var first = diaryEntryRepository.findSeasonScheduleRepairCandidates(
                owner.id(), now, 1, null, null, null).getFirst();
        assertThat(first.getSeriesTmdbId()).isEqualTo(newerSeries);
        assertThat(first.getSeasonNumber()).isEqualTo(1);
        assertThat(first.getLatestActivityAt()).isEqualTo(Instant.parse("2026-01-03T00:00:00Z"));

        var remaining = diaryEntryRepository.findSeasonScheduleRepairCandidates(
                owner.id(), now, 2, first.getLatestActivityAt(), first.getSeriesTmdbId(), first.getSeasonNumber());
        assertThat(remaining).extracting(DiaryEntryRepository.SeasonScheduleRepairCandidate::getSeriesTmdbId)
                .containsExactly(newerSeries, olderSeries);
        assertThat(remaining).extracting(DiaryEntryRepository.SeasonScheduleRepairCandidate::getSeasonNumber)
                .containsExactly(2, 1);
    }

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
    private TestEmailConfirmationSender emailConfirmationSender;

    @Autowired
    private ContentRepository contentRepository;

    @Autowired
    private ContentRatingRepository contentRatingRepository;

    @Autowired
    private ContentReviewRepository contentReviewRepository;

    @Autowired
    private DiaryEntryRepository diaryEntryRepository;

    @Autowired
    private UserSeriesHistoryStateRepository historyStateRepository;

    @Autowired
    private DiaryCompletionProjectionRepository projectionRepository;

    @Autowired
    private DiaryViewRepository diaryViewRepository;

    @Autowired
    private CalendarScheduleCompletenessRepository completenessRepository;

    @MockitoBean
    private CompletionScopeLoader completionScopeLoader;

    @MockitoBean
    private LetterboxdItemCsvParserImpl letterboxdItemCsvParser;

    @Test
    @DisplayName("[diaryView] Should page an episode with its season and series conclusions by anchor chronology")
    void shouldPageEpisodeWithItsSeasonAndSeriesConclusionsByAnchorChronology() throws Exception {
        RegisteredUser owner = registerUser();
        User user = userRepository.findById(owner.id()).orElseThrow();
        Content series = persistContent(ContentType.SERIES, SERIES_TMDB_ID, null, null, null);
        Content season = persistContent(ContentType.SEASON, null, SERIES_TMDB_ID, 1, null);
        Content episode = persistContent(ContentType.EPISODE, null, SERIES_TMDB_ID, 1, 1);
        Content movie = persistContent(ContentType.MOVIE, "550", null, null, null);

        DiaryEntry importedEpisode = persistEntry(user, episode, LocalDate.of(2020, 1, 2), EPISODE_RECORDED_AT);
        DiaryEntry olderRecording = persistEntry(
                user, movie, LocalDate.of(2025, 5, 1), EPISODE_RECORDED_AT.minusDays(1));
        historyStateRepository.saveAndFlush(UserSeriesHistoryState.builder()
                .id(new UserSeriesHistoryState.Key(owner.id(), SERIES_TMDB_ID))
                .historyRevision(1L)
                .computedRevision(0L)
                .scheduleVersion(0L)
                .build());
        completenessRepository.saveAndFlush(marker(CalendarScheduleCompleteness.GroupType.SERIES, null));
        completenessRepository.saveAndFlush(marker(CalendarScheduleCompleteness.GroupType.SEASON, 1));

        when(completionScopeLoader.load(any(), anyString(), anyString(), any()))
                .thenAnswer(invocation -> {
                    MediaReference reference = invocation.getArgument(0);
                    return new VersionedCompletionScope(
                            new CompletionScope(reference, Set.of(new EpisodeCoordinate(1, 1)), true),
                            "scope-" + reference.type(),
                            Instant.parse("2099-01-01T00:00:00Z"));
                });

        mockMvc.perform(get("/users/{userId}/diary/view", owner.id())
                        .cookie(owner.accessToken())
                        .param("page", "0")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].kind").value("PERSISTED_ENTRY"))
                .andExpect(jsonPath("$.content[0].diaryEntryId").value(olderRecording.getId().toString()))
                .andExpect(jsonPath("$.content[0].content.type").value("MOVIE"))
                .andExpect(jsonPath("$.content[1].kind").value("DERIVED_COMPLETION"))
                .andExpect(jsonPath("$.content[1].content.type").value("SERIES"));

        mockMvc.perform(get("/users/{userId}/diary/view", owner.id())
                        .cookie(owner.accessToken())
                        .param("page", "2")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].kind").value("DERIVED_COMPLETION"))
                .andExpect(jsonPath("$.content[0].content.type").value("SEASON"))
                .andExpect(jsonPath("$.content[0].completionKey").value("SEASON:1396:1:pass:1"))
                .andExpect(jsonPath("$.content[1].kind").value("PERSISTED_ENTRY"))
                .andExpect(jsonPath("$.content[1].diaryEntryId").value(importedEpisode.getId().toString()))
                .andExpect(jsonPath("$.content[1].content.type").value("EPISODE"));
        mockMvc.perform(get("/users/{userId}/diary/view", owner.id())
                        .cookie(owner.accessToken()).param("grouped", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.nextCursor").doesNotExist())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].diaryEntryId").value(olderRecording.getId().toString()))
                .andExpect(jsonPath("$.content[1].kind").value("GROUPED"))
                .andExpect(jsonPath("$.content[1].content.id").value(series.getId().toString()))
                .andExpect(jsonPath("$.content[1].content.type").value("SERIES"))
                .andExpect(jsonPath("$.content[1].groupType").value("SERIES"))
                .andExpect(jsonPath("$.content[1].episodeCount").value(1))
                .andExpect(jsonPath("$.content[1].seasonCount").value(1));
    }

    @Test
    @DisplayName("[diaryView] Should Batch Enrich And Filter Derived Opinions")
    void shouldBatchEnrichAndFilterDerivedOpinions() throws Exception {
        RegisteredUser owner = registerUser();
        User user = userRepository.findById(owner.id()).orElseThrow();
        Content series = persistContent(ContentType.SERIES, "4999", null, null, null);
        Content season = persistContent(ContentType.SEASON, null, "4999", 1, null);
        Content episode = persistContent(ContentType.EPISODE, null, "4999", 1, 1);
        DiaryEntry anchor = persistEntry(user, episode, LocalDate.of(2026, 1, 2), EPISODE_RECORDED_AT);
        persistEntry(user, episode, LocalDate.of(2026, 1, 3), EPISODE_RECORDED_AT.plusDays(1), 2);
        persistEntry(user, episode, LocalDate.of(2026, 1, 4), EPISODE_RECORDED_AT.plusDays(2), 3);
        historyStateRepository.saveAndFlush(UserSeriesHistoryState.builder()
                .id(new UserSeriesHistoryState.Key(owner.id(), "4999"))
                .historyRevision(1L)
                .computedRevision(0L)
                .scheduleVersion(0L)
                .build());
        completenessRepository.saveAndFlush(markerFor("4999", CalendarScheduleCompleteness.GroupType.SERIES, null));
        completenessRepository.saveAndFlush(markerFor("4999", CalendarScheduleCompleteness.GroupType.SEASON, 1));
        contentRatingRepository.saveAndFlush(ContentRating.builder()
                .userId(owner.id())
                .contentId(season.getId())
                .contentType(ContentType.SEASON)
                .score(7)
                .createdAt(Instant.parse("2026-01-03T00:00:00Z"))
                .updatedAt(Instant.parse("2026-01-03T00:00:00Z"))
                .build());
        contentReviewRepository.saveAndFlush(ContentReview.builder()
                .userId(owner.id())
                .contentId(season.getId())
                .contentType(ContentType.SEASON)
                .publicationKind(ReviewPublicationKind.WRITTEN_REVIEW)
                .contextKind(ReviewContextKind.MANUAL)
                .comment("Season review")
                .scoreAtPublication(7)
                .watchNumber(1)
                .createdAt(Instant.parse("2026-01-04T00:00:00Z"))
                .updatedAt(Instant.parse("2026-01-04T00:00:00Z"))
                .build());
        contentReviewRepository.saveAndFlush(ContentReview.builder()
                .userId(owner.id())
                .contentId(season.getId())
                .contentType(ContentType.SEASON)
                .publicationKind(ReviewPublicationKind.WRITTEN_REVIEW)
                .contextKind(ReviewContextKind.MANUAL)
                .comment("Season pass 2 review")
                .scoreAtPublication(7)
                .watchNumber(2)
                .createdAt(Instant.parse("2026-01-05T00:00:00Z"))
                .updatedAt(Instant.parse("2026-01-05T00:00:00Z"))
                .build());
        contentReviewRepository.saveAndFlush(ContentReview.builder()
                .userId(owner.id())
                .contentId(season.getId())
                .contentType(ContentType.SEASON)
                .publicationKind(ReviewPublicationKind.WRITTEN_REVIEW)
                .contextKind(ReviewContextKind.MANUAL)
                .comment("Season pass 3 review")
                .watchNumber(3)
                .createdAt(Instant.parse("2026-01-06T00:00:00Z"))
                .updatedAt(Instant.parse("2026-01-06T00:00:00Z"))
                .build());

        when(completionScopeLoader.load(any(), anyString(), anyString(), any()))
                .thenAnswer(invocation -> {
                    MediaReference reference = invocation.getArgument(0);
                    return new VersionedCompletionScope(
                            new CompletionScope(reference, Set.of(new EpisodeCoordinate(1, 1)), true),
                            "scope-" + reference.type(),
                            Instant.parse("2099-01-01T00:00:00Z"));
                });

        MvcResult result = mockMvc.perform(get("/users/{userId}/diary/view", owner.id())
                        .cookie(owner.accessToken())
                        .param("type", "SEASON")
                        .param("scoreMin", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andReturn();
        List<Map<String, Object>> content = JsonPath.read(
                result.getResponse().getContentAsString(), "$.content");
        assertThat(content).hasSize(3);
        for (Map<String, Object> item : content) {
            assertThat(((Number) item.get("currentScore")).intValue()).isEqualTo(7);
            assertThat(((Number) item.get("currentRatingVersion")).longValue()).isZero();
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> previews = (List<Map<String, Object>>) item.get("reviewPreviews");
            int watchNumber = ((Number) item.get("watchNumber")).intValue();
            if (watchNumber == 1) {
                assertThat(((Number) item.get("reviewCount")).intValue()).isEqualTo(1);
                assertThat(previews).hasSize(1);
                assertThat(previews.get(0).get("comment")).isEqualTo("Season review");
                assertThat(((Number) previews.get(0).get("watchNumber")).intValue()).isEqualTo(1);
            } else if (watchNumber == 2) {
                assertThat(((Number) item.get("reviewCount")).intValue()).isEqualTo(1);
                assertThat(previews).hasSize(1);
                assertThat(previews.stream().map(preview -> preview.get("comment")))
                        .containsExactly("Season pass 2 review");
                assertThat(previews.stream()
                        .map(preview -> ((Number) preview.get("watchNumber")).intValue()))
                        .containsOnly(2);
            } else if (watchNumber == 3) {
                assertThat(((Number) item.get("reviewCount")).intValue()).isEqualTo(1);
                assertThat(previews).singleElement()
                        .extracting(preview -> preview.get("comment"))
                        .isEqualTo("Season pass 3 review");
            } else {
                assertThat(((Number) item.get("reviewCount")).intValue()).isZero();
                assertThat(previews).isEmpty();
            }
        }

        mockMvc.perform(get("/users/{userId}/diary/view", owner.id())
                        .cookie(owner.accessToken())
                        .param("type", "SEASON")
                        .param("hasReview", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3));
    }

    @Test
    @DisplayName("[diaryView] Should Hide A Projection Until Its History Revision Is Computed")
    void shouldHideAProjectionUntilItsHistoryRevisionIsComputed() throws Exception {
        RegisteredUser owner = registerUser();
        Content series = persistContent(ContentType.SERIES, "4998", null, null, null);
        Content episode = persistContent(ContentType.EPISODE, null, "4998", 1, 1);
        DiaryEntry anchor = persistEntry(userRepository.findById(owner.id()).orElseThrow(),
                episode, LocalDate.of(2026, 1, 2), EPISODE_RECORDED_AT);
        Instant validUntil = Instant.parse("2099-01-01T00:00:00Z");
        historyStateRepository.saveAndFlush(UserSeriesHistoryState.builder()
                .id(new UserSeriesHistoryState.Key(owner.id(), "4998"))
                .historyRevision(2L)
                .computedRevision(1L)
                .scheduleVersion(1L)
                .validUntil(validUntil)
                .build());
        completenessRepository.saveAndFlush(markerFor("4998", CalendarScheduleCompleteness.GroupType.SERIES, null)
                .toBuilder().scopeVersion(1L).build());
        projectionRepository.saveAndFlush(DiaryCompletionProjection.builder()
                .userId(owner.id())
                .contentId(series.getId())
                .contentType(ContentType.SERIES)
                .watchNumber(1)
                .anchorDiaryEntryId(anchor.getId())
                .completedOn(LocalDate.of(2026, 1, 2))
                .orderedAt(Instant.parse("2026-01-02T12:00:00Z"))
                .historyRevision(2L)
                .scheduleVersion(1L)
                .validUntil(validUntil)
                .build());

        var stalePage = diaryViewRepository.findPage(owner.id(), "US", "en-US", Instant.now(),
                new DiaryViewFilter(null, null, null, null, null, null),
                org.springframework.data.domain.PageRequest.of(0, 20));

        assertThat(stalePage.getContent()).extracting(DiaryViewRepository.DiaryViewKey::kind)
                .containsExactly("PERSISTED_ENTRY");
        assertThat(stalePage.getTotalElements()).isEqualTo(1L);

        UserSeriesHistoryState.Key stateKey = new UserSeriesHistoryState.Key(owner.id(), "4998");
        historyStateRepository.deleteById(stateKey);
        historyStateRepository.saveAndFlush(UserSeriesHistoryState.builder()
                .id(stateKey)
                .historyRevision(2L)
                .computedRevision(2L)
                .scheduleVersion(1L)
                .validUntil(validUntil)
                .build());
        var currentPage = diaryViewRepository.findPage(owner.id(), "US", "en-US", Instant.now(),
                new DiaryViewFilter(null, null, null, null, null, null),
                org.springframework.data.domain.PageRequest.of(0, 20));

        assertThat(currentPage.getContent()).extracting(DiaryViewRepository.DiaryViewKey::kind)
                .containsExactlyInAnyOrder("PERSISTED_ENTRY", "DERIVED_COMPLETION");
        assertThat(currentPage.getTotalElements()).isEqualTo(2L);
    }

    @Test
    void shouldGroupBeforePagingAndKeepMovieInterruptions() throws Exception {
        var owner = registerUser();
        User user = userRepository.findById(owner.id()).orElseThrow();
        LocalDate date = LocalDate.of(2026, 11, 4);
        for (int episodeNumber = 1; episodeNumber <= 4; episodeNumber++) {
            Content episode = persistContent(ContentType.EPISODE, null, "910001", 1, episodeNumber);
            episode.setRuntimeMinutes(episodeNumber >= 3 ? 40 : 30);
            contentRepository.saveAndFlush(episode);
            DiaryEntry watched = persistEntry(user, episode, date, EPISODE_RECORDED_AT.plusMinutes(episodeNumber * 2));
            if (episodeNumber >= 3) {
                watched.setComment("review");
                diaryEntryRepository.saveAndFlush(watched);
            }
        }
        Content movie = persistContent(ContentType.MOVIE, "910002", null, null, null);
        DiaryEntry interruption = persistEntry(user, movie, date, EPISODE_RECORDED_AT.plusMinutes(5));
        var filter = new DiaryViewFilter(null, null, null, null, null, null);
        var page = diaryViewRepository.findGroupedPage(owner.id(), "US", "en-US", Instant.now(), filter,
                org.springframework.data.domain.PageRequest.of(0, 2));
        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getContent()).extracting(DiaryViewRepository.GroupedDiaryViewKey::groupSize)
                .containsExactly(2L, 1L);
        assertThat(page.getContent().getFirst().episodeCount()).isEqualTo(2);
        assertThat(page.getContent().getFirst().seasonCount()).isEqualTo(1);
        assertThat(page.getContent().getFirst().totalRuntimeMinutes()).isEqualTo(80L);
        var next = diaryViewRepository.findGroupedPage(owner.id(), "US", "en-US", Instant.now(), filter,
                org.springframework.data.domain.PageRequest.of(1, 2));
        assertThat(next.getContent()).singleElement().satisfies(group -> {
            assertThat(group.groupSize()).isEqualTo(2);
            assertThat(group.episodeCount()).isEqualTo(2);
            assertThat(group.totalRuntimeMinutes()).isEqualTo(60L);
        });
        historyStateRepository.saveAndFlush(UserSeriesHistoryState.builder()
                .id(new UserSeriesHistoryState.Key(owner.id(), "910001"))
                .historyRevision(0L).computedRevision(0L).scheduleVersion(0L)
                .validUntil(Instant.parse("2099-01-01T00:00:00Z")).build());
        var firstPage = mockMvc.perform(get("/users/{userId}/diary/view", owner.id()).cookie(owner.accessToken())
                        .param("grouped", "true").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").doesNotExist())
                .andExpect(jsonPath("$.hasNext").value(true))
                .andExpect(jsonPath("$.nextCursor").isNotEmpty())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].kind").value("GROUPED"))
                .andExpect(jsonPath("$.content[0].content.type").value("SERIES"))
                .andExpect(jsonPath("$.content[0].content.tmdbId").value("910001"))
                .andExpect(jsonPath("$.content[0].groupType").value("EPISODE"))
                .andExpect(jsonPath("$.content[0].totalRuntimeMinutes").value(80))
                .andExpect(jsonPath("$.content[0].items").doesNotExist())
                .andExpect(jsonPath("$.content[0].diaryEntryId").doesNotExist())
                .andExpect(jsonPath("$.content[1].kind").value("PERSISTED_ENTRY"))
                .andExpect(jsonPath("$.content[1].diaryEntryId").value(interruption.getId().toString()))
                .andReturn();
        String cursor = JsonPath.read(firstPage.getResponse().getContentAsString(), "$.nextCursor");
        mockMvc.perform(get("/users/{userId}/diary/view", owner.id()).cookie(owner.accessToken())
                        .param("grouped", "true").param("size", "2").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.nextCursor").doesNotExist())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].kind").value("GROUPED"))
                .andExpect(jsonPath("$.content[0].content.tmdbId").value("910001"))
                .andExpect(jsonPath("$.content[0].episodeCount").value(2))
                .andExpect(jsonPath("$.content[0].totalRuntimeMinutes").value(60));
        mockMvc.perform(get("/users/{userId}/diary/view", owner.id()).cookie(owner.accessToken())
                        .param("grouped", "true").param("hasReview", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].kind").value("PERSISTED_ENTRY"))
                .andExpect(jsonPath("$.content[1].kind").value("PERSISTED_ENTRY"));
        mockMvc.perform(get("/users/{userId}/diary/view", owner.id()).cookie(owner.accessToken()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(5));
    }

    @Test
    void shouldBreakGroupsByPassAndEffectiveDayAndKeepUnknownRuntime() throws Exception {
        var owner = registerUser();
        User user = userRepository.findById(owner.id()).orElseThrow();
        Content episode = persistContent(ContentType.EPISODE, null, "910003", 1, 1);
        Content second = persistContent(ContentType.EPISODE, null, "910003", 2, 1);
        episode.setRuntimeMinutes(45);
        contentRepository.saveAndFlush(episode);
        persistEntry(user, episode, null, EPISODE_RECORDED_AT, 1);
        persistEntry(user, second, null, EPISODE_RECORDED_AT.plusMinutes(1), 1);
        persistEntry(user, episode, null, EPISODE_RECORDED_AT.plusMinutes(2), 2);
        persistEntry(user, second, null, EPISODE_RECORDED_AT.plusDays(1), 2);
        var page = diaryViewRepository.findGroupedPage(owner.id(), "US", "en-US", Instant.now(),
                new DiaryViewFilter(null, null, null, null, null, null),
                org.springframework.data.domain.PageRequest.of(0, 20));
        assertThat(page.getTotalElements()).isEqualTo(3);
        var group = page.getContent().getLast();
        assertThat(group.groupSize()).isEqualTo(2);
        assertThat(group.seasonCount()).isEqualTo(2);
        assertThat(group.episodeCount()).isEqualTo(2);
        assertThat(group.totalRuntimeMinutes()).isNull();
        assertThat(group.groupDate()).isEqualTo(EPISODE_RECORDED_AT.toLocalDate());
    }

    @Test
    void shouldRecoverOnlySameDayEpisodesForFilteredSeasonCompletions() throws Exception {
        var owner = registerUser();
        User user = userRepository.findById(owner.id()).orElseThrow();
        String seriesId = "910004";
        persistContent(ContentType.SERIES, seriesId, null, null, null);
        LocalDate date = LocalDate.of(2026, 11, 4);
        Instant validUntil = Instant.parse("2099-01-01T00:00:00Z");
        List<UUID> completionDayEntries = new ArrayList<>();
        List<UUID> previousDayEntries = new ArrayList<>();
        historyStateRepository.saveAndFlush(UserSeriesHistoryState.builder()
                .id(new UserSeriesHistoryState.Key(owner.id(), seriesId))
                .historyRevision(1L).computedRevision(1L).scheduleVersion(1L).validUntil(validUntil).build());
        for (int seasonNumber = 1; seasonNumber <= 2; seasonNumber++) {
            Content season = persistContent(ContentType.SEASON, null, seriesId, seasonNumber, null);
            DiaryEntry anchor = null;
            for (int episodeNumber = 1; episodeNumber <= 2; episodeNumber++) {
                Content episode = persistContent(ContentType.EPISODE, null, seriesId, seasonNumber, episodeNumber);
                episode.setRuntimeMinutes(30);
                contentRepository.saveAndFlush(episode);
                anchor = persistEntry(user, episode, episodeNumber == 1 ? date.minusDays(1) : date,
                        EPISODE_RECORDED_AT.plusMinutes(seasonNumber * 10 + episodeNumber));
                (episodeNumber == 1 ? previousDayEntries : completionDayEntries).add(anchor.getId());
            }
            completenessRepository.saveAndFlush(markerFor(seriesId,
                    CalendarScheduleCompleteness.GroupType.SEASON, seasonNumber).toBuilder().scopeVersion(1L).build());
            projectionRepository.saveAndFlush(DiaryCompletionProjection.builder()
                    .userId(owner.id()).contentId(season.getId()).contentType(ContentType.SEASON)
                    .watchNumber(1).anchorDiaryEntryId(anchor.getId()).completedOn(date)
                    .orderedAt(date.atStartOfDay(ZoneOffset.UTC).toInstant())
                    .historyRevision(1L).scheduleVersion(1L).validUntil(validUntil).build());
        }
        var filtered = diaryViewRepository.findGroupedPage(owner.id(), "US", "en-US", Instant.now(),
                new DiaryViewFilter(ContentType.SEASON, null, null, null, null, null),
                org.springframework.data.domain.PageRequest.of(0, 20));
        assertThat(filtered.getContent()).singleElement().satisfies(group -> {
            assertThat(group.groupType()).isEqualTo(ContentType.SEASON);
            assertThat(group.groupSize()).isEqualTo(2);
            assertThat(group.episodeCount()).isEqualTo(2);
            assertThat(group.seasonCount()).isEqualTo(2);
            assertThat(group.totalRuntimeMinutes()).isEqualTo(60L);
            assertThat(group.memberEntryIds()).containsExactlyElementsOf(completionDayEntries.reversed());
        });
        var unfiltered = diaryViewRepository.findGroupedPage(owner.id(), "US", "en-US", Instant.now(),
                new DiaryViewFilter(null, null, null, null, null, null),
                org.springframework.data.domain.PageRequest.of(0, 20));
        assertThat(unfiltered.getTotalElements()).isEqualTo(2);
        assertThat(unfiltered.getContent()).satisfiesExactly(completionDay -> {
            assertThat(completionDay.groupDate()).isEqualTo(date);
            assertThat(completionDay.groupType()).isEqualTo(ContentType.SEASON);
            assertThat(completionDay.groupSize()).isEqualTo(4);
            assertThat(completionDay.episodeCount()).isEqualTo(2);
            assertThat(completionDay.totalRuntimeMinutes()).isEqualTo(60L);
            assertThat(completionDay.memberEntryIds()).containsExactlyElementsOf(completionDayEntries.reversed());
        }, previousDay -> {
            assertThat(previousDay.groupDate()).isEqualTo(date.minusDays(1));
            assertThat(previousDay.groupType()).isEqualTo(ContentType.EPISODE);
            assertThat(previousDay.groupSize()).isEqualTo(2);
            assertThat(previousDay.episodeCount()).isEqualTo(2);
            assertThat(previousDay.totalRuntimeMinutes()).isEqualTo(60L);
            assertThat(previousDay.memberEntryIds()).containsExactlyElementsOf(previousDayEntries.reversed());
        });
    }

    private RegisteredUser registerUser() throws Exception {
        String username = "diaryview" + UUID.randomUUID().toString().replace("-", "");
        TestRegistrationHelper.RegisteredTestUser registered = TestRegistrationHelper.register(
                mockMvc, userRepository, emailConfirmationSender,
                username, "Diary View", username + "@example.com", true);
        return new RegisteredUser(registered.id(), registered.accessToken());
    }

    private Content persistContent(
            ContentType type,
            String tmdbId,
            String seriesTmdbId,
            Integer seasonNumber,
            Integer episodeNumber) {
        LocalDateTime now = LocalDateTime.now();
        return contentRepository.saveAndFlush(Content.builder()
                .type(type)
                .tmdbId(tmdbId)
                .seriesTmdbId(seriesTmdbId)
                .seasonNumber(seasonNumber)
                .episodeNumber(episodeNumber)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private DiaryEntry persistEntry(User user, Content content, LocalDate watchedDate, LocalDateTime createdAt) {
        return persistEntry(user, content, watchedDate, createdAt, 1);
    }

    private DiaryEntry persistEntry(
            User user, Content content, LocalDate watchedDate, LocalDateTime createdAt, int watchNumber) {
        return diaryEntryRepository.saveAndFlush(DiaryEntry.builder()
                .user(user)
                .content(content)
                .watchNumber(watchNumber)
                .watchedDate(watchedDate)
                .createdAt(createdAt)
                .updatedAt(createdAt)
                .ignore(false)
                .build());
    }

    private CalendarScheduleCompleteness marker(
            CalendarScheduleCompleteness.GroupType type,
            Integer seasonNumber) {
        return markerFor(SERIES_TMDB_ID, type, seasonNumber);
    }

    private CalendarScheduleCompleteness markerFor(
            String seriesTmdbId,
            CalendarScheduleCompleteness.GroupType type,
            Integer seasonNumber) {
        return CalendarScheduleCompleteness.builder()
                .groupType(type)
                .seriesTmdbId(seriesTmdbId)
                .seasonNumber(seasonNumber)
                .region("US")
                .language("en-US")
                .expectedEpisodeCount(1)
                .complete(true)
                .lastCheckedAt(EPISODE_RECORDED_AT)
                .build();
    }

    private record RegisteredUser(UUID id, Cookie accessToken) {
    }
}
