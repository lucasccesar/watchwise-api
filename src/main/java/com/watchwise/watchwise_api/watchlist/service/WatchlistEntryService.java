package com.watchwise.watchwise_api.watchlist.service;

import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistEntryCreationDTO;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistEntryReorderDTO;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistEntryResponseDTO;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistPageResponseDTO;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistSort;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistStatus;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistViewResponseDTO;
import com.watchwise.watchwise_api.watchlist.service.ImportedWatchlistItem;
import com.watchwise.watchwise_api.watchlist.service.ImportedWatchlistWriteResult;

import java.util.List;

import java.util.UUID;

public interface WatchlistEntryService {

    WatchlistPageResponseDTO getWatchlist(UUID viewerId, UUID userId, ContentType type, Integer pageNumber, Integer pageSize);

    default WatchlistViewResponseDTO getWatchlistView(
            UUID viewerId,
            UUID userId,
            ContentType type,
            String genre,
            WatchlistStatus status,
            WatchlistSort sort,
            String direction,
            Integer pageNumber,
            Integer pageSize) {
        return getWatchlistView(viewerId, userId, type, genre, status, sort, direction, pageNumber, pageSize, false);
    }

    WatchlistViewResponseDTO getWatchlistView(
            UUID viewerId,
            UUID userId,
            ContentType type,
            String genre,
            WatchlistStatus status,
            WatchlistSort sort,
            String direction,
            Integer pageNumber,
            Integer pageSize,
            boolean includeGenreOptions);

    WatchlistEntryResponseDTO insertEntry(UUID userId, ContentType type, WatchlistEntryCreationDTO watchlistEntryCreationDTO);

    List<ImportedWatchlistWriteResult> appendImportedEntries(UUID userId, List<ImportedWatchlistItem> items);

    void removeEntry(UUID userId, ContentType type, UUID watchlistEntryId);

    void removeEntryByTmdbId(UUID userId, ContentType type, String tmdbId);

    void removeEntryIfPresent(UUID userId, ContentType type, UUID contentId);

    WatchlistEntryResponseDTO moveEntry(UUID userId, ContentType type, UUID watchlistEntryId, WatchlistEntryReorderDTO watchlistEntryReorderDTO);

}
