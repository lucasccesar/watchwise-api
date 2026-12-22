package com.watchwise.watchwise_api.seriesprogress.repository;

import org.springframework.test.context.ContextConfiguration;
import com.watchwise_test.WatchwiseJpaTestApplication;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.calendar.entity.CalendarScheduleCompleteness;
import com.watchwise.watchwise_api.calendar.repository.CalendarScheduleCompletenessRepository;
import com.watchwise.watchwise_api.diaryentry.entity.DiaryEntry;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryRepository;
import com.watchwise.watchwise_api.diarycompletion.entity.DiaryCompletionProjection;
import com.watchwise.watchwise_api.diarycompletion.entity.UserSeriesHistoryState;
import com.watchwise.watchwise_api.diarycompletion.repository.DiaryCompletionProjectionRepository;
import com.watchwise.watchwise_api.diarycompletion.repository.UserSeriesHistoryStateRepository;
import com.watchwise.watchwise_api.dropped.entity.DroppedEntry;
import com.watchwise.watchwise_api.dropped.repository.DroppedEntryRepository;
import com.watchwise.watchwise_api.seriesprogress.entity.SeriesProgressMetadata;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ContextConfiguration(classes = WatchwiseJpaTestApplication.class)
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
class SeriesProgressReadRepositoryTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine").withDatabaseName("ww_series_7h41");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        String jdbcUrl = postgres.getJdbcUrl();
        int port = postgres.getMappedPort(5432);
        if (!List.of("localhost", "127.0.0.1").contains(postgres.getHost())
                || port == 15432 || port == 15433 || !jdbcUrl.split("[?]", 2)[0].endsWith(":" + port + "/ww_series_7h41")) {
            throw new IllegalStateException("Unexpected datasource for isolated series progress tests");
        }
        try (var connection = java.sql.DriverManager.getConnection(jdbcUrl, postgres.getUsername(), postgres.getPassword());
             var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT current_database(), current_setting('server_version_num')")) {
            if (!result.next() || !"ww_series_7h41".equals(result.getString(1)) || result.getInt(2) / 10000 != 16) {
                throw new IllegalStateException("Unexpected ephemeral PostgreSQL identity");
            }
            System.out.println("Verified isolated PostgreSQL datasource before Spring: " + jdbcUrl);
        } catch (java.sql.SQLException failure) {
            throw new IllegalStateException("Could not verify ephemeral PostgreSQL datasource", failure);
        }
        registry.add("spring.datasource.url", () -> jdbcUrl);
        registry.add("spring.flyway.url", () -> jdbcUrl);
        registry.add("spring.flyway.user", postgres::getUsername);
        registry.add("spring.flyway.password", postgres::getPassword);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.jpa.properties.hibernate.generate_statistics", () -> "true");
    }

    @Autowired
    private SeriesProgressReadRepository seriesProgressReadRepository;

    @Autowired
    private DiaryEntryRepository diaryEntryRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ContentRepository contentRepository;

    @Autowired
    private DroppedEntryRepository droppedEntryRepository;

    @Autowired
    private SeriesProgressMetadataRepository metadataRepository;

    @Autowired
    private DiaryCompletionProjectionRepository projectionRepository;

    @Autowired
    private UserSeriesHistoryStateRepository historyStateRepository;

    @Autowired
    private CalendarScheduleCompletenessRepository completenessRepository;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @PersistenceContext
    private EntityManager entityManager;

    private User lucas;
    private User marina;

    @BeforeEach
    void setUp() {
        diaryEntryRepository.deleteAll();
        projectionRepository.deleteAll();
        historyStateRepository.deleteAll();
        completenessRepository.deleteAll();
        droppedEntryRepository.deleteAll();
        metadataRepository.deleteAll();
        contentRepository.deleteAll();
        userRepository.deleteAll();
        lucas = userRepository.save(buildUser("lucas", "lucas-series-progress@email.com"));
        marina = userRepository.save(buildUser("marina", "marina-series-progress@email.com"));
    }

    @Test
    @DisplayName("[findCandidatesByUserId] Should Batch Progress And Keep Last Coordinates With Its Date")
    void shouldBatchProgressAndKeepLastCoordinatesWithItsDate() {
        Content firstEpisode = saveEpisode("1399", 1, 1, 40);
        Content secondEpisode = saveEpisode("1399", 1, 2, null);
        Content secondSeasonEpisode = saveEpisode("1399", 2, 1, 50);
        Content specialEpisode = saveEpisode("1399", 0, 99, 999);

        saveEntry(firstEpisode, 1, LocalDate.of(2024, 1, 1), LocalDateTime.of(2024, 1, 1, 10, 0));
        saveEntry(secondEpisode, 1, LocalDate.of(2024, 2, 1), LocalDateTime.of(2024, 2, 1, 10, 0));
        saveEntry(secondSeasonEpisode, 1, LocalDate.of(2024, 2, 1), LocalDateTime.of(2024, 2, 1, 11, 0));
        saveEntry(firstEpisode, 2, LocalDate.of(2024, 3, 1), LocalDateTime.of(2024, 3, 1, 10, 0));
        saveEntry(specialEpisode, 1, LocalDate.of(2024, 12, 1), LocalDateTime.of(2024, 12, 1, 10, 0));
        saveMetadata("1399", 8, 400, LocalDate.of(2025, 1, 1));
        entityManager.clear();

        var page = seriesProgressReadRepository.findCandidatesByUserId(
                lucas.getId(), SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED, PageRequest.of(0, 10));

        assertThat(page.getContent()).hasSize(1);
        var row = page.getContent().getFirst();
        assertThat(row.getSeriesTmdbId()).isEqualTo("1399");
        assertThat(row.getWatchedEpisodeCount()).isEqualTo(3L);
        assertThat(row.getWatchedRuntimeMinutes()).isNull();
        assertThat(row.getMaxSeasonNumber()).isEqualTo(2);
        assertThat(row.getMaxEpisodeNumber()).isEqualTo(1);
        assertThat(row.getLastWatchedDate()).isEqualTo(LocalDate.of(2024, 3, 1));
        assertThat(row.getLastWatchedSeasonNumber()).isEqualTo(1);
        assertThat(row.getLastWatchedEpisodeNumber()).isEqualTo(1);
        assertThat(row.getTotalReleasedEpisodeCount()).isEqualTo(8);
        assertThat(row.getTotalKnownRuntime()).isEqualTo(400);
        assertThat(row.getLastReleasedEpisodeDate()).isEqualTo(LocalDate.of(2025, 1, 1));
        assertThat(row.getRemainingEpisodeCount()).isEqualTo(5L);
        assertThat(row.getRemainingRuntimeMinutes()).isNull();
    }

    @Test
    @DisplayName("[findCandidatesByUserId] Should Tie Break By Series Id And Put Missing Runtime Last For Runtime Sort")
    void shouldTieBreakBySeriesIdAndPutMissingRuntimeLast() {
        Content firstSeriesEpisode = saveEpisode("1399", 1, 1, null);
        Content secondSeriesEpisode = saveEpisode("1396", 1, 1, 10);
        Content missingMetadataEpisode = saveEpisode("1400", 1, 1, 20);
        LocalDate tiedDate = LocalDate.of(2024, 5, 1);
        saveEntry(firstSeriesEpisode, 1, tiedDate, LocalDateTime.of(2024, 5, 1, 10, 0));
        saveEntry(secondSeriesEpisode, 1, tiedDate, LocalDateTime.of(2024, 5, 1, 10, 0));
        saveEntry(missingMetadataEpisode, 1, LocalDate.of(2024, 6, 1), LocalDateTime.of(2024, 6, 1, 10, 0));
        saveMetadata("1399", 2, 100, LocalDate.of(2024, 5, 1));
        saveMetadata("1396", 2, 100, LocalDate.of(2024, 5, 1));
        entityManager.clear();

        var page = seriesProgressReadRepository.findCandidatesByUserId(
                lucas.getId(), SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED, PageRequest.of(0, 10));

        assertThat(page.getContent()).extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .containsExactly("1400", "1396", "1399");

        var runtimePage = seriesProgressReadRepository.findCandidatesByUserId(
                lucas.getId(), SeriesProgressReadRepository.SeriesProgressSort.REMAINING_RUNTIME, PageRequest.of(0, 10));
        assertThat(runtimePage.getContent()).extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .containsExactly("1396", "1399", "1400");
    }

    @Test
    @DisplayName("[findCandidatesByUserId] Should Sort By Last Released Date Descending")
    void shouldSortByLastReleasedDateDescending() {
        saveProgressSeries("1399", 1, 3, 100, LocalDate.of(2024, 1, 1));
        saveProgressSeries("1396", 1, 4, 100, LocalDate.of(2024, 3, 1));
        saveProgressSeries("1400", 1, 2, 100, LocalDate.of(2024, 2, 1));
        entityManager.clear();

        var page = seriesProgressReadRepository.findCandidatesByUserId(
                lucas.getId(), SeriesProgressReadRepository.SeriesProgressSort.LAST_RELEASED, PageRequest.of(0, 10));

        assertThat(page.getContent()).extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .containsExactly("1396", "1400", "1399");
    }

    @Test
    @DisplayName("[findCandidatesByUserId] Should Sort By Remaining Episodes Ascending")
    void shouldSortByRemainingEpisodesAscending() {
        saveProgressSeries("1399", 1, 3, 100, LocalDate.of(2024, 1, 1));
        saveProgressSeries("1396", 1, 4, 100, LocalDate.of(2024, 2, 1));
        saveProgressSeries("1400", 1, 2, 100, LocalDate.of(2024, 3, 1));
        entityManager.clear();

        var page = seriesProgressReadRepository.findCandidatesByUserId(
                lucas.getId(), SeriesProgressReadRepository.SeriesProgressSort.REMAINING_EPISODES,
                Sort.Direction.ASC, PageRequest.of(0, 10));

        assertThat(page.getContent()).extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .containsExactly("1400", "1399", "1396");
    }

    @Test
    @DisplayName("[findCandidatesByUserId] Should Isolate Candidates By User")
    void shouldIsolateCandidatesByUser() {
        Content lucasEpisode = saveEpisode("1399", 1, 1, 40);
        Content marinaEpisode = saveEpisode("1400", 1, 1, 40);
        saveEntry(lucas, lucasEpisode, 1, LocalDate.of(2024, 1, 1), LocalDateTime.of(2024, 1, 1, 10, 0));
        saveEntry(marina, marinaEpisode, 1, LocalDate.of(2024, 1, 1), LocalDateTime.of(2024, 1, 1, 10, 0));
        saveMetadata("1399", 2, 100, LocalDate.of(2024, 2, 1));
        saveMetadata("1400", 2, 100, LocalDate.of(2024, 2, 1));
        entityManager.clear();

        var lucasPage = seriesProgressReadRepository.findCandidatesByUserId(
                lucas.getId(), SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED, PageRequest.of(0, 10));
        var marinaPage = seriesProgressReadRepository.findCandidatesByUserId(
                marina.getId(), SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED, PageRequest.of(0, 10));

        assertThat(lucasPage.getContent()).extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .containsExactly("1399");
        assertThat(marinaPage.getContent()).extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .containsExactly("1400");
    }

    @Test
    @DisplayName("[findCandidatesByUserId] Should Preserve Null Total Known Runtime")
    void shouldPreserveNullTotalKnownRuntime() {
        Content episode = saveEpisode("1399", 1, 1, 40);
        saveEntry(lucas, episode, 1, LocalDate.of(2024, 1, 1), LocalDateTime.of(2024, 1, 1, 10, 0));
        saveMetadata("1399", 2, null, LocalDate.of(2024, 2, 1));
        entityManager.clear();

        var row = seriesProgressReadRepository.findCandidatesByUserId(
                lucas.getId(), SeriesProgressReadRepository.SeriesProgressSort.REMAINING_RUNTIME, PageRequest.of(0, 10))
                .getContent().getFirst();

        assertThat(row.getTotalKnownRuntime()).isNull();
        assertThat(row.getRemainingRuntimeMinutes()).isNull();
    }

    @Test
    @DisplayName("[findCandidatesByUserId] Should Include Started Series With A Completion Projection When New Episodes Are Pending")
    void shouldIncludeStartedSeriesAfterNewEpisodesAreReleased() {
        Content watched = saveEpisode("1410", 1, 1, 40);
        Content oldSeriesMarker = saveContent("1410", ContentType.SERIES);
        saveEntry(watched, 1, LocalDate.of(2024, 1, 1), LocalDateTime.of(2024, 1, 1, 10, 0));
        saveMetadata("1410", 2, 80, LocalDate.of(2024, 2, 1));
        saveCompletion(oldSeriesMarker, "1410");
        entityManager.clear();

        var page = seriesProgressReadRepository.findCandidatesByUserId(
                lucas.getId(), SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED, PageRequest.of(0, 10));

        assertThat(page.getContent()).extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .contains("1410");
        assertThat(page.getTotalElements()).isEqualTo(1L);
    }

    @Test
    @DisplayName("[findCandidatesByUserId] Should Keep A Series In Progress When Projection State Is Stale")
    void shouldKeepSeriesInProgressWhenCompletionStateIsStale() {
        String seriesTmdbId = "1411";
        Content episode = saveEpisode(seriesTmdbId, 1, 1, 40);
        Content series = saveContent(seriesTmdbId, ContentType.SERIES);
        saveEntry(episode, 1, LocalDate.of(2024, 1, 1), LocalDateTime.of(2024, 1, 1, 10, 0));
        saveMetadata(seriesTmdbId, 1, 40, LocalDate.of(2024, 1, 1));
        completenessRepository.saveAndFlush(CalendarScheduleCompleteness.builder()
                .groupType(CalendarScheduleCompleteness.GroupType.SERIES)
                .seriesTmdbId(seriesTmdbId)
                .region(lucas.getPreferredRegion())
                .language(lucas.getPreferredLanguage())
                .expectedEpisodeCount(1)
                .complete(true)
                .lastCheckedAt(LocalDateTime.now())
                .scopeVersion(1L)
                .build());
        historyStateRepository.saveAndFlush(UserSeriesHistoryState.builder()
                .id(new UserSeriesHistoryState.Key(lucas.getId(), seriesTmdbId))
                .historyRevision(1L)
                .computedRevision(0L)
                .scheduleVersion(1L)
                .validUntil(Instant.parse("2020-01-01T00:00:00Z"))
                .build());
        projectionRepository.saveAndFlush(DiaryCompletionProjection.builder()
                .userId(lucas.getId())
                .contentId(series.getId())
                .contentType(ContentType.SERIES)
                .watchNumber(1)
                .orderedAt(Instant.parse("2024-01-01T10:00:00Z"))
                .historyRevision(1L)
                .scheduleVersion(1L)
                .validUntil(Instant.parse("2099-01-01T00:00:00Z"))
                .build());
        entityManager.clear();

        var page = seriesProgressReadRepository.findCandidatesByUserId(
                lucas.getId(), SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED, PageRequest.of(0, 10));

        assertThat(page.getContent()).extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .containsExactly(seriesTmdbId);
        assertThat(page.getTotalElements()).isEqualTo(1L);
    }

    @Test
    @DisplayName("[series progress] Should Ignore Expired And Incomplete Completion Evidence")
    void shouldIgnoreExpiredAndIncompleteCompletionEvidence() {
        List<String> seriesIds = List.of("1420", "1421", "1422", "1423", "1424");
        for (int index = 0; index < seriesIds.size(); index++) {
            String seriesTmdbId = seriesIds.get(index);
            Content series = saveContent(seriesTmdbId, ContentType.SERIES);
            Content episode = saveEpisode(seriesTmdbId, 1, 1, 40);
            saveEntry(episode, 1, LocalDate.of(2024, 1, 1), LocalDateTime.of(2024, 1, 1, 10, 0));

            historyStateRepository.saveAndFlush(UserSeriesHistoryState.builder()
                    .id(new UserSeriesHistoryState.Key(lucas.getId(), seriesTmdbId))
                    .historyRevision(1L).computedRevision(1L).scheduleVersion(1L)
                    .validUntil(index == 0 ? Instant.parse("2020-01-01T00:00:00Z") : Instant.now().plusSeconds(3600))
                    .build());
            projectionRepository.saveAndFlush(DiaryCompletionProjection.builder()
                    .userId(lucas.getId()).contentId(series.getId()).contentType(ContentType.SERIES)
                    .watchNumber(1).orderedAt(Instant.now())
                    .historyRevision(1L).scheduleVersion(1L)
                    .validUntil(index == 1 ? Instant.parse("2020-01-01T00:00:00Z") : Instant.now().plusSeconds(3600))
                    .build());
            completenessRepository.saveAndFlush(CalendarScheduleCompleteness.builder()
                    .groupType(CalendarScheduleCompleteness.GroupType.SERIES)
                    .seriesTmdbId(seriesTmdbId).region(lucas.getPreferredRegion())
                    .language(lucas.getPreferredLanguage()).expectedEpisodeCount(1)
                    .complete(index != 2).lastCheckedAt(LocalDateTime.now())
                    .scopeVersion(index == 3 ? 2L : 1L).build());
        }

        String missingMarkerSeriesId = "1425";
        Content missingMarkerSeries = saveContent(missingMarkerSeriesId, ContentType.SERIES);
        Content missingMarkerEpisode = saveEpisode(missingMarkerSeriesId, 1, 1, 40);
        saveEntry(missingMarkerEpisode, 1, LocalDate.of(2024, 1, 1), LocalDateTime.of(2024, 1, 1, 10, 0));
        historyStateRepository.saveAndFlush(UserSeriesHistoryState.builder()
                .id(new UserSeriesHistoryState.Key(lucas.getId(), missingMarkerSeriesId))
                .historyRevision(1L).computedRevision(1L).scheduleVersion(1L)
                .validUntil(Instant.now().plusSeconds(3600)).build());
        projectionRepository.saveAndFlush(DiaryCompletionProjection.builder()
                .userId(lucas.getId()).contentId(missingMarkerSeries.getId()).contentType(ContentType.SERIES)
                .watchNumber(1).orderedAt(Instant.now()).historyRevision(1L).scheduleVersion(1L)
                .validUntil(Instant.now().plusSeconds(3600)).build());
        entityManager.clear();

        var page = seriesProgressReadRepository.findCandidatesByUserId(
                lucas.getId(), SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED, PageRequest.of(0, 20));
        var totals = seriesProgressReadRepository.findStartedGlobalTotalsByUserId(lucas.getId());

        assertThat(page.getContent()).extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .containsExactlyInAnyOrderElementsOf(List.of("1420", "1421", "1422", "1423", "1425"));
        assertThat(page.getTotalElements()).isEqualTo(5L);
        assertThat(totals.getWatchedEpisodeCount()).isEqualTo(6L);
    }

    @Test
    @DisplayName("[findCandidatesByUserId] Should Execute One Data Query And One Count Query")
    void shouldExecuteOneDataQueryAndOneCountQuery() {
        saveProgressSeries("1399", 1, 2, 100, LocalDate.of(2024, 1, 1));
        saveProgressSeries("1396", 1, 3, 100, LocalDate.of(2024, 2, 1));
        entityManager.flush();
        entityManager.clear();
        Statistics statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        statistics.clear();

        seriesProgressReadRepository.findCandidatesByUserId(
                lucas.getId(), SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED, PageRequest.of(0, 1));

        assertThat(statistics.getPrepareStatementCount()).isEqualTo(2);
        assertThat(statistics.getQueryExecutionCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("[findCandidatesByUserId] Should Reject A Null Sort")
    void shouldRejectNullSort() {
        assertThatThrownBy(() -> seriesProgressReadRepository.findCandidatesByUserId(
                lucas.getId(), null, PageRequest.of(0, 10)))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("[started series progress] Should Include Completed And Dropped Started Series But Exclude Specials And Rewatches")
    void shouldIncludeCompletedAndDroppedStartedSeriesButExcludeSpecialsAndRewatches() {
        Content firstSeriesEpisode = saveEpisode("1399", 1, 1, 40);
        Content firstSeriesSpecial = saveEpisode("1399", 0, 1, 999);
        Content secondSeriesEpisode = saveEpisode("1396", 1, 1, 10);
        Content offPageEpisode = saveEpisode("1400", 1, 1, 20);
        Content completedEpisode = saveEpisode("1401", 1, 1, 30);
        Content completedSeries = saveContent("1401", ContentType.SERIES);
        Content droppedEpisode = saveEpisode("1402", 1, 1, 30);
        Content droppedSeries = saveContent("1402", ContentType.SERIES);

        saveEntry(firstSeriesEpisode, 1, LocalDate.of(2024, 1, 1), LocalDateTime.of(2024, 1, 1, 10, 0));
        saveEntry(firstSeriesEpisode, 2, LocalDate.of(2024, 2, 1), LocalDateTime.of(2024, 2, 1, 10, 0));
        saveEntry(firstSeriesSpecial, 1, LocalDate.of(2024, 3, 1), LocalDateTime.of(2024, 3, 1, 10, 0));
        saveEntry(secondSeriesEpisode, 1, LocalDate.of(2024, 1, 1), LocalDateTime.of(2024, 1, 1, 10, 0));
        saveEntry(offPageEpisode, 1, LocalDate.of(2024, 1, 1), LocalDateTime.of(2024, 1, 1, 10, 0));
        saveEntry(completedEpisode, 1, LocalDate.of(2024, 1, 1), LocalDateTime.of(2024, 1, 1, 10, 0));
        saveCompletion(completedSeries, "1401");
        saveMetadata("1401", 1, 30, LocalDate.of(2024, 1, 1));
        saveEntry(droppedEpisode, 1, LocalDate.of(2024, 1, 1), LocalDateTime.of(2024, 1, 1, 10, 0));
        LocalDateTime now = LocalDateTime.of(2024, 4, 1, 10, 0);
        droppedEntryRepository.saveAndFlush(DroppedEntry.builder()
                .user(lucas).content(droppedSeries).type(ContentType.SERIES)
                .createdAt(now).updatedAt(now).build());
        entityManager.clear();

        var inProgressPage = seriesProgressReadRepository.findCandidatesByUserId(
                lucas.getId(), SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED, PageRequest.of(0, 10));
        assertThat(inProgressPage.getTotalElements()).isEqualTo(3L);

        var firstWindow = seriesProgressReadRepository.findCandidateSliceByUserId(
                lucas.getId(), SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED,
                Sort.Direction.DESC, PageRequest.of(0, 2));
        var secondWindow = seriesProgressReadRepository.findCandidateSliceByUserId(
                lucas.getId(), SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED,
                Sort.Direction.DESC, PageRequest.of(1, 2));
        assertThat(firstWindow.getContent())
                .extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .containsExactly("1399", "1396");
        assertThat(firstWindow.hasNext()).isTrue();
        assertThat(secondWindow.getContent())
                .extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .containsExactly("1400");
        assertThat(secondWindow.hasNext()).isFalse();

        var page = seriesProgressReadRepository.findStartedCandidatesByUserId(
                lucas.getId(), SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED, PageRequest.of(0, 10));
        assertThat(page.getContent()).extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .containsExactlyInAnyOrder("1399", "1396", "1400", "1401", "1402");
        assertThat(page.getTotalElements()).isEqualTo(5L);

        var byId = seriesProgressReadRepository.findProgressByUserIdAndSeriesTmdbIds(
                lucas.getId(), List.of("1401", "1402"));
        assertThat(byId).extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .containsExactly("1401", "1402");
        assertThat(byId).allSatisfy(row -> assertThat(row.getWatchedEpisodeCount()).isEqualTo(1L));

        var totals = seriesProgressReadRepository.findStartedGlobalTotalsByUserId(lucas.getId());

        assertThat(totals.getWatchedEpisodeCount()).isEqualTo(5L);
        assertThat(totals.getWatchedRuntimeMinutes()).isEqualTo(130L);
    }

    @Test
    @DisplayName("[findProgressByUserIdAndSeriesTmdbIds] Should Include Unwatched Series And Season-Only References")
    void shouldIncludeUnwatchedSeriesAndSeasonOnlyReferences() {
        saveSeason("1399", 1);
        Content watchedEpisode = saveEpisode("1399", 1, 1, 40);
        Content specialEpisode = saveEpisode("1399", 0, 99, 999);
        saveContent("1396", ContentType.SERIES);
        saveEntry(watchedEpisode, 1, LocalDate.of(2024, 1, 1), LocalDateTime.of(2024, 1, 1, 10, 0));
        saveEntry(watchedEpisode, 2, LocalDate.of(2024, 2, 1), LocalDateTime.of(2024, 2, 1, 10, 0));
        saveEntry(specialEpisode, 1, LocalDate.of(2024, 3, 1), LocalDateTime.of(2024, 3, 1, 10, 0));
        saveMetadata("1399", 2, 80, LocalDate.of(2024, 2, 1));
        saveMetadata("1396", 3, 120, LocalDate.of(2024, 2, 1));
        entityManager.clear();

        List<SeriesProgressReadRepository.SeriesProgressCandidate> rows =
                seriesProgressReadRepository.findProgressByUserIdAndSeriesTmdbIds(
                        lucas.getId(), List.of("1399", "1396"));

        assertThat(rows).extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .containsExactly("1396", "1399");
        var unwatched = rows.stream()
                .filter(row -> row.getSeriesTmdbId().equals("1396"))
                .findFirst()
                .orElseThrow();
        assertThat(unwatched.getWatchedEpisodeCount()).isZero();
        assertThat(unwatched.getMaxSeasonNumber()).isNull();
        assertThat(unwatched.getRemainingEpisodeCount()).isEqualTo(3L);
        assertThat(unwatched.getRemainingRuntimeMinutes()).isEqualTo(120L);

        var seasonOnly = rows.stream()
                .filter(row -> row.getSeriesTmdbId().equals("1399"))
                .findFirst()
                .orElseThrow();
        assertThat(seasonOnly.getWatchedEpisodeCount()).isEqualTo(1L);
        assertThat(seasonOnly.getMaxSeasonNumber()).isEqualTo(1);
        assertThat(seasonOnly.getRemainingEpisodeCount()).isEqualTo(1L);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"3,3", "25,25", "105,100", "105,101"})
    void findsTheSameSingleCandidateIndependentlyOfTheFirstPage(int volume, int position) {
        LocalDate watched = LocalDate.of(2024, 3, 2);
        saveEntry(saveEpisode("198200001", 2, 1, 42), 1, watched, watched.atTime(12, 0));
        saveEntry(saveEpisode("198200001", 1, 1, 42), 1, watched.minusDays(1), watched.minusDays(1).atTime(12, 0));
        saveMetadata("198200001", 5, 210, LocalDate.of(2002, 1, 2));
        for (int i = 1; i < volume; i++) {
            String id = Integer.toString(198200001 + i);
            LocalDate date = watched.plusDays(i < position ? i : -i);
            saveEntry(saveEpisode(id, 1, 1, 42), 1, date, date.atTime(12, 0));
            saveMetadata(id, 3, 126, LocalDate.of(2001, 1, 3));
        }
        entityManager.clear();

        var page = seriesProgressReadRepository.findStartedCandidatesByUserId(lucas.getId(),
                SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED, PageRequest.of(0, 100));
        assertThat(page.getTotalElements()).isEqualTo(volume);
        assertThat(page.getContent()).hasSize(Math.min(100, volume));
        if (position <= 100) {
            assertThat(page.getContent().get(position - 1).getSeriesTmdbId()).isEqualTo("198200001");
        } else {
            assertThat(page.getContent()).extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                    .doesNotContain("198200001");
            var second = seriesProgressReadRepository.findStartedCandidatesByUserId(lucas.getId(),
                    SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED, PageRequest.of(1, 100));
            assertThat(second.getContent().getFirst().getSeriesTmdbId()).isEqualTo("198200001");
        }
        var result = seriesProgressReadRepository.findProgressByUserIdAndSeriesTmdbIds(lucas.getId(), List.of("198200001"));
        assertThat(result).singleElement().satisfies(row -> {
            assertThat(row.getWatchedEpisodeCount()).isEqualTo(2L);
            assertThat(row.getRemainingEpisodeCount()).isEqualTo(3L);
            assertThat(row.getLastWatchedDate()).isEqualTo(watched);
            assertThat(row.getLastWatchedSeasonNumber()).isEqualTo(2);
        });
        assertThat(seriesProgressReadRepository.findProgressByUserIdAndSeriesTmdbIds(marina.getId(), List.of("198200001")))
                .singleElement().satisfies(row -> assertThat(row.getWatchedEpisodeCount()).isZero());
    }

    @Test
    void shouldPlanOneMaterializedLastWatchPerSeries() {
        var repositoryMethod = java.util.Arrays.stream(SeriesProgressReadRepository.class.getMethods())
                .filter(method -> method.getName().equals("findCandidateRowsByUserIdAndSort"))
                .findFirst().orElseThrow();
        String sql = repositoryMethod.getAnnotation(org.springframework.data.jpa.repository.Query.class).value()
                .replace(":userId", "'" + lucas.getId() + "'::uuid")
                .replace(":sort", "'LAST_WATCHED'")
                .replace(":direction", "'DESC'")
                .replace(":includeCompletedOrDropped", "true")
                .replace(":afterCompletionSortOrder", "NULL")
                .replace(":afterDate", "NULL")
                .replace(":afterCreatedAt", "NULL")
                .replace(":afterSeriesTmdbId", "NULL");

        String plan = jdbcTemplate.queryForObject("EXPLAIN (FORMAT JSON) " + sql, String.class);

        assertThat(plan).contains("CTE last_watched_ranked", "\"Node Type\": \"Unique\"")
                .doesNotContain("\"Node Type\": \"WindowAgg\"");
    }


    @Test
    void shouldKeepLastWatchTimestampAndUuidTieBreakForBothConsumers() {
        LocalDate watched = LocalDate.of(2026, 1, 2);
        LocalDateTime created = watched.atTime(12, 0);
        saveEntry(saveEpisode("93001", 1, 1, 20), 1, watched, created.minusHours(1));
        DiaryEntry first = saveEntry(saveEpisode("93001", 1, 2, 20), 1, watched, created);
        DiaryEntry second = saveEntry(saveEpisode("93001", 2, 1, 20), 1, watched, created);
        saveEntry(saveEpisode("93001", 0, 1, 20), 1, watched.plusDays(1), created.plusDays(1));
        DiaryEntry winner = first.getId().toString().compareTo(second.getId().toString()) > 0 ? first : second;
        var sort = SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED;
        var pageable = PageRequest.of(0, 6);

        for (var page : List.of(seriesProgressReadRepository.findStartedCandidatesByUserId(lucas.getId(), sort, pageable),
                seriesProgressReadRepository.findCandidatesByUserId(lucas.getId(), sort, pageable))) {
            assertThat(page.getContent()).singleElement().satisfies(row -> {
                assertThat(row.getLastWatchedDate()).isEqualTo(watched);
                assertThat(row.getLastWatchedSeasonNumber()).isEqualTo(winner.getContent().getSeasonNumber());
                assertThat(row.getLastWatchedEpisodeNumber()).isEqualTo(winner.getContent().getEpisodeNumber());
                assertThat(row.getWatchedEpisodeCount()).isEqualTo(3L);
            });
        }
    }

    @Test
    @DisplayName("[findHomeCandidateSliceAfterByUserId] Should Not Skip Candidates - When A Prior Candidate Becomes Completed Between Windows")
    void shouldNotSkipHomeCandidateWhenPriorCandidateBecomesCompletedBetweenWindows() {
        saveProgressSeries("93001", 1, 2, 80, LocalDate.of(2024, 1, 1));
        saveProgressSeries("93002", 1, 2, 80, LocalDate.of(2024, 1, 1));
        saveProgressSeries("93003", 1, 2, 80, LocalDate.of(2024, 1, 1));
        saveCompletion(saveContent("93001", ContentType.SERIES), "93001");
        entityManager.clear();

        var first = seriesProgressReadRepository.findHomeCandidateSliceAfterByUserId(
                lucas.getId(), null, null, null, null, PageRequest.of(0, 1));

        assertThat(first.getContent()).singleElement().satisfies(row -> {
            assertThat(row.getSeriesTmdbId()).isEqualTo("93001");
            assertThat(row.getLastWatchedDate()).isEqualTo(LocalDate.of(2024, 1, 1));
            assertThat(row.getLastWatchedCreatedAt()).isNotNull();
        });
        assertThat(first.hasNext()).isTrue();

        saveMetadata("93001", 1, 40, LocalDate.of(2024, 1, 1));
        entityManager.clear();

        SeriesProgressReadRepository.SeriesProgressCandidate cursor = first.getContent().getFirst();
        var next = seriesProgressReadRepository.findHomeCandidateSliceAfterByUserId(
                lucas.getId(), cursor.getCompletionSortOrder(), cursor.getLastWatchedDate(), cursor.getLastWatchedCreatedAt(),
                cursor.getSeriesTmdbId(), PageRequest.of(0, 1));

        assertThat(next.getContent()).extracting(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .containsExactly("93002");
    }

    @Test
    @DisplayName("[findHomeCandidateSliceAfterByUserId] Should Keep Completion Group Order - When A Complete Candidate Has A Newer Watch Date")
    void shouldKeepHomeCompletionGroupOrderWhenNextGroupHasNewerWatchDate() {
        saveProgressSeries("93004", 1, 2, 80, LocalDate.of(2024, 1, 1));
        saveProgressSeries("93005", 1, 1, 40, LocalDate.of(2024, 2, 1));
        entityManager.clear();

        var first = seriesProgressReadRepository.findHomeCandidateSliceAfterByUserId(
                lucas.getId(), null, null, null, null, PageRequest.of(0, 1));
        assertThat(first.getContent()).singleElement().satisfies(row -> {
            assertThat(row.getSeriesTmdbId()).isEqualTo("93004");
            assertThat(row.getCompletionSortOrder()).isZero();
        });

        SeriesProgressReadRepository.SeriesProgressCandidate cursor = first.getContent().getFirst();
        var next = seriesProgressReadRepository.findHomeCandidateSliceAfterByUserId(
                lucas.getId(), cursor.getCompletionSortOrder(), cursor.getLastWatchedDate(),
                cursor.getLastWatchedCreatedAt(), cursor.getSeriesTmdbId(), PageRequest.of(0, 1));

        assertThat(next.getContent()).singleElement().satisfies(row -> {
            assertThat(row.getSeriesTmdbId()).isEqualTo("93005");
            assertThat(row.getCompletionSortOrder()).isEqualTo(1);
        });
    }

    @Test
    void shouldPreservePageOrderAndTotalFor115StartedSeries() {
        LocalDate date = LocalDate.of(2026, 1, 2);
        for (int id = 93001; id <= 93115; id++) {
            saveProgressSeries(Integer.toString(id), 1, 4, 80, date);
        }
        var sort = SeriesProgressReadRepository.SeriesProgressSort.REMAINING_EPISODES;
        var global = seriesProgressReadRepository.findStartedCandidatesByUserId(
                lucas.getId(), sort, org.springframework.data.domain.Pageable.unpaged());
        assertThat(global.getTotalElements()).isEqualTo(115);
        assertThat(global.stream().map(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId))
                .containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(93001, 93115)
                        .mapToObj(Integer::toString).toList());

        for (int pageIndex : List.of(0, 9, 19, 20)) {
            var page = seriesProgressReadRepository.findStartedCandidatesByUserId(
                    lucas.getId(), sort, PageRequest.of(pageIndex, 6));
            assertThat(page.getTotalElements()).isEqualTo(115);
            assertThat(page.getTotalPages()).isEqualTo(20);
            assertThat(page.stream().map(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId))
                    .containsExactlyElementsOf(global.stream().skip(pageIndex * 6L).limit(6)
                            .map(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId).toList());
        }
    }


    private Content saveEpisode(String seriesTmdbId, int seasonNumber, int episodeNumber, Integer runtimeMinutes) {
        return contentRepository.saveAndFlush(Content.builder()
                .seriesTmdbId(seriesTmdbId)
                .seasonNumber(seasonNumber)
                .episodeNumber(episodeNumber)
                .runtimeMinutes(runtimeMinutes)
                .type(ContentType.EPISODE)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build());
    }

    private Content saveSeason(String seriesTmdbId, int seasonNumber) {
        return contentRepository.saveAndFlush(Content.builder()
                .seriesTmdbId(seriesTmdbId)
                .seasonNumber(seasonNumber)
                .type(ContentType.SEASON)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build());
    }

    private Content saveContent(String tmdbId, ContentType type) {
        return contentRepository.saveAndFlush(Content.builder()
                .tmdbId(tmdbId)
                .type(type)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build());
    }

    private DiaryEntry saveEntry(Content content, int watchNumber, LocalDate watchedDate, LocalDateTime createdAt) {
        return saveEntry(lucas, content, watchNumber, watchedDate, createdAt);
    }

    private DiaryEntry saveEntry(User user, Content content, int watchNumber, LocalDate watchedDate, LocalDateTime createdAt) {
        return diaryEntryRepository.saveAndFlush(DiaryEntry.builder()
                .user(user)
                .content(content)
                .watchNumber(watchNumber)
                .watchedDate(watchedDate)
                .createdAt(createdAt)
                .updatedAt(createdAt)
                .build());
    }

    private void saveProgressSeries(String seriesTmdbId, int watchedEpisode, int releasedEpisodes,
            Integer totalRuntime, LocalDate lastRelease) {
        Content episode = saveEpisode(seriesTmdbId, 1, watchedEpisode, 40);
        saveEntry(episode, 1, LocalDate.of(2024, 1, 1), LocalDateTime.of(2024, 1, 1, 10, 0));
        saveMetadata(seriesTmdbId, releasedEpisodes, totalRuntime, lastRelease);
    }

    private void saveMetadata(String seriesTmdbId, int releasedEpisodes, Integer totalRuntime, LocalDate lastRelease) {
        metadataRepository.saveAndFlush(SeriesProgressMetadata.builder()
                .seriesTmdbId(seriesTmdbId)
                .regularReleasedEpisodeCount(releasedEpisodes)
                .totalKnownRuntime(totalRuntime)
                .knownRuntimeEpisodeCount(totalRuntime == null ? 0 : releasedEpisodes)
                .lastReleasedEpisodeDate(lastRelease)
                .refreshedAt(LocalDateTime.of(2024, 6, 1, 10, 0))
                .build());
    }

    private void saveCompletion(Content series, String seriesTmdbId) {
        Instant validUntil = Instant.now().plusSeconds(3600);
        completenessRepository.saveAndFlush(CalendarScheduleCompleteness.builder()
                .groupType(CalendarScheduleCompleteness.GroupType.SERIES)
                .seriesTmdbId(seriesTmdbId)
                .region(lucas.getPreferredRegion())
                .language(lucas.getPreferredLanguage())
                .expectedEpisodeCount(1)
                .complete(true)
                .lastCheckedAt(LocalDateTime.now())
                .scopeVersion(1L)
                .build());
        historyStateRepository.saveAndFlush(UserSeriesHistoryState.builder()
                .id(new UserSeriesHistoryState.Key(lucas.getId(), seriesTmdbId))
                .historyRevision(1L).computedRevision(1L).scheduleVersion(1L)
                .validUntil(validUntil).build());
        projectionRepository.saveAndFlush(DiaryCompletionProjection.builder()
                .userId(lucas.getId()).contentId(series.getId()).contentType(ContentType.SERIES)
                .watchNumber(1).orderedAt(Instant.parse("2024-01-01T12:00:00Z"))
                .historyRevision(1L).scheduleVersion(1L).validUntil(validUntil).build());
    }

    private User buildUser(String username, String email) {
        return User.builder()
                .username(username)
                .name(username)
                .email(email)
                .password("hashed_password")
                .profilePicture("https://example.com/photo.png")
                .isProfilePublic(true)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
    }
}
