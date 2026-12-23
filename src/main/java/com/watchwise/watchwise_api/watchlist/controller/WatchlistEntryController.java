package com.watchwise.watchwise_api.watchlist.controller;

import com.watchwise.watchwise_api.common.security.RequestThrottler;
import com.watchwise.watchwise_api.content.entity.MovieOrSeriesType;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistEntryCreationDTO;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistEntryReorderDTO;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistEntryResponseDTO;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistPageResponseDTO;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistSort;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistStatus;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistViewResponseDTO;
import com.watchwise.watchwise_api.watchlist.service.WatchlistEntryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.UUID;

@RestController
@RequestMapping("/users")
@RequiredArgsConstructor
public class WatchlistEntryController {

    private final WatchlistEntryService watchlistEntryService;
    private final RequestThrottler requestThrottler;

    @Value("${app.rate-limit.watchlist-action.max-requests}")
    private int watchlistActionMaxRequests;
    @Value("${app.rate-limit.watchlist-action.window-minutes}")
    private long watchlistActionWindowMinutes;

    @GetMapping("/{userId}/watchlist")
    public ResponseEntity<WatchlistPageResponseDTO> getWatchlist(
            @PathVariable UUID userId,
            @RequestParam(required = false) MovieOrSeriesType type,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        WatchlistPageResponseDTO entries = watchlistEntryService.getWatchlist(
                getCurrentUserId(), userId, type == null ? null : type.toContentType(), page, size);
        return ResponseEntity.ok(entries);
    }

    @GetMapping("/{userId}/watchlist/view")
    public ResponseEntity<WatchlistViewResponseDTO> getWatchlistView(
            @PathVariable UUID userId,
            @RequestParam(required = false) MovieOrSeriesType type,
            @RequestParam(required = false) String genre,
            @RequestParam(required = false) WatchlistStatus status,
            @RequestParam(required = false) WatchlistSort sort,
            @RequestParam(required = false) String direction,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(defaultValue = "false") boolean includeGenreOptions
    ) {
        WatchlistViewResponseDTO view = watchlistEntryService.getWatchlistView(
                getCurrentUserId(), userId, type == null ? null : type.toContentType(), genre, status, sort,
                direction, page, size, includeGenreOptions);
        return ResponseEntity.ok(view);
    }

    @PostMapping("/me/watchlist/{type}")
    public ResponseEntity<WatchlistEntryResponseDTO> insertEntry(
            @PathVariable MovieOrSeriesType type,
            @Valid @RequestBody WatchlistEntryCreationDTO watchlistEntryCreationDTO
    ) {
        requestThrottler.checkAllowed(watchlistActionKey(), watchlistActionMaxRequests, Duration.ofMinutes(watchlistActionWindowMinutes));

        WatchlistEntryResponseDTO created = watchlistEntryService.insertEntry(getCurrentUserId(), type.toContentType(), watchlistEntryCreationDTO);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PatchMapping("/me/watchlist/{type}/{watchlistEntryId}")
    public ResponseEntity<WatchlistEntryResponseDTO> moveEntry(
            @PathVariable MovieOrSeriesType type,
            @PathVariable UUID watchlistEntryId,
            @Valid @RequestBody WatchlistEntryReorderDTO watchlistEntryReorderDTO
    ) {
        WatchlistEntryResponseDTO moved = watchlistEntryService.moveEntry(getCurrentUserId(), type.toContentType(), watchlistEntryId, watchlistEntryReorderDTO);
        return ResponseEntity.ok(moved);
    }

    @DeleteMapping("/me/watchlist/{type}/{watchlistEntryId}")
    public ResponseEntity<Void> removeEntry(
            @PathVariable MovieOrSeriesType type,
            @PathVariable UUID watchlistEntryId
    ) {
        watchlistEntryService.removeEntry(getCurrentUserId(), type.toContentType(), watchlistEntryId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/me/watchlist/{type}/by-tmdb/{tmdbId}")
    public ResponseEntity<Void> removeEntryByTmdbId(@PathVariable MovieOrSeriesType type, @PathVariable String tmdbId) {
        watchlistEntryService.removeEntryByTmdbId(getCurrentUserId(), type.toContentType(), tmdbId);
        return ResponseEntity.noContent().build();
    }

    private String watchlistActionKey() {
        return "watchlist-action|" + getCurrentUserId();
    }

    private UUID getCurrentUserId() {
        return (UUID) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }
}
