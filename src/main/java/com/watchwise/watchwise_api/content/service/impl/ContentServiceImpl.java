package com.watchwise.watchwise_api.content.service.impl;

import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.exception.ConflictException;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.common.exception.TmdbUnavailableException;
import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbGenre;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbProductionCountry;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvFullDetails;
import com.watchwise.watchwise_api.common.transaction.NewTransactionExecutor;
import com.watchwise.watchwise_api.content.dto.ContentRefCreationDTO;
import com.watchwise.watchwise_api.content.dto.ContentRefDTO;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.mapper.ContentMapper;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.content.service.ContentService;
import com.watchwise.watchwise_api.content.service.PreparedContentReference;
import io.micrometer.common.util.StringUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ContentServiceImpl implements ContentService {

    private final ContentMapper contentMapper;
    private final ContentRepository contentRepository;
    private final NewTransactionExecutor newTransactionExecutor;
    private final TmdbClient tmdbClient;
    private final ObjectMapper objectMapper;

    @Override
    public ContentRefDTO getOrCreateReference(ContentRefCreationDTO contentRefCreationDTO) {
        return getOrCreateReference(contentRefCreationDTO, false);
    }

    @Override
    public ContentRefDTO getOrCreateReference(ContentRefCreationDTO contentRefCreationDTO, boolean trustedRuntimeMinutes) {
        return persistPreparedReference(prepareReference(contentRefCreationDTO, trustedRuntimeMinutes), trustedRuntimeMinutes);
    }

    @Override
    public PreparedContentReference prepareReference(ContentRefCreationDTO contentRefCreationDTO, boolean trustedRuntimeMinutes) {
        ContentRefCreationDTO normalized = normalize(contentRefCreationDTO);
        validate(normalized, trustedRuntimeMinutes);

        Optional<Content> existing = findExisting(normalized);
        if (existing.isPresent()) {
            ContentRefCreationDTO enriched = backfillMissingTmdbMetadata(normalized, existing.get());
            return new PreparedContentReference(enriched, null);
        }

        ResolvedContentReference resolved = resolveNewContentMetadata(normalized, trustedRuntimeMinutes);
        return new PreparedContentReference(resolved.content(), resolved.parentSeries());
    }

    @Override
    public ContentRefDTO persistPreparedReference(PreparedContentReference prepared, boolean trustedRuntimeMinutes) {
        ContentRefCreationDTO enriched = normalize(prepared.content());
        validate(new ContentRefCreationDTO(enriched.tmdbId(), enriched.type(), enriched.seriesTmdbId(),
                enriched.seasonNumber(), enriched.episodeNumber(), enriched.isSeasonFinale(), enriched.isSeriesFinale()), false);
        if (prepared.parentSeries() != null) {
            ensureSeriesReference(prepared.parentSeries());
        }
        Optional<Content> existing = findExisting(enriched);
        if (existing.isPresent()) {
            return contentMapper.contentToContentRefDto(reconcileExisting(existing.get(), enriched, trustedRuntimeMinutes));
        }

        try {
            Content saved = newTransactionExecutor.runInNewTransaction(() -> {
                if (enriched.type() == ContentType.SEASON && Boolean.TRUE.equals(enriched.isSeriesFinale())) {
                    clearPreviousSeriesFinale(enriched.seriesTmdbId(), enriched.seasonNumber());
                }
                if (enriched.type() == ContentType.EPISODE && Boolean.TRUE.equals(enriched.isSeasonFinale())) {
                    clearPreviousSeasonFinale(enriched.seriesTmdbId(), enriched.seasonNumber(), enriched.episodeNumber());
                }

                Content content = contentMapper.contentRefCreationDtoToContent(enriched);
                LocalDateTime now = LocalDateTime.now();
                content.setCreatedAt(now);
                content.setUpdatedAt(now);
                return contentRepository.saveAndFlush(content);
            });
            return contentMapper.contentToContentRefDto(saved);
        } catch (DataIntegrityViolationException e) {
            return contentMapper.contentToContentRefDto(resolveConcurrentCreation(enriched, e, trustedRuntimeMinutes));
        }
    }

    @Override
    public ContentRefDTO getOrCreateReferenceFromVerifiedImport(ContentRefCreationDTO contentRefCreationDTO) {
        ContentRefCreationDTO normalized = normalize(contentRefCreationDTO);
        if (normalized.runtimeMinutes() != null || normalized.genres() != null || normalized.releaseYear() != null
                || normalized.countries() != null) {
            throw new BadRequestException("Verified import references cannot provide content metadata");
        }
        validate(normalized, false);
        Optional<Content> existing = findExisting(normalized);
        if (existing.isPresent()) return contentMapper.contentToContentRefDto(existing.get());

        contentRepository.insertReferenceIfAbsent(normalized.type().name(), normalized.tmdbId(),
                normalized.seriesTmdbId(), normalized.seasonNumber(), normalized.episodeNumber(),
                normalized.isSeasonFinale(), normalized.isSeriesFinale());
        return findExisting(normalized).map(contentMapper::contentToContentRefDto)
                .orElseThrow(() -> new IllegalStateException("Verified import content reference was not persisted"));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, Content> getOrCreateWholeTitleReferences(ContentType type, Set<String> tmdbIds) {
        if (type != ContentType.MOVIE && type != ContentType.SERIES) {
            throw new BadRequestException("type must be MOVIE or SERIES");
        }
        if (tmdbIds.isEmpty()) {
            return Map.of();
        }
        Map<String, Content> contents = contentRepository.findByTypeAndTmdbIdIn(type, tmdbIds).stream()
                .collect(Collectors.toMap(Content::getTmdbId, Function.identity()));
        List<ContentRefCreationDTO> missing = tmdbIds.stream()
                .filter(id -> !contents.containsKey(id))
                .map(id -> new ContentRefCreationDTO(id, type, null, null, null, null, null))
                .map(reference -> resolveNewContentMetadata(reference, false).content())
                .toList();
        if (!missing.isEmpty()) {
            contentRepository.insertWholeTitleReferencesIfAbsent(type.name(), objectMapper.writeValueAsString(missing));
            Set<String> insertedIds = missing.stream().map(ContentRefCreationDTO::tmdbId).collect(Collectors.toSet());
            contentRepository.findByTypeAndTmdbIdIn(type, insertedIds)
                    .forEach(content -> contents.put(content.getTmdbId(), content));
        }
        return contents;
    }

    @Override
    public void reconcileMoviePageReference(Content content, TmdbMovieFullDetails pageDetails, String language) {
        if (content.getRuntimeMinutes() != null && hasMovieOrSeriesMetadata(content)) {
            return;
        }
        var reference = new ContentRefCreationDTO(content.getTmdbId(), ContentType.MOVIE, null, null, null, null, null);
        String referenceLanguage = TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE;
        // Use the POST's canonical source for shared metadata, regardless of the viewer's language.
        var canonicalDetails = referenceLanguage.equals(language)
                ? Optional.of(pageDetails)
                : tmdbClient.getMovieFullDetails(content.getTmdbId(), referenceLanguage).toOptional();
        var metadata = canonicalDetails.map(details -> withMovieMetadata(reference, details)).orElse(reference);
        if (metadata.runtimeMinutes() == null) {
            // Preserve the page's duration backfill when the canonical response has none.
            metadata = withRuntime(metadata, pageDetails.runtime());
        }
        if (needsMovieMetadata(content, metadata)) {
            reconcileExisting(content, metadata, false, true);
        }
    }

    private boolean needsMovieMetadata(Content content, ContentRefCreationDTO metadata) {
        return (content.getRuntimeMinutes() == null && metadata.runtimeMinutes() != null)
                || ((content.getGenres() == null || content.getGenres().isEmpty()) && metadata.genres() != null
                        && !metadata.genres().isEmpty())
                || (content.getReleaseYear() == null && metadata.releaseYear() != null)
                || ((content.getCountries() == null || content.getCountries().isEmpty()) && metadata.countries() != null
                        && !metadata.countries().isEmpty());
    }

    private ContentRefCreationDTO normalize(ContentRefCreationDTO dto) {
        return new ContentRefCreationDTO(
                trimOrNull(dto.tmdbId()),
                dto.type(),
                trimOrNull(dto.seriesTmdbId()),
                dto.seasonNumber(),
                dto.episodeNumber(),
                dto.isSeasonFinale(),
                dto.isSeriesFinale(),
                dto.runtimeMinutes(),
                normalizeGenres(dto.genres()),
                dto.releaseYear(),
                normalizeCountries(dto.countries())
        );
    }

    private String trimOrNull(String value) {
        return value == null ? null : value.trim();
    }

    private List<String> normalizeGenres(List<String> genres) {
        if (genres == null) {
            return null;
        }
        return genres.stream()
                .map(String::trim)
                .sorted(Comparator.naturalOrder())
                .toList();
    }

    private List<String> normalizeCountries(List<String> countries) {
        if (countries == null) {
            return null;
        }
        return countries.stream()
                .map(country -> country.trim().toUpperCase())
                .sorted(Comparator.naturalOrder())
                .toList();
    }

    private void clearPreviousSeriesFinale(String seriesTmdbId, Integer newSeasonNumber) {
        contentRepository.findBySeriesTmdbIdAndTypeAndIsSeriesFinaleTrue(seriesTmdbId, ContentType.SEASON)
                .filter(previous -> previous.getSeasonNumber() < newSeasonNumber)
                .ifPresent(previous -> {
                    previous.setIsSeriesFinale(false);
                    previous.setUpdatedAt(LocalDateTime.now());
                    contentRepository.saveAndFlush(previous);
                });
    }

    private void clearPreviousSeasonFinale(String seriesTmdbId, Integer seasonNumber, Integer newEpisodeNumber) {
        contentRepository.findBySeriesTmdbIdAndSeasonNumberAndTypeAndIsSeasonFinaleTrue(seriesTmdbId, seasonNumber, ContentType.EPISODE)
                .filter(previous -> previous.getEpisodeNumber() < newEpisodeNumber)
                .ifPresent(previous -> {
                    previous.setIsSeasonFinale(false);
                    if (Boolean.TRUE.equals(previous.getIsSeriesFinale())) {
                        previous.setIsSeriesFinale(false);
                    }
                    previous.setUpdatedAt(LocalDateTime.now());
                    contentRepository.saveAndFlush(previous);
                });
    }

    private Content reconcileExisting(Content existing, ContentRefCreationDTO normalized, boolean trustedRuntimeMinutes) {
        return reconcileExisting(existing, normalized, trustedRuntimeMinutes, false);
    }

    private Content reconcileExisting(
            Content existing, ContentRefCreationDTO normalized, boolean trustedRuntimeMinutes, boolean fillMissingOnly) {
        if (!hasMetadataToReconcile(normalized)) {
            return existing;
        }
        UUID existingId = existing.getId();
        try {
            return newTransactionExecutor.runInNewTransaction(() -> {
                Content fresh = contentRepository.findByIdForUpdate(existingId).orElseThrow();
                if (!fillMissingOnly) {
                    assertNoMetadataMismatch(fresh, normalized, trustedRuntimeMinutes);
                }
                boolean backfillSeasonFinale = fresh.getIsSeasonFinale() == null && Boolean.TRUE.equals(normalized.isSeasonFinale());
                boolean backfillSeriesFinale = fresh.getIsSeriesFinale() == null && Boolean.TRUE.equals(normalized.isSeriesFinale());
                boolean updateRuntimeMinutes = normalized.runtimeMinutes() != null
                        && (fresh.getRuntimeMinutes() == null
                                || (trustedRuntimeMinutes && !normalized.runtimeMinutes().equals(fresh.getRuntimeMinutes())));
                boolean backfillGenres = (fresh.getGenres() == null || fresh.getGenres().isEmpty())
                        && normalized.genres() != null && !normalized.genres().isEmpty();
                boolean backfillReleaseYear = fresh.getReleaseYear() == null && normalized.releaseYear() != null;
                boolean backfillCountries = (fresh.getCountries() == null || fresh.getCountries().isEmpty())
                        && normalized.countries() != null && !normalized.countries().isEmpty();
                if (!backfillSeasonFinale && !backfillSeriesFinale && !updateRuntimeMinutes
                        && !backfillGenres && !backfillReleaseYear && !backfillCountries) {
                    return fresh;
                }
                if (backfillSeasonFinale) {
                    clearPreviousSeasonFinale(normalized.seriesTmdbId(), normalized.seasonNumber(), normalized.episodeNumber());
                    fresh.setIsSeasonFinale(true);
                }
                if (backfillSeriesFinale) {
                    if (fresh.getType() == ContentType.SEASON) {
                        clearPreviousSeriesFinale(normalized.seriesTmdbId(), normalized.seasonNumber());
                    }
                    fresh.setIsSeriesFinale(true);
                }
                if (updateRuntimeMinutes) {
                    fresh.setRuntimeMinutes(normalized.runtimeMinutes());
                }
                if (backfillGenres) {
                    fresh.setGenres(normalized.genres());
                }
                if (backfillReleaseYear) {
                    fresh.setReleaseYear(normalized.releaseYear());
                }
                if (backfillCountries) {
                    fresh.setCountries(normalized.countries());
                }
                fresh.setUpdatedAt(LocalDateTime.now());
                return contentRepository.saveAndFlush(fresh);
            });
        } catch (DataIntegrityViolationException e) {
            return existing;
        }
    }

    private boolean hasMetadataToReconcile(ContentRefCreationDTO normalized) {
        return normalized.isSeasonFinale() != null
                || normalized.isSeriesFinale() != null
                || normalized.runtimeMinutes() != null
                || (normalized.genres() != null && !normalized.genres().isEmpty())
                || normalized.releaseYear() != null
                || (normalized.countries() != null && !normalized.countries().isEmpty());
    }

    private void assertNoMetadataMismatch(Content existing, ContentRefCreationDTO normalized, boolean trustedRuntimeMinutes) {
        if (normalized.isSeasonFinale() != null && existing.getIsSeasonFinale() != null
                && !normalized.isSeasonFinale().equals(existing.getIsSeasonFinale())) {
            throw new ConflictException("This content is already registered with a different isSeasonFinale value");
        }
        if (normalized.isSeriesFinale() != null && existing.getIsSeriesFinale() != null
                && !normalized.isSeriesFinale().equals(existing.getIsSeriesFinale())) {
            throw new ConflictException("This content is already registered with a different isSeriesFinale value");
        }
        if (!trustedRuntimeMinutes && normalized.runtimeMinutes() != null && existing.getRuntimeMinutes() != null
                && !normalized.runtimeMinutes().equals(existing.getRuntimeMinutes())) {
            throw new ConflictException("This content is already registered with a different runtimeMinutes value");
        }
        if (normalized.genres() != null && !normalized.genres().isEmpty()
                && existing.getGenres() != null && !existing.getGenres().isEmpty()
                && !normalized.genres().equals(existing.getGenres())) {
            throw new ConflictException("This content is already registered with a different genres value");
        }
        if (normalized.releaseYear() != null && existing.getReleaseYear() != null
                && !normalized.releaseYear().equals(existing.getReleaseYear())) {
            throw new ConflictException("This content is already registered with a different releaseYear value");
        }
        if (normalized.countries() != null && !normalized.countries().isEmpty()
                && existing.getCountries() != null && !existing.getCountries().isEmpty()
                && !normalized.countries().equals(existing.getCountries())) {
            throw new ConflictException("This content is already registered with a different countries value");
        }
    }

    private Content resolveConcurrentCreation(ContentRefCreationDTO dto, DataIntegrityViolationException e, boolean trustedRuntimeMinutes) {
        Optional<Content> existing = findExisting(dto);
        if (existing.isPresent()) {
            return reconcileExisting(existing.get(), dto, trustedRuntimeMinutes);
        }

        String constraintName = extractConstraintName(e);
        if ("uq_contents_season_finale".equals(constraintName)) {
            throw new ConflictException("Another episode is already marked as this season's finale");
        }
        if ("uq_contents_series_finale".equals(constraintName)) {
            throw new ConflictException("Another season is already marked as this series' finale");
        }
        throw e;
    }

    private String extractConstraintName(DataIntegrityViolationException e) {
        Throwable cause = e.getCause();
        if (cause instanceof org.hibernate.exception.ConstraintViolationException cve) {
            return cve.getConstraintName();
        }
        return null;
    }

    private ResolvedContentReference resolveNewContentMetadata(ContentRefCreationDTO dto, boolean trustedRuntimeMinutes) {
        return switch (dto.type()) {
            case MOVIE -> new ResolvedContentReference(withMovieMetadata(dto,
                    requireFound(tmdbClient.getMovieFullDetails(dto.tmdbId(), TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE), "movie")), null);
            case SERIES -> new ResolvedContentReference(withSeriesMetadata(dto,
                    requireFound(tmdbClient.getTvFullDetails(dto.tmdbId(), TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE), "series")), null);
            case SEASON -> {
                TmdbTvFullDetails series = requireFound(
                        tmdbClient.getTvFullDetails(dto.seriesTmdbId(), TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE), "series");
                yield new ResolvedContentReference(dto, parentSeriesReference(dto.seriesTmdbId(), series));
            }
            case EPISODE -> {
                TmdbTvFullDetails series = requireFound(
                        tmdbClient.getTvFullDetails(dto.seriesTmdbId(), TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE), "series");
                ContentRefCreationDTO parentSeries = parentSeriesReference(dto.seriesTmdbId(), series);
                if (trustedRuntimeMinutes) {
                    yield new ResolvedContentReference(dto, parentSeries);
                }
                TmdbEpisodeFullDetails episode = requireFound(tmdbClient.getEpisodeFullDetails(
                        dto.seriesTmdbId(), dto.seasonNumber(), dto.episodeNumber(), TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE), "episode");
                yield new ResolvedContentReference(withRuntime(dto, episode.runtime()), parentSeries);
            }
        };
    }

    private ContentRefCreationDTO parentSeriesReference(String seriesTmdbId, TmdbTvFullDetails details) {
        ContentRefCreationDTO seriesReference = new ContentRefCreationDTO(
                seriesTmdbId, ContentType.SERIES, null, null, null, null, null);
        return withSeriesMetadata(seriesReference, details);
    }

    private void ensureSeriesReference(ContentRefCreationDTO seriesReference) {
        Optional<Content> existing = contentRepository.findByTmdbIdAndType(seriesReference.tmdbId(), ContentType.SERIES);
        if (existing.isPresent()) {
            reconcileMissingSeriesMetadata(existing.get(), seriesReference);
            return;
        }

        try {
            newTransactionExecutor.runInNewTransaction(() -> {
                Content series = contentMapper.contentRefCreationDtoToContent(seriesReference);
                LocalDateTime now = LocalDateTime.now();
                series.setCreatedAt(now);
                series.setUpdatedAt(now);
                return contentRepository.saveAndFlush(series);
            });
        } catch (DataIntegrityViolationException e) {
            Optional<Content> concurrent = contentRepository.findByTmdbIdAndType(seriesReference.tmdbId(), ContentType.SERIES);
            if (concurrent.isEmpty()) {
                throw e;
            }
            reconcileMissingSeriesMetadata(concurrent.get(), seriesReference);
        }
    }

    private void reconcileMissingSeriesMetadata(Content existing, ContentRefCreationDTO seriesReference) {
        try {
            newTransactionExecutor.runInNewTransaction(() -> {
                Content current = contentRepository.findByIdForUpdate(existing.getId()).orElseThrow();
                boolean backfillRuntime = current.getRuntimeMinutes() == null && seriesReference.runtimeMinutes() != null;
                boolean backfillGenres = (current.getGenres() == null || current.getGenres().isEmpty())
                        && seriesReference.genres() != null && !seriesReference.genres().isEmpty();
                boolean backfillReleaseYear = current.getReleaseYear() == null && seriesReference.releaseYear() != null;
                boolean backfillCountries = (current.getCountries() == null || current.getCountries().isEmpty())
                        && seriesReference.countries() != null && !seriesReference.countries().isEmpty();
                if (!backfillRuntime && !backfillGenres && !backfillReleaseYear && !backfillCountries) {
                    return current;
                }
                if (backfillRuntime) {
                    current.setRuntimeMinutes(seriesReference.runtimeMinutes());
                }
                if (backfillGenres) {
                    current.setGenres(seriesReference.genres());
                }
                if (backfillReleaseYear) {
                    current.setReleaseYear(seriesReference.releaseYear());
                }
                if (backfillCountries) {
                    current.setCountries(seriesReference.countries());
                }
                current.setUpdatedAt(LocalDateTime.now());
                return contentRepository.saveAndFlush(current);
            });
        } catch (DataIntegrityViolationException ignored) {
        }
    }

    private record ResolvedContentReference(ContentRefCreationDTO content, ContentRefCreationDTO parentSeries) {
    }

    private ContentRefCreationDTO backfillMissingTmdbMetadata(ContentRefCreationDTO dto, Content existing) {
        return switch (dto.type()) {
            case MOVIE -> hasMovieOrSeriesMetadata(existing) && existing.getRuntimeMinutes() != null
                    ? dto
                    : tmdbClient.getMovieFullDetails(dto.tmdbId(), TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE).toOptional()
                            .map(details -> withMovieMetadata(dto, details)).orElse(dto);
            case SERIES -> hasMovieOrSeriesMetadata(existing)
                    ? dto
                    : tmdbClient.getTvFullDetails(dto.tmdbId(), TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE).toOptional()
                            .map(details -> withSeriesMetadata(dto, details)).orElse(dto);
            case EPISODE -> existing.getRuntimeMinutes() != null
                    ? dto
                    : tmdbClient.getEpisodeFullDetails(dto.seriesTmdbId(), dto.seasonNumber(), dto.episodeNumber(), TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE)
                            .toOptional().map(details -> withRuntime(dto, details.runtime())).orElse(dto);
            case SEASON -> dto;
        };
    }

    private boolean hasMovieOrSeriesMetadata(Content content) {
        return content.getGenres() != null && !content.getGenres().isEmpty()
                && content.getReleaseYear() != null
                && content.getCountries() != null && !content.getCountries().isEmpty();
    }

    private ContentRefCreationDTO withMovieMetadata(ContentRefCreationDTO dto, TmdbMovieFullDetails details) {
        return new ContentRefCreationDTO(
                dto.tmdbId(), dto.type(), dto.seriesTmdbId(), dto.seasonNumber(), dto.episodeNumber(),
                dto.isSeasonFinale(), dto.isSeriesFinale(), details.runtime(),
                normalizeGenres(genreNames(details.genres())), releaseYearFromDate(details.releaseDate()),
                normalizeCountries(countryCodes(details.productionCountries())));
    }

    private ContentRefCreationDTO withSeriesMetadata(ContentRefCreationDTO dto, TmdbTvFullDetails details) {
        return new ContentRefCreationDTO(
                dto.tmdbId(), dto.type(), dto.seriesTmdbId(), dto.seasonNumber(), dto.episodeNumber(),
                dto.isSeasonFinale(), dto.isSeriesFinale(), dto.runtimeMinutes(),
                normalizeGenres(genreNames(details.genres())), releaseYearFromDate(details.firstAirDate()),
                normalizeCountries(countryCodes(details.productionCountries())));
    }

    private ContentRefCreationDTO withRuntime(ContentRefCreationDTO dto, Integer runtimeMinutes) {
        if (runtimeMinutes == null) {
            return dto;
        }
        return new ContentRefCreationDTO(
                dto.tmdbId(), dto.type(), dto.seriesTmdbId(), dto.seasonNumber(), dto.episodeNumber(),
                dto.isSeasonFinale(), dto.isSeriesFinale(), runtimeMinutes, dto.genres(), dto.releaseYear(), dto.countries());
    }

    private List<String> genreNames(List<TmdbGenre> genres) {
        if (genres == null || genres.isEmpty()) {
            return null;
        }
        return genres.stream().map(TmdbGenre::name).toList();
    }

    private List<String> countryCodes(List<TmdbProductionCountry> countries) {
        if (countries == null || countries.isEmpty()) {
            return null;
        }
        return countries.stream().map(TmdbProductionCountry::isoCode).toList();
    }

    private Integer releaseYearFromDate(String date) {
        if (date == null || date.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(date).getYear();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private <T> T requireFound(TmdbLookupResult<T> result, String subject) {
        if (result.isNotFound()) {
            throw new NotFoundException("No " + subject + " found on TMDB for the given id");
        }
        if (result.isUnavailable()) {
            throw new TmdbUnavailableException("TMDB is currently unavailable");
        }
        return result.toOptional().orElseThrow();
    }

    private Optional<Content> findExisting(ContentRefCreationDTO dto) {
        if (dto.type() == ContentType.MOVIE || dto.type() == ContentType.SERIES) {
            return contentRepository.findByTmdbIdAndType(dto.tmdbId(), dto.type());
        }
        return contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType(
                dto.seriesTmdbId(), dto.seasonNumber(), dto.episodeNumber(), dto.type());
    }

    private void validate(ContentRefCreationDTO dto, boolean trustedRuntimeMinutes) {
        if (dto.type() == null) {
            throw new BadRequestException("Type must be provided");
        }

        switch (dto.type()) {
            case MOVIE, SERIES -> {
                if (StringUtils.isEmpty(dto.tmdbId())) {
                    throw new BadRequestException("tmdbId must be provided when type is MOVIE or SERIES");
                }
                if (dto.seriesTmdbId() != null || dto.seasonNumber() != null || dto.episodeNumber() != null) {
                    throw new BadRequestException("seriesTmdbId, seasonNumber and episodeNumber must not be provided when type is MOVIE or SERIES");
                }
                if (dto.isSeasonFinale() != null || dto.isSeriesFinale() != null) {
                    throw new BadRequestException("isSeasonFinale and isSeriesFinale must not be provided when type is MOVIE or SERIES");
                }
                if (dto.runtimeMinutes() != null) {
                    throw new BadRequestException("runtimeMinutes must not be provided when type is MOVIE or SERIES, it is derived from TMDB");
                }
                if (dto.genres() != null) {
                    throw new BadRequestException("genres must not be provided when type is MOVIE or SERIES, it is derived from TMDB");
                }
                if (dto.releaseYear() != null) {
                    throw new BadRequestException("releaseYear must not be provided when type is MOVIE or SERIES, it is derived from TMDB");
                }
                if (dto.countries() != null) {
                    throw new BadRequestException("countries must not be provided when type is MOVIE or SERIES, it is derived from TMDB");
                }
            }
            case SEASON -> {
                if (StringUtils.isEmpty(dto.seriesTmdbId()) || dto.seasonNumber() == null) {
                    throw new BadRequestException("seriesTmdbId and seasonNumber must be provided when type is SEASON");
                }
                if (dto.tmdbId() != null || dto.episodeNumber() != null) {
                    throw new BadRequestException("tmdbId and episodeNumber must not be provided when type is SEASON");
                }
                if (dto.isSeasonFinale() != null) {
                    throw new BadRequestException("isSeasonFinale must not be provided when type is SEASON");
                }
                if (dto.runtimeMinutes() != null) {
                    throw new BadRequestException("runtimeMinutes must not be provided when type is SEASON");
                }
                if (dto.genres() != null) {
                    throw new BadRequestException("genres must not be provided when type is SEASON");
                }
                if (dto.releaseYear() != null) {
                    throw new BadRequestException("releaseYear must not be provided when type is SEASON");
                }
                if (dto.countries() != null) {
                    throw new BadRequestException("countries must not be provided when type is SEASON");
                }
            }
            case EPISODE -> {
                if (StringUtils.isEmpty(dto.seriesTmdbId()) || dto.seasonNumber() == null || dto.episodeNumber() == null) {
                    throw new BadRequestException("seriesTmdbId, seasonNumber and episodeNumber must be provided when type is EPISODE");
                }
                if (dto.tmdbId() != null) {
                    throw new BadRequestException("tmdbId must not be provided when type is EPISODE");
                }
                if (dto.genres() != null) {
                    throw new BadRequestException("genres must not be provided when type is EPISODE");
                }
                if (dto.releaseYear() != null) {
                    throw new BadRequestException("releaseYear must not be provided when type is EPISODE");
                }
                if (dto.countries() != null) {
                    throw new BadRequestException("countries must not be provided when type is EPISODE");
                }
                if (!trustedRuntimeMinutes && dto.runtimeMinutes() != null) {
                    throw new BadRequestException("runtimeMinutes must not be provided when type is EPISODE, it is derived from TMDB");
                }
                if (Boolean.TRUE.equals(dto.isSeriesFinale()) && !Boolean.TRUE.equals(dto.isSeasonFinale())) {
                    throw new BadRequestException("isSeriesFinale must not be true when isSeasonFinale is not true, "
                            + "a series finale episode is always its season's finale episode too");
                }
            }
        }
    }

}
