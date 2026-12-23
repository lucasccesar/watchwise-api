package com.watchwise.watchwise_api.content.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record ContentCardViewerStateDTO(
        WatchStatus watchStatus,
        Integer myRating,
        String myReview,
        LocalDate lastWatchedDate,
        Integer lastWatchNumber,
        Boolean watchedInTheater,
        Integer playsCount,
        Boolean inWatchlist,
        Boolean dropped,
        Integer watchedEpisodeCount,
        Integer releasedEpisodeCount,
        Long currentRatingVersion,
        Integer reviewsCount,
        List<UUID> reviewIds,
        UUID watchlistEntryId) {

    public ContentCardViewerStateDTO {
        reviewIds = reviewIds == null ? null : List.copyOf(reviewIds);
    }

    public ContentCardViewerStateDTO(WatchStatus watchStatus, Integer myRating, String myReview,
            LocalDate lastWatchedDate, Integer lastWatchNumber, Boolean watchedInTheater,
            Integer playsCount, Boolean inWatchlist, Boolean dropped,
            Integer watchedEpisodeCount, Integer releasedEpisodeCount,
            Long currentRatingVersion, Integer reviewsCount, List<UUID> reviewIds) {
        this(watchStatus, myRating, myReview, lastWatchedDate, lastWatchNumber, watchedInTheater,
                playsCount, inWatchlist, dropped, watchedEpisodeCount, releasedEpisodeCount,
                currentRatingVersion, reviewsCount, reviewIds, null);
    }

    public ContentCardViewerStateDTO withWatchlistEntryId(UUID entryId) {
        return new ContentCardViewerStateDTO(watchStatus, myRating, myReview, lastWatchedDate, lastWatchNumber,
                watchedInTheater, playsCount, entryId != null, dropped, watchedEpisodeCount, releasedEpisodeCount,
                currentRatingVersion, reviewsCount, reviewIds, entryId);
    }

    public ContentCardViewerStateDTO(WatchStatus watchStatus, Integer myRating,
            LocalDate lastWatchedDate, Integer lastWatchNumber, Boolean watchedInTheater,
            Integer playsCount, Boolean inWatchlist, Boolean dropped,
            Integer watchedEpisodeCount, Integer releasedEpisodeCount,
            Long currentRatingVersion, Integer reviewsCount, List<UUID> reviewIds) {
        this(watchStatus, myRating, null, lastWatchedDate, lastWatchNumber, watchedInTheater,
                playsCount, inWatchlist, dropped, watchedEpisodeCount, releasedEpisodeCount,
                currentRatingVersion, reviewsCount, reviewIds);
    }

    public ContentCardViewerStateDTO(WatchStatus watchStatus, Integer myRating,
            LocalDate lastWatchedDate, Integer lastWatchNumber, Boolean watchedInTheater,
            Integer playsCount, Boolean inWatchlist, Boolean dropped,
            Integer watchedEpisodeCount, Integer releasedEpisodeCount) {
        this(watchStatus, myRating, null, lastWatchedDate, lastWatchNumber, watchedInTheater,
                playsCount, inWatchlist, dropped, watchedEpisodeCount, releasedEpisodeCount,
                null, 0, List.of());
    }
}
