package com.watchwise.watchwise_api.summary.dto;

import com.watchwise.watchwise_api.common.dto.GenreCountDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryEntryResponseDTO;
import com.watchwise.watchwise_api.user.dto.UserPreviewDTO;

import java.util.ArrayList;
import java.util.List;

public record SummaryResponseDTO(
        WatchTimeDTO watchTime,
        ProfileHighlightsDTO highlights,
        List<GenreCountDTO> genreCounts,
        RatingsSummaryDTO ratingsSummary,
        List<RatingCountDTO> ratingsDistribution,
        List<ProfileDiaryPreviewDTO> recentEpisodes,
        List<ProfileDiaryPreviewDTO> recentReviews,
        List<RecentActivityItemDTO> recentActivity,
        List<ProfileTop5EntryDTO> top5,
        EpisodeRatingsSummaryDTO episodeRatings,
        String heroBackdropPath) {

    public SummaryResponseDTO(WatchTimeDTO watchTime, ProfileHighlightsDTO highlights, List<GenreCountDTO> genreCounts,
            RatingsSummaryDTO ratingsSummary, List<RatingCountDTO> ratingsDistribution,
            List<ProfileDiaryPreviewDTO> recentEpisodes, List<ProfileDiaryPreviewDTO> recentReviews,
            List<RecentActivityItemDTO> recentActivity, List<ProfileTop5EntryDTO> top5,
            EpisodeRatingsSummaryDTO episodeRatings) {
        this(watchTime, highlights, genreCounts, ratingsSummary, ratingsDistribution, recentEpisodes,
                recentReviews, recentActivity, top5, episodeRatings, null);
    }

    public SummaryResponseDTO(
            WatchTimeDTO watchTime,
            ProfileHighlightsDTO highlights,
            List<GenreCountDTO> genreCounts,
            RatingsSummaryDTO ratingsSummary,
            List<RatingCountDTO> ratingsDistribution,
            List<ProfileDiaryPreviewDTO> recentEpisodes,
            List<ProfileDiaryPreviewDTO> recentReviews,
            List<RecentActivityItemDTO> recentActivity,
            List<ProfileTop5EntryDTO> top5) {
        this(watchTime, highlights, genreCounts, ratingsSummary, ratingsDistribution,
                recentEpisodes, recentReviews, recentActivity, top5, null);
    }

    public SummaryResponseDTO(
            WatchTimeDTO watchTime,
            ProfileHighlightsDTO highlights,
            List<GenreCountDTO> genreCounts,
            RatingsSummaryDTO ratingsSummary,
            List<RatingCountDTO> ratingsDistribution,
            List<ProfileDiaryPreviewDTO> recentEpisodes,
            List<ProfileDiaryPreviewDTO> recentReviews,
            List<RecentActivityItemDTO> recentActivity) {
        this(watchTime, highlights, genreCounts, ratingsSummary, ratingsDistribution,
                recentEpisodes, recentReviews, recentActivity, List.of(), null);
    }

    public SummaryResponseDTO(
            WatchTimeDTO watchTime,
            List<GenreCountDTO> genreCounts,
            List<RatingCountDTO> ratingsDistribution,
            List<?> recentEpisodes,
            List<?> recentReviews,
            List<RecentActivityItemDTO> recentActivity) {
        this(watchTime, null, genreCounts, null, ratingsDistribution,
                toPreviews(recentEpisodes), toPreviews(recentReviews), recentActivity, List.of(), null);
    }

    private static List<ProfileDiaryPreviewDTO> toPreviews(List<?> entries) {
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        List<ProfileDiaryPreviewDTO> previews = new ArrayList<>(entries.size());
        for (Object entry : entries) {
            if (entry instanceof ProfileDiaryPreviewDTO preview) {
                previews.add(preview);
            } else if (entry instanceof DiaryEntryResponseDTO diaryEntry) {
                previews.add(new ProfileDiaryPreviewDTO(
                        diaryEntry.id(), ProfileDiaryPreviewSource.DIARY_ENTRY, diaryEntry.content(),
                        diaryEntry.score(), diaryEntry.watchedDate(), diaryEntry.watchedDate(),
                        diaryEntry.watchNumber(), diaryEntry.customPosterUrl(),
                        diaryEntry.watchedWith() == null ? List.<UserPreviewDTO>of() : diaryEntry.watchedWith(),
                        null,
                        diaryEntry.likesCount() == null ? 0 : diaryEntry.likesCount(),
                        Boolean.TRUE.equals(diaryEntry.likedByMe())));
            } else {
                throw new IllegalArgumentException("Unsupported profile diary preview type: "
                        + entry.getClass().getName());
            }
        }
        return List.copyOf(previews);
    }
}
