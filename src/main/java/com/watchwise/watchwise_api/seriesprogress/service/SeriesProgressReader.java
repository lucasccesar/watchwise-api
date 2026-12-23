package com.watchwise.watchwise_api.seriesprogress.service;

import com.watchwise.watchwise_api.content.dto.SeasonSummaryDTO;
import com.watchwise.watchwise_api.seriesprogress.dto.IndividualSeriesProgressDTO;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface SeriesProgressReader {

    Optional<IndividualSeriesProgressDTO> readStartedSeries(UUID viewerId, String seriesTmdbId);

    Optional<IndividualSeriesProgressDTO> readStartedSeriesForPage(
            UUID viewerId, String seriesTmdbId, List<SeasonSummaryDTO> seasons);

    SeriesProgressReadResult readForSeriesIds(
            UUID viewerId, Collection<String> seriesTmdbIds);

    SeriesProgressReadResult readForListScreen(
            UUID viewerId, Collection<String> seriesTmdbIds, Set<String> cardSeriesIds);
}
