package com.watchwise.watchwise_api.seriesprogress.service.impl;

import com.watchwise.watchwise_api.content.dto.SeasonSummaryDTO;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.diaryentry.dto.SeasonProgressDTO;
import com.watchwise.watchwise_api.diaryentry.dto.SeriesInProgressResponseDTO;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryRepository;
import com.watchwise.watchwise_api.diaryentry.repository.WatchedEpisodeCoordinate;
import com.watchwise.watchwise_api.seriesprogress.dto.IndividualSeriesProgressDTO;
import com.watchwise.watchwise_api.seriesprogress.repository.SeriesProgressReadRepository;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressAssembler;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressMetadataRefreshService;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressPresentationEnricher;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressPresentationEnricher.Enrichment;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressReader;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressReadResult;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SeriesProgressReaderImpl implements SeriesProgressReader {

    private final SeriesProgressReadRepository seriesProgressReadRepository;
    private final DiaryEntryRepository diaryEntryRepository;
    private final SeriesProgressMetadataRefreshService metadataRefreshService;
    private final SeriesProgressAssembler seriesProgressAssembler;
    private final SeriesProgressPresentationEnricher presentationEnricher;
    private final UserRepository userRepository;
    private final Clock clock;

    @Override
    public SeriesProgressReadResult readForSeriesIds(
            UUID viewerId, Collection<String> seriesTmdbIds) {
        return readProgress(viewerId, seriesTmdbIds, ignored -> true, true);
    }

    @Override
    public SeriesProgressReadResult readForListScreen(
            UUID viewerId, Collection<String> seriesTmdbIds, Set<String> cardSeriesIds) {
        Set<String> normalizedCardIds = Set.copyOf(normalizeSeriesIds(cardSeriesIds));
        return readProgress(viewerId, seriesTmdbIds, normalizedCardIds::contains, false);
    }

    private SeriesProgressReadResult readProgress(
            UUID viewerId, Collection<String> seriesTmdbIds, Predicate<String> hasCard, boolean includeBackdrop) {
        List<String> distinctSeriesIds = normalizeSeriesIds(seriesTmdbIds);
        if (distinctSeriesIds.isEmpty()) {
            return SeriesProgressReadResult.empty();
        }

        User viewer = userRepository.findById(viewerId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        List<SeriesProgressReadRepository.SeriesProgressCandidate> rows =
                seriesProgressReadRepository.findProgressByUserIdAndSeriesTmdbIds(viewerId, distinctSeriesIds);
        Map<String, SeriesProgressReadRepository.SeriesProgressCandidate> rowsBySeriesId = rows.stream()
                .collect(Collectors.toMap(
                        SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId,
                        row -> row));
        List<SeriesProgressReadRepository.SeriesProgressCandidate> orderedRows = distinctSeriesIds.stream()
                .map(rowsBySeriesId::get)
                .filter(Objects::nonNull)
                .toList();
        Map<String, SeriesProgressMetadataRefreshService.Snapshot> snapshots =
                metadataRefreshService.getSnapshotsForRead(distinctSeriesIds, LocalDate.now(clock));
        Map<String, Map<Integer, DiaryEntryRepository.SeasonProgress>> watchedProgress =
                loadWatchedProgress(viewerId, distinctSeriesIds);

        Map<String, SeriesInProgressResponseDTO> baseProgress = new LinkedHashMap<>();
        for (SeriesProgressReadRepository.SeriesProgressCandidate row : orderedRows) {
            baseProgress.put(row.getSeriesTmdbId(), seriesProgressAssembler.toDetailedSeriesResponse(
                    row,
                    snapshots.get(row.getSeriesTmdbId()),
                    watchedProgress.getOrDefault(row.getSeriesTmdbId(), Map.of())));
        }

        List<SeriesProgressReadRepository.SeriesProgressCandidate> presentationRows = orderedRows.stream()
                .filter(row -> hasCard.test(row.getSeriesTmdbId()))
                .toList();
        Map<String, Enrichment> presentation = presentationRows.isEmpty() && !includeBackdrop
                ? Map.of()
                : enrichCards(viewer, viewerId, presentationRows, baseProgress,
                        includeBackdrop ? distinctSeriesIds : distinctSeriesIds.stream().filter(hasCard).toList());

        Map<String, SeriesInProgressResponseDTO> result = new LinkedHashMap<>();
        baseProgress.forEach((seriesId, progress) -> {
            Enrichment enrichment = presentation.get(seriesId);
            SeriesInProgressResponseDTO enriched = enrichment == null
                    ? progress
                    : progress.withPresentation(
                            enrichment.seriesTitle(),
                            enrichment.seriesPosterPath(),
                            enrichment.lastWatchedEpisodeTitle(),
                            enrichment.nextEpisode());
            result.put(seriesId, seriesProgressAssembler.splitCompletedSeasonProgress(enriched));
        });
        String firstSeriesId = !includeBackdrop || orderedRows.isEmpty() ? null : orderedRows.getFirst().getSeriesTmdbId();
        Enrichment firstPresentation = firstSeriesId == null ? null : presentation.get(firstSeriesId);
        return new SeriesProgressReadResult(
                result,
                firstPresentation == null ? null : firstPresentation.seriesBackdropPath());
    }

    private Map<String, Enrichment> enrichCards(
            User viewer, UUID viewerId, List<SeriesProgressReadRepository.SeriesProgressCandidate> rows,
            Map<String, SeriesInProgressResponseDTO> baseProgress, List<String> coordinateSeriesIds) {
        Set<WatchedEpisodeCoordinate> watchedCoordinates = diaryEntryRepository
                .findWatchedEpisodeCoordinates(viewerId, coordinateSeriesIds);
        Map<String, List<SeasonProgressDTO>> seasonProgressBySeries = rows.stream()
                .collect(Collectors.toMap(
                        SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId,
                        row -> baseProgress.get(row.getSeriesTmdbId()).seasonProgress(),
                        (first, ignored) -> first,
                        LinkedHashMap::new));
        return presentationEnricher.enrich(
                viewer, rows, seasonProgressBySeries,
                watchedCoordinates == null ? Set.of() : watchedCoordinates, true);
    }

    @Override
    public Optional<IndividualSeriesProgressDTO> readStartedSeries(UUID viewerId, String seriesTmdbId) {
        return readStartedSeries(viewerId, seriesTmdbId,
                () -> metadataRefreshService.getSnapshotsForRead(List.of(seriesTmdbId), LocalDate.now(clock)).get(seriesTmdbId));
    }

    @Override
    public Optional<IndividualSeriesProgressDTO> readStartedSeriesForPage(
            UUID viewerId, String seriesTmdbId, List<SeasonSummaryDTO> seasons) {
        return readStartedSeries(viewerId, seriesTmdbId, () -> {
            var snapshot = metadataRefreshService.getSnapshotWithoutRefresh(seriesTmdbId);
            if (snapshot != null || seasons == null) {
                return snapshot;
            }
            var regular = seasons.stream().filter(season -> season.seasonNumber() != null
                    && season.seasonNumber() > 0).toList();
            if (regular.isEmpty() || regular.stream().anyMatch(season -> season.airedEpisodeCount() == null)) {
                return null;
            }
            var seasonSnapshots = regular.stream().map(season ->
                    new SeriesProgressMetadataRefreshService.SeasonSnapshot(seriesTmdbId, season.seasonNumber(),
                            season.airedEpisodeCount(), null, null, null, null)).toList();
            int released = regular.stream().mapToInt(SeasonSummaryDTO::airedEpisodeCount).sum();
            return new SeriesProgressMetadataRefreshService.Snapshot(
                    new SeriesProgressMetadataRefreshService.SeriesSnapshot(
                            seriesTmdbId, released, null, null, null, null, null), seasonSnapshots);
        });
    }

    private Optional<IndividualSeriesProgressDTO> readStartedSeries(UUID viewerId, String seriesTmdbId,
            java.util.function.Supplier<SeriesProgressMetadataRefreshService.Snapshot> loadSnapshot) {
        List<String> ids = List.of(seriesTmdbId);
        var rows = seriesProgressReadRepository.findProgressByUserIdAndSeriesTmdbIds(viewerId, ids);
        if (rows.isEmpty() || rows.getFirst().getWatchedEpisodeCount() == null
                || rows.getFirst().getWatchedEpisodeCount() == 0) {
            return Optional.empty();
        }

        var snapshot = loadSnapshot.get();
        var watched = loadWatchedProgress(viewerId, ids).getOrDefault(seriesTmdbId, Map.of());
        var progress = seriesProgressAssembler.toDetailedSeriesResponse(rows.getFirst(), snapshot, watched);
        return Optional.of(IndividualSeriesProgressDTO.from(
                seriesProgressAssembler.splitCompletedSeasonProgress(progress)));
    }

    private List<String> normalizeSeriesIds(Collection<String> seriesTmdbIds) {
        if (seriesTmdbIds == null) {
            return List.of();
        }
        return seriesTmdbIds.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(id -> !id.isEmpty())
                .distinct()
                .toList();
    }

    private Map<String, Map<Integer, DiaryEntryRepository.SeasonProgress>> loadWatchedProgress(
            UUID viewerId, List<String> seriesTmdbIds) {
        List<DiaryEntryRepository.SeasonProgress> progress = diaryEntryRepository
                .findWatchedEpisodeProgressByUserIdAndSeriesTmdbIds(viewerId, seriesTmdbIds);
        return progress.stream().collect(Collectors.groupingBy(
                DiaryEntryRepository.SeasonProgress::getSeriesTmdbId,
                LinkedHashMap::new,
                Collectors.toMap(
                        DiaryEntryRepository.SeasonProgress::getSeasonNumber,
                        row -> row,
                        (first, second) -> first,
                        LinkedHashMap::new)));
    }
}
