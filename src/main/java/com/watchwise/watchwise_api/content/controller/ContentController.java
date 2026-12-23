package com.watchwise.watchwise_api.content.controller;

import com.watchwise.watchwise_api.common.http.PrivateReadCache;
import com.watchwise.watchwise_api.common.security.RequestThrottler;
import com.watchwise.watchwise_api.content.dto.ContentDetailsDTO;
import com.watchwise.watchwise_api.content.dto.ContentPageDTO;
import com.watchwise.watchwise_api.content.dto.ContentRefCreationDTO;
import com.watchwise.watchwise_api.content.dto.ContentRefDTO;
import com.watchwise.watchwise_api.content.dto.ContentStatsResponseDTO;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.service.ContentCoordinate;
import com.watchwise.watchwise_api.content.service.ContentDetailsService;
import com.watchwise.watchwise_api.content.service.ContentPageService;
import com.watchwise.watchwise_api.content.service.ContentService;
import com.watchwise.watchwise_api.content.service.ContentStatsService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/contents")
@RequiredArgsConstructor
public class ContentController {

    private final ContentService contentService;
    private final ContentStatsService contentStatsService;
    private final ContentDetailsService contentDetailsService;
    private final ContentPageService contentPageService;
    private final RequestThrottler requestThrottler;

    @Value("${app.rate-limit.content-reference.max-requests}")
    private int contentReferenceMaxRequests;
    @Value("${app.rate-limit.content-reference.window-minutes}")
    private long contentReferenceWindowMinutes;

    @PostMapping("/reference")
    public ResponseEntity<ContentRefDTO> getOrCreateReference(@Valid @RequestBody ContentRefCreationDTO contentRefCreationDTO) {
        requestThrottler.checkAllowed(contentReferenceKey(), contentReferenceMaxRequests, Duration.ofMinutes(contentReferenceWindowMinutes));

        ContentRefDTO contentRefDTO = contentService.getOrCreateReference(contentRefCreationDTO);
        return ResponseEntity.ok(contentRefDTO);
    }

    @GetMapping("/{contentId}/stats")
    public ResponseEntity<ContentStatsResponseDTO> getStats(@PathVariable UUID contentId) {
        return ResponseEntity.ok(contentStatsService.getStats(contentId));
    }

    @GetMapping("/stats")
    public ResponseEntity<List<ContentStatsResponseDTO>> getStatsBatch(@RequestParam List<UUID> ids) {
        return ResponseEntity.ok(contentStatsService.getStatsBatch(ids));
    }

    @GetMapping("/{contentId}/details")
    @PrivateReadCache
    public ResponseEntity<ContentDetailsDTO> getDetails(
            @PathVariable UUID contentId,
            @RequestParam(required = false) UUID posterUserId) {
        return ResponseEntity.ok(contentDetailsService.getDetails(contentId, getCurrentUserId(), posterUserId));
    }

    @GetMapping("/{contentId}/page")
    public ResponseEntity<ContentPageDTO> getPage(@PathVariable UUID contentId) {
        return ResponseEntity.ok(contentPageService.getPage(contentId, getCurrentUserId()));
    }

    @GetMapping("/by-tmdb/movie/{tmdbId}/page")
    public ResponseEntity<ContentPageDTO> getMoviePage(@PathVariable String tmdbId) {
        return ResponseEntity.ok(contentPageService.getPageByTmdb(
                new ContentCoordinate(ContentType.MOVIE, tmdbId, null, null, null), getCurrentUserId()));
    }

    @GetMapping("/by-tmdb/series/{tmdbId}/page")
    public ResponseEntity<ContentPageDTO> getSeriesPage(@PathVariable String tmdbId) {
        return ResponseEntity.ok(contentPageService.getPageByTmdb(
                new ContentCoordinate(ContentType.SERIES, tmdbId, null, null, null), getCurrentUserId()));
    }

    @GetMapping("/by-tmdb/series/{tmdbId}/seasons/{seasonNumber}/page")
    public ResponseEntity<ContentPageDTO> getSeasonPage(@PathVariable String tmdbId, @PathVariable int seasonNumber) {
        return ResponseEntity.ok(contentPageService.getPageByTmdb(
                new ContentCoordinate(ContentType.SEASON, null, tmdbId, seasonNumber, null), getCurrentUserId()));
    }

    @GetMapping("/by-tmdb/series/{tmdbId}/seasons/{seasonNumber}/episodes/{episodeNumber}/page")
    public ResponseEntity<ContentPageDTO> getEpisodePage(
            @PathVariable String tmdbId, @PathVariable int seasonNumber, @PathVariable int episodeNumber) {
        return ResponseEntity.ok(contentPageService.getPageByTmdb(
                new ContentCoordinate(ContentType.EPISODE, null, tmdbId, seasonNumber, episodeNumber), getCurrentUserId()));
    }

    @GetMapping("/details")
    public ResponseEntity<List<ContentDetailsDTO>> getDetailsBatch(
            @RequestParam List<UUID> ids,
            @RequestParam(required = false) UUID posterUserId) {
        return ResponseEntity.ok(contentDetailsService.getDetailsBatch(ids, getCurrentUserId(), posterUserId));
    }

    private String contentReferenceKey() {
        return "content-reference|" + getCurrentUserId();
    }

    private UUID getCurrentUserId() {
        return (UUID) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }
}
