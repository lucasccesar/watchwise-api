package com.watchwise.watchwise_api.diaryentry.service;

import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.diaryentry.dto.ContentReviewResponseDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryReviewFilter;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryEntryBulkCreationDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryDaySummaryDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryEntryCreationDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryEntryCreationResultDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryEntryResponseDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryEntryUpdateDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiarySeriesOptionDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryTimelineResponseItemDTO;
import com.watchwise.watchwise_api.diaryentry.dto.SeriesInProgressPageResponseDTO;
import com.watchwise.watchwise_api.diaryentry.dto.SeriesInProgressResponseDTO;
import com.watchwise.watchwise_api.diaryentry.repository.ContentReviewSort;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntrySort;
import com.watchwise.watchwise_api.seriesprogress.repository.SeriesProgressReadRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface DiaryEntryService {

    Page<DiaryEntryResponseDTO> getDiaryEntries(
            UUID viewerId, UUID userId, Integer year, Integer pageNumber, Integer pageSize, ContentType type,
            LocalDate dateFrom, LocalDate dateTo, Boolean hasReview, String seriesTmdbId, Integer score,
            Integer scoreFrom, Integer scoreTo, DiaryEntrySort sortBy, boolean theaterOnly);

    Page<DiaryTimelineResponseItemDTO> getDiaryTimeline(
            UUID viewerId, UUID userId, Integer year, Integer pageNumber, Integer pageSize, ContentType type,
            LocalDate dateFrom, LocalDate dateTo, Boolean hasReview, String seriesTmdbId, Integer score,
            Integer scoreFrom, Integer scoreTo, DiaryEntrySort sortBy, boolean theaterOnly);

    Page<DiaryEntryResponseDTO> getDiaryEntries(UUID viewerId, UUID userId, Integer year, Integer pageNumber, Integer pageSize,
            ContentType type, LocalDate dateFrom, LocalDate dateTo, Boolean hasReview, String seriesTmdbId, Integer score);

    Page<DiaryTimelineResponseItemDTO> getDiaryTimeline(
            UUID viewerId, UUID userId, Integer year, Integer pageNumber, Integer pageSize,
            ContentType type, LocalDate dateFrom, LocalDate dateTo, Boolean hasReview, String seriesTmdbId,
            Integer score, Integer scoreFrom, Integer scoreTo, DiaryEntrySort sortBy);

    default Page<DiaryEntryResponseDTO> getDiaryEntries(UUID viewerId, UUID userId, Integer year, Integer pageNumber,
            Integer pageSize, ContentType type, LocalDate dateFrom, LocalDate dateTo, Boolean hasReview,
            String seriesTmdbId, Integer score, Integer scoreFrom, Integer scoreTo, DiaryEntrySort sortBy) {
        return getDiaryEntries(viewerId, userId, year, pageNumber, pageSize, type, dateFrom, dateTo, hasReview,
                seriesTmdbId, score);
    }

    DiaryEntryResponseDTO getDiaryEntry(UUID viewerId, UUID diaryEntryId);

    List<DiaryEntryResponseDTO> getDiaryEntriesByIds(UUID viewerId, UUID userId, List<UUID> entryIds);

    List<DiaryDaySummaryDTO> getDiaryDailySummary(
            UUID viewerId, UUID userId, ContentType type, LocalDate dateFrom, LocalDate dateTo,
            Boolean hasReview, String seriesTmdbId, Integer score, Integer scoreFrom, Integer scoreTo);

    default Page<DiaryEntryResponseDTO> getDiaryEntries(UUID viewerId, UUID userId, Integer year, Integer pageNumber, Integer pageSize,
            ContentType type, LocalDate dateFrom, LocalDate dateTo, Boolean hasReview) {
        return getDiaryEntries(viewerId, userId, year, pageNumber, pageSize, type, dateFrom, dateTo, hasReview, null, null);
    }

    List<DiarySeriesOptionDTO> getDiarySeriesOptions(UUID viewerId, UUID userId);

    List<SeriesInProgressResponseDTO> getHomeNextEpisodeCandidates(
            UUID viewerId, UUID userId, int limit);

    Page<SeriesInProgressResponseDTO> getSeriesInProgress(UUID viewerId, UUID userId, Integer pageNumber, Integer pageSize);

    SeriesInProgressPageResponseDTO getSeriesInProgress(
            UUID viewerId,
            UUID userId,
            Integer pageNumber,
            Integer pageSize,
            SeriesProgressReadRepository.SeriesProgressSort sortBy,
            Sort.Direction direction);

    Page<ContentReviewResponseDTO> getReviewsForContent(UUID viewerId, UUID contentId, Integer pageNumber, Integer pageSize);

    Page<ContentReviewResponseDTO> getReviewsForContent(
            UUID viewerId, UUID contentId, ContentReviewSort sort, Integer pageNumber, Integer pageSize);

    Page<ContentReviewResponseDTO> getUserReviews(
            UUID viewerId, UUID userId, Integer pageNumber, Integer pageSize);

    Page<ContentReviewResponseDTO> getUserReviews(
            UUID viewerId, UUID userId, Integer pageNumber, Integer pageSize, DiaryReviewFilter filter);

    DiaryEntryCreationResultDTO createDiaryEntry(UUID userId, DiaryEntryCreationDTO diaryEntryCreationDTO);

    void assertDiaryCreationReplayAllowed(UUID userId, DiaryEntryCreationDTO request);

    List<DiaryEntryResponseDTO> createDiaryEntriesInBulk(UUID userId, DiaryEntryBulkCreationDTO diaryEntryBulkCreationDTO);

    DiaryEntryCreationResultDTO createDiaryEntriesInBulk(
            UUID userId, DiaryEntryBulkCreationDTO diaryEntryBulkCreationDTO, String idempotencyKey);

    DiaryEntryResponseDTO updateDiaryEntry(UUID userId, UUID diaryEntryId, DiaryEntryUpdateDTO diaryEntryUpdateDTO);

    void deleteDiaryEntry(UUID userId, UUID diaryEntryId);

    void deleteAllDiaryEntriesForSeries(UUID userId, String seriesTmdbId);

    void deleteDiaryEntriesForSeason(UUID userId, String seriesTmdbId, int seasonNumber);

    void deleteDiaryEntries(UUID userId, List<UUID> ids);

}
