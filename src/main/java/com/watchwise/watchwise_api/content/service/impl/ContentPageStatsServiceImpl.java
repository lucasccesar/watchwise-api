package com.watchwise.watchwise_api.content.service.impl;

import com.watchwise.watchwise_api.content.dto.ContentPageStatsDTO;
import com.watchwise.watchwise_api.content.dto.ContentStatsResponseDTO;
import com.watchwise.watchwise_api.content.dto.RatingDistributionDTO;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.content.service.ContentPageStatsService;
import com.watchwise.watchwise_api.content.service.ContentStatsService;
import com.watchwise.watchwise_api.contentrating.repository.ContentRatingRepository;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ContentPageStatsServiceImpl implements ContentPageStatsService {

    private static final int MIN_SCORE = 1;
    private static final int MAX_SCORE = 10;

    private final ContentStatsService contentStatsService;
    private final DiaryEntryRepository diaryEntryRepository;
    private final ContentRepository contentRepository;
    private final ContentRatingRepository ratingRepository;

    @Override
    public ContentPageStatsDTO getStats(UUID contentId) {
        ContentType contentType = contentRepository.findById(contentId)
                .map(content -> content.getType())
                .orElse(null);
        return getStats(contentId, contentType);
    }

    @Override
    public ContentPageStatsDTO getStats(UUID contentId, ContentType contentType) {
        return resolveStats(contentId, contentType, null).pageStats();
    }

    @Override
    public Resolution resolveStats(UUID contentId, ContentType contentType, Collection<UUID> contentIds) {
        List<UUID> requestedIds = contentIds == null
                ? List.of()
                : contentIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (contentId != null && !requestedIds.contains(contentId)) {
            requestedIds = new ArrayList<>(requestedIds);
            requestedIds.add(contentId);
        }
        List<ContentStatsResponseDTO> batch = requestedIds.isEmpty()
                ? List.of() : contentStatsService.getCommunityStatsBatch(requestedIds);
        if (batch == null) {
            batch = contentStatsService.getStatsBatch(requestedIds);
        }
        Map<UUID, ContentStatsResponseDTO> statsByContentId = new LinkedHashMap<>();
        if (batch != null) {
            batch.stream()
                    .filter(java.util.Objects::nonNull)
                    .filter(stats -> stats.contentId() != null)
                    .forEach(stats -> statsByContentId.putIfAbsent(stats.contentId(), stats));
        }
        if (contentId == null) {
            List<RatingDistributionDTO> zeros = java.util.stream.IntStream.rangeClosed(MIN_SCORE, MAX_SCORE)
                    .mapToObj(score -> new RatingDistributionDTO(score, 0)).toList();
            return new Resolution(new ContentPageStatsDTO(null, null, 0, zeros, 0, 0),
                    Map.copyOf(statsByContentId));
        }
        ContentStatsResponseDTO existingStats = statsByContentId.get(contentId);
        if (existingStats == null) {
            existingStats = contentStatsService.getCommunityStats(contentId);
        }
        if (existingStats == null) {
            existingStats = contentStatsService.getStats(contentId);
        }
        boolean opinionContent = contentType == ContentType.SERIES || contentType == ContentType.SEASON;
        long[] countsByScore = new long[MAX_SCORE + 1];
        if (opinionContent) {
            for (ContentRatingRepository.PublicRatingDistribution row : ratingRepository.findPublicDistribution(contentId)) {
                Integer score = row.getScore();
                if (score != null && score >= MIN_SCORE && score <= MAX_SCORE) {
                    countsByScore[score] += row.getCount();
                }
            }
        } else {
            for (DiaryEntryRepository.PublicScoreDistribution row :
                    diaryEntryRepository.findPublicScoreDistributionByContentId(contentId)) {
                Integer score = row.getScore();
                if (score != null && score >= MIN_SCORE && score <= MAX_SCORE) {
                    countsByScore[score] += row.getCount();
                }
            }
        }

        List<RatingDistributionDTO> distribution = new ArrayList<>(MAX_SCORE);
        long ratingsCount = 0;
        for (int score = MIN_SCORE; score <= MAX_SCORE; score++) {
            long count = countsByScore[score];
            ratingsCount += count;
            distribution.add(new RatingDistributionDTO(score, count));
        }

        ContentPageStatsDTO pageStats = new ContentPageStatsDTO(
                existingStats.contentId(),
                existingStats.averageScore(),
                ratingsCount,
                distribution,
                existingStats.playsCount(),
                existingStats.commentsCount(),
                null);
        return new Resolution(pageStats, Map.copyOf(statsByContentId));
    }
}
