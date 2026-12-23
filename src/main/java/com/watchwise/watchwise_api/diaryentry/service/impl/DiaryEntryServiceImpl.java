package com.watchwise.watchwise_api.diaryentry.service.impl;

import com.watchwise.watchwise_api.comment.service.impl.CommentPreviewAssembler;
import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.exception.ConflictException;
import com.watchwise.watchwise_api.common.exception.ForbiddenException;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.common.exception.TmdbUnavailableException;
import com.watchwise.watchwise_api.common.idempotency.UserActionExecutor;
import com.watchwise.watchwise_api.common.idempotency.UserActionOperation;
import com.watchwise.watchwise_api.common.pagination.PageRequestFactory;
import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonSummary;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupOrigin;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.transaction.UserContentMutationLock;
import com.watchwise.watchwise_api.content.dto.ContentCardDTO;
import com.watchwise.watchwise_api.content.dto.ContentCardFieldSet;
import com.watchwise.watchwise_api.content.dto.ContentRefCreationDTO;
import com.watchwise.watchwise_api.content.dto.ContentRefDTO;
import com.watchwise.watchwise_api.content.dto.MediaReference;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.mapper.ContentMapper;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.content.service.ContentCardContext;
import com.watchwise.watchwise_api.content.service.ContentCardSpec;
import com.watchwise.watchwise_api.content.service.ContentCoordinate;
import com.watchwise.watchwise_api.content.service.ContentService;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleBatch;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleLookup;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleProvider;
import com.watchwise.watchwise_api.calendar.service.CalendarScheduleSynchronizer;
import com.watchwise.watchwise_api.calendar.service.CalendarSeriesSchedule;
import com.watchwise.watchwise_api.content.service.impl.ContentCardAssembler;
import com.watchwise.watchwise_api.contentposter.service.UserContentPosterService;
import com.watchwise.watchwise_api.contentreview.entity.ContentReview;
import com.watchwise.watchwise_api.contentreview.repository.ContentReviewRepository;
import com.watchwise.watchwise_api.comment.repository.CommentRepository;
import com.watchwise.watchwise_api.like.repository.LikeRepository;
import com.watchwise.watchwise_api.dropped.entity.DroppedEntry;
import com.watchwise.watchwise_api.dropped.repository.DroppedEntryRepository;
import com.watchwise.watchwise_api.diaryentry.dto.ContentReviewResponseDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryReviewFilter;
import com.watchwise.watchwise_api.diaryentry.dto.ContentReviewSource;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryEntryBulkCreationDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryDaySummaryDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryEntryCreationDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryEntryCreationResultDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryEntryResponseDTO;
import com.watchwise.watchwise_api.diaryentry.dto.WatchEventCommand;
import com.watchwise.watchwise_api.diaryentry.dto.WatchMutationResult;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryEntryUpdateDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiarySeriesOptionDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryTimelineCompletionItemDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryTimelineEntryItemDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryTimelineResponseItemDTO;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryViewFilter;
import com.watchwise.watchwise_api.diaryentry.dto.DiaryViewItemDTO;
import com.watchwise.watchwise_api.diaryentry.dto.SeasonProgressDTO;
import com.watchwise.watchwise_api.diaryentry.dto.SeriesInProgressAggregateDTO;
import com.watchwise.watchwise_api.diaryentry.dto.SeriesInProgressPageResponseDTO;
import com.watchwise.watchwise_api.diaryentry.dto.SeriesInProgressResponseDTO;
import com.watchwise.watchwise_api.diaryentry.entity.DiaryEntry;
import com.watchwise.watchwise_api.diaryentry.entity.ImportedWatchAssertion;
import com.watchwise.watchwise_api.diaryentry.entity.WatchCompanion;
import com.watchwise.watchwise_api.diaryentry.mapper.DiaryEntryMapper;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryRepository;
import com.watchwise.watchwise_api.diaryentry.repository.ImportedWatchAssertionRepository;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryReadRepository;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntrySearchCriteria;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntrySort;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryViewRepository;
import com.watchwise.watchwise_api.diaryentry.repository.ContentReviewSort;
import com.watchwise.watchwise_api.diaryentry.repository.WatchCompanionRepository;
import com.watchwise.watchwise_api.diaryentry.repository.WatchedEpisodeCoordinate;
import com.watchwise.watchwise_api.diarycompletion.service.impl.DiaryProjectionInvalidator;
import com.watchwise.watchwise_api.diaryentry.service.DiaryEntryService;
import com.watchwise.watchwise_api.diaryentry.service.DiaryViewService;
import com.watchwise.watchwise_api.diaryentry.service.DiaryWatchCommandService;
import com.watchwise.watchwise_api.diarycompletion.model.CompletedPass;
import com.watchwise.watchwise_api.diarycompletion.model.EpisodeCoordinate;
import com.watchwise.watchwise_api.diarycompletion.model.EpisodeWatch;
import com.watchwise.watchwise_api.diarycompletion.model.VersionedCompletionScope;
import com.watchwise.watchwise_api.diarycompletion.service.CompletionCalculator;
import com.watchwise.watchwise_api.diarycompletion.service.CompletionScopeLoader;
import com.watchwise.watchwise_api.follower.entity.FollowStatus;
import com.watchwise.watchwise_api.follower.repository.FollowerRepository;
import com.watchwise.watchwise_api.follower.service.ViewerFollowStatusReader;
import com.watchwise.watchwise_api.user.dto.ViewerFollowStatus;
import com.watchwise.watchwise_api.like.service.LikeService;
import com.watchwise.watchwise_api.seriesprogress.repository.SeriesProgressReadRepository;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressAssembler;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressMetadataRefreshService;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressPresentationEnricher;
import com.watchwise.watchwise_api.user.dto.UserPreviewDTO;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.mapper.UserMapper;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.userblock.service.UserBlockAccessService;
import com.watchwise.watchwise_api.platformimport.service.ImportLedger;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

@Service
@RequiredArgsConstructor
public class DiaryEntryServiceImpl implements DiaryEntryService {

    private static final String RAW_DIARY_TYPE_ERROR =
            "Raw diary filters only support MOVIE or EPISODE; use /diary/view for derived SERIES and SEASON completions";
    private static final int HOME_NEXT_EPISODES_MAX_LIMIT = 4;
    private static final int HOME_NEXT_EPISODES_BATCH_SIZE = 4;

    private final DiaryEntryRepository diaryEntryRepository;
    private final ContentReviewRepository contentReviewRepository;
    private final CommentRepository commentRepository;
    private final LikeRepository likeRepository;
    private final DiaryEntryReadRepository diaryEntryReadRepository;
    private final UserRepository userRepository;
    private final UserBlockAccessService userBlockAccessService;
    private final ContentRepository contentRepository;
    private final ContentService contentService;
    private final ContentMapper contentMapper;
    private final ContentCardAssembler contentCardAssembler;
    private final UserContentPosterService userContentPosterService;
    private final FollowerRepository followerRepository;
    private final ViewerFollowStatusReader viewerFollowStatusReader;
    private final DiaryEntryMapper diaryEntryMapper;
    private final UserMapper userMapper;
    private final UserContentMutationLock userContentMutationLock;
    private final DroppedEntryRepository droppedEntryRepository;
    private final LikeService likeService;
    private final CommentPreviewAssembler commentPreviewAssembler;
    private final WatchCompanionRepository watchCompanionRepository;
    private final PageRequestFactory pageRequestFactory;
    private final TmdbClient tmdbClient;
    private final SeriesProgressReadRepository seriesProgressReadRepository;
    private final SeriesProgressMetadataRefreshService seriesProgressMetadataRefreshService;
    private final SeriesProgressAssembler seriesProgressAssembler;
    private final SeriesProgressPresentationEnricher seriesProgressPresentationEnricher;
    private final DiaryProjectionInvalidator diaryProjectionInvalidator;
    private final DiaryWatchCommandService diaryWatchCommandService;
    private final DiaryViewService diaryViewService;
    private final UserActionExecutor userActionExecutor;
    private final CompletionScopeLoader completionScopeLoader;
    private final CalendarScheduleProvider calendarScheduleProvider;
    private final CalendarScheduleSynchronizer calendarScheduleSynchronizer;
    private final CompletionCalculator completionCalculator;
    private final ImportedWatchAssertionRepository importedWatchAssertionRepository;
    private final ImportLedger importLedger;
    private final Clock clock;
    @PersistenceContext
    private EntityManager entityManager;

    private final ObjectMapper actionObjectMapper;

    @Override
    public Page<DiaryEntryResponseDTO> getDiaryEntries(UUID viewerId, UUID userId, Integer year, Integer pageNumber, Integer pageSize,
            ContentType type, LocalDate dateFrom, LocalDate dateTo, Boolean hasReview, String seriesTmdbId, Integer score) {
        User target = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));

        assertCanViewDiary(viewerId, userId, target);
        validateRawDiaryType(type);

        String normalizedSeriesTmdbId = seriesTmdbId == null ? null : seriesTmdbId.trim();
        if (seriesTmdbId != null && normalizedSeriesTmdbId.isEmpty()) {
            throw new BadRequestException("seriesTmdbId cannot be blank");
        }
        if (score != null && (score < 1 || score > 10)) {
            throw new BadRequestException("score must be between 1 and 10");
        }

        if (year != null && (dateFrom != null || dateTo != null)) {
            throw new BadRequestException("year cannot be combined with dateFrom/dateTo");
        }

        LocalDate effectiveDateFrom = dateFrom != null ? dateFrom : (year != null ? startOfYear(year) : null);
        LocalDate effectiveDateTo = dateTo != null ? dateTo : (year != null ? endOfYear(year) : null);
        boolean hasExtraFilters = type != null || effectiveDateFrom != null || effectiveDateTo != null
                || hasReview != null || normalizedSeriesTmdbId != null || score != null;

        PageRequest pageRequest = pageRequestFactory.build(pageNumber, pageSize);

        Page<DiaryEntry> entries = hasExtraFilters
                ? diaryEntryRepository.findByUserIdWithFilters(
                        userId, type, effectiveDateFrom, effectiveDateTo, hasReview, normalizedSeriesTmdbId, score, pageRequest)
                : diaryEntryRepository.findByUserIdOrderByCreatedAtDesc(userId, pageRequest);

        return enrichDiaryPage(viewerId, userId, target, entries);
    }

    @Override
    public Page<DiaryEntryResponseDTO> getDiaryEntries(
            UUID viewerId, UUID userId, Integer year, Integer pageNumber, Integer pageSize,
            ContentType type, LocalDate dateFrom, LocalDate dateTo, Boolean hasReview,
            String seriesTmdbId, Integer score, Integer scoreFrom, Integer scoreTo, DiaryEntrySort sortBy) {
        return getDiaryEntries(viewerId, userId, year, pageNumber, pageSize, type, dateFrom, dateTo, hasReview,
                seriesTmdbId, score, scoreFrom, scoreTo, sortBy, false);
    }

    @Override
    public Page<DiaryEntryResponseDTO> getDiaryEntries(
            UUID viewerId, UUID userId, Integer year, Integer pageNumber, Integer pageSize,
            ContentType type, LocalDate dateFrom, LocalDate dateTo, Boolean hasReview,
            String seriesTmdbId, Integer score, Integer scoreFrom, Integer scoreTo, DiaryEntrySort sortBy,
            boolean theaterOnly) {
        DiaryEntrySort effectiveSort = sortBy == null ? DiaryEntrySort.NEWEST : sortBy;
        validateScoreRange(score, scoreFrom, scoreTo);

        User target = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        assertCanViewDiary(viewerId, userId, target);
        validateRawDiaryType(type);

        String normalizedSeriesTmdbId = seriesTmdbId == null ? null : seriesTmdbId.trim();
        if (seriesTmdbId != null && normalizedSeriesTmdbId.isEmpty()) {
            throw new BadRequestException("seriesTmdbId cannot be blank");
        }
        if (year != null && (dateFrom != null || dateTo != null)) {
            throw new BadRequestException("year cannot be combined with dateFrom/dateTo");
        }

        LocalDate effectiveDateFrom = dateFrom != null ? dateFrom : (year != null ? startOfYear(year) : null);
        LocalDate effectiveDateTo = dateTo != null ? dateTo : (year != null ? endOfYear(year) : null);
        PageRequest pageRequest = pageRequestFactory.build(pageNumber, pageSize);
        Page<DiaryEntry> entries = diaryEntryReadRepository.findPage(
                new DiaryEntrySearchCriteria(userId, type, effectiveDateFrom, effectiveDateTo, hasReview,
                        normalizedSeriesTmdbId, score, scoreFrom, scoreTo, theaterOnly),
                effectiveSort, pageRequest);

        return enrichDiaryPage(viewerId, userId, target, entries);
    }

    @Override
    public Page<DiaryTimelineResponseItemDTO> getDiaryTimeline(
            UUID viewerId, UUID userId, Integer year, Integer pageNumber, Integer pageSize,
            ContentType type, LocalDate dateFrom, LocalDate dateTo, Boolean hasReview,
            String seriesTmdbId, Integer score, Integer scoreFrom, Integer scoreTo, DiaryEntrySort sortBy) {
        return getDiaryTimeline(viewerId, userId, year, pageNumber, pageSize, type, dateFrom, dateTo, hasReview,
                seriesTmdbId, score, scoreFrom, scoreTo, sortBy, false);
    }

    @Override
    public Page<DiaryTimelineResponseItemDTO> getDiaryTimeline(
            UUID viewerId, UUID userId, Integer year, Integer pageNumber, Integer pageSize,
            ContentType type, LocalDate dateFrom, LocalDate dateTo, Boolean hasReview,
            String seriesTmdbId, Integer score, Integer scoreFrom, Integer scoreTo, DiaryEntrySort sortBy,
            boolean theaterOnly) {
        DiaryEntrySort effectiveSort = sortBy == null ? DiaryEntrySort.NEWEST : sortBy;
        validateScoreRange(score, scoreFrom, scoreTo);

        User owner = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        assertCanViewDiary(viewerId, userId, owner);

        String normalizedSeriesTmdbId = seriesTmdbId == null ? null : seriesTmdbId.trim();
        if (seriesTmdbId != null && normalizedSeriesTmdbId.isEmpty()) {
            throw new BadRequestException("seriesTmdbId cannot be blank");
        }
        if (year != null && (dateFrom != null || dateTo != null)) {
            throw new BadRequestException("year cannot be combined with dateFrom/dateTo");
        }

        LocalDate effectiveDateFrom = dateFrom != null ? dateFrom : (year != null ? startOfYear(year) : null);
        LocalDate effectiveDateTo = dateTo != null ? dateTo : (year != null ? endOfYear(year) : null);
        Integer effectiveScoreMin = scoreFrom != null ? scoreFrom : score;
        Integer effectiveScoreMax = scoreTo != null ? scoreTo : score;
        DiaryViewFilter filter = new DiaryViewFilter(type, effectiveDateFrom, effectiveDateTo,
                effectiveScoreMin, effectiveScoreMax, hasReview, normalizedSeriesTmdbId,
                null, effectiveSort, theaterOnly);
        Page<DiaryViewRepository.DiaryViewKey> timeline = diaryViewService.getTimelineKeys(
                viewerId, userId, filter, pageNumber, pageSize);
        if (timeline.isEmpty()) {
            return new org.springframework.data.domain.PageImpl<>(
                    List.of(), timeline.getPageable(), timeline.getTotalElements());
        }

        List<UUID> persistedEntryIds = timeline.getContent().stream()
                .filter(key -> "PERSISTED_ENTRY".equals(key.kind()))
                .map(DiaryViewRepository.DiaryViewKey::targetId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<UUID, DiaryEntryResponseDTO> persistedEntriesById = persistedEntryIds.isEmpty()
                ? Map.of()
                : enrichDiaryPage(viewerId, userId, owner,
                        new PageImpl<>(diaryEntryRepository.findByIdInWithContentAndUser(persistedEntryIds).stream()
                                .filter(entry -> userId.equals(entry.getUser().getId()))
                                .toList()))
                        .getContent().stream()
                        .collect(Collectors.toMap(DiaryEntryResponseDTO::id, Function.identity()));

        List<DiaryViewRepository.DiaryViewKey> completionKeys = timeline.getContent().stream()
                .filter(key -> "DERIVED_COMPLETION".equals(key.kind()))
                .toList();
        List<DiaryViewItemDTO> completions = diaryViewService
                .enrichDerivedCompletions(userId, completionKeys).getContent();
        Map<String, DiaryViewItemDTO> completionsByKey = completions.stream()
                .collect(Collectors.toMap(DiaryViewItemDTO::completionKey, Function.identity()));
        Map<ContentCoordinate, ContentCardDTO> cardsByCoordinate = assembleTimelineCompletionCards(
                viewerId, owner, completions);

        List<DiaryTimelineResponseItemDTO> content = new ArrayList<>(timeline.getContent().size());
        for (DiaryViewRepository.DiaryViewKey key : timeline.getContent()) {
            if ("PERSISTED_ENTRY".equals(key.kind())) {
                DiaryEntryResponseDTO entry = persistedEntriesById.get(key.targetId());
                if (entry != null) content.add(new DiaryTimelineEntryItemDTO(entry));
                continue;
            }
            DiaryViewItemDTO completion = completionsByKey.get(timelineCompletionKey(key));
            if (completion == null) continue;
            ContentCoordinate coordinate = contentCoordinate(completion.content());
            ContentCardDTO card = coordinate == null ? null : cardsByCoordinate.get(coordinate);
            ContentCardDTO seriesCard = timelineSeriesCard(completion.content(), card, cardsByCoordinate);
            content.add(new DiaryTimelineCompletionItemDTO(completion, card, seriesCard));
        }
        return new org.springframework.data.domain.PageImpl<>(content, timeline.getPageable(), timeline.getTotalElements());
    }

    private String timelineCompletionKey(DiaryViewRepository.DiaryViewKey key) {
        String contentId = key.contentType() == ContentType.SERIES ? key.tmdbId() : key.seriesTmdbId();
        String base = key.contentType() + ":" + contentId;
        if (key.seasonNumber() != null) base += ":" + key.seasonNumber();
        return base + ":pass:" + key.watchNumber();
    }

    private Map<ContentCoordinate, ContentCardDTO> assembleTimelineCompletionCards(
            UUID viewerId, User owner, List<DiaryViewItemDTO> completions) {
        if (completions.isEmpty()) return Map.of();
        List<ContentCardSpec> specs = new ArrayList<>();
        for (DiaryViewItemDTO completion : completions) {
            ContentCoordinate coordinate = contentCoordinate(completion.content());
            if (coordinate == null) continue;
            specs.add(new ContentCardSpec(coordinate, null, null, null,
                    completion.content().runtimeMinutes()));
            if (completion.content().type() == ContentType.SEASON
                    && completion.content().seriesTmdbId() != null) {
                specs.add(new ContentCardSpec(new ContentCoordinate(ContentType.SERIES,
                        completion.content().seriesTmdbId(), null, null, null), null, null, null, null));
            }
        }
        specs = distinctCardSpecs(specs);
        if (specs.isEmpty()) return Map.of();
        Map<ContentCoordinate, ContentCardDTO> cards = contentCardAssembler.assemble(specs,
                new ContentCardContext(owner.getPreferredLanguage(), owner.getPreferredRegion(), owner.getId(), viewerId),
                cardFields(true, viewerId));
        return cards == null ? Map.of() : cards;
    }

    private ContentCoordinate contentCoordinate(ContentRefDTO content) {
        if (content == null || content.type() == null) return null;
        return new ContentCoordinate(content.type(), content.tmdbId(), content.seriesTmdbId(),
                content.seasonNumber(), content.episodeNumber());
    }

    private ContentCardDTO timelineSeriesCard(ContentRefDTO content, ContentCardDTO card,
            Map<ContentCoordinate, ContentCardDTO> cardsByCoordinate) {
        if (content == null) return null;
        if (content.type() == ContentType.SERIES) return card;
        if (content.seriesTmdbId() == null) return null;
        return cardsByCoordinate.get(new ContentCoordinate(ContentType.SERIES,
                content.seriesTmdbId(), null, null, null));
    }

    private void validateScoreRange(Integer score, Integer scoreFrom, Integer scoreTo) {
        if (score != null && (score < 1 || score > 10)) {
            throw new BadRequestException("score must be between 1 and 10");
        }
        if (scoreFrom != null && (scoreFrom < 1 || scoreFrom > 10)
                || scoreTo != null && (scoreTo < 1 || scoreTo > 10)) {
            throw new BadRequestException("scoreFrom and scoreTo must be between 1 and 10");
        }
        if (score != null && (scoreFrom != null || scoreTo != null)) {
            throw new BadRequestException("score cannot be combined with scoreFrom/scoreTo");
        }
        if (scoreFrom != null && scoreTo != null && scoreFrom > scoreTo) {
            throw new BadRequestException("scoreFrom cannot be greater than scoreTo");
        }
    }

    private void validateRawDiaryType(ContentType type) {
        if (type == ContentType.SERIES || type == ContentType.SEASON) {
            throw new BadRequestException(RAW_DIARY_TYPE_ERROR);
        }
    }

    private Page<DiaryEntryResponseDTO> enrichDiaryPage(
            UUID viewerId, UUID userId, User target, Page<DiaryEntry> entries) {
        List<UUID> entryIds = entries.getContent().stream().map(DiaryEntry::getId).toList();
        Set<UUID> likedEntryIds = likeService.getLikedDiaryEntryIds(viewerId, entryIds);
        Map<UUID, Long> commentCountsByEntryId = Optional.ofNullable(commentPreviewAssembler.countDiaryEntries(entryIds, viewerId))
                .orElseGet(Map::of);
        Map<UUID, List<UserPreviewDTO>> watchedWithByEntryId = loadWatchedWith(entryIds);
        Map<ContentCoordinate, ContentCardDTO> cardsByCoordinate = assembleDiaryCards(viewerId, target, entries.getContent());
        List<DiaryEntry> entriesWithoutCard = entries.getContent().stream()
                .filter(entry -> cardFor(entry.getContent(), cardsByCoordinate) == null)
                .toList();
        Map<UUID, String> fallbackPostersByContentId = loadPostersForOwner(userId, entriesWithoutCard);

        return entries.map(entry -> enrichDiaryEntryResponse(
                entry,
                likedEntryIds.contains(entry.getId()),
                commentCountsByEntryId.getOrDefault(entry.getId(), 0L),
                watchedWithByEntryId.getOrDefault(entry.getId(), List.of()),
                customPosterUrl(entry, cardsByCoordinate, fallbackPostersByContentId),
                cardFor(entry.getContent(), cardsByCoordinate),
                seriesTitleFor(entry.getContent(), cardsByCoordinate),
                seriesPosterPathFor(entry.getContent(), cardsByCoordinate),
                seriesCustomPosterUrlFor(entry.getContent(), cardsByCoordinate)));
    }

    @Override
    public DiaryEntryResponseDTO getDiaryEntry(UUID viewerId, UUID diaryEntryId) {
        DiaryEntry entry = diaryEntryRepository.findByIdWithContentAndUser(diaryEntryId)
                .orElseThrow(() -> new NotFoundException("Diary entry not found"));

        User owner = entry.getUser();
        assertCanViewDiary(viewerId, owner.getId(), owner);

        Set<UUID> likedEntryIds = likeService.getLikedDiaryEntryIds(viewerId, List.of(diaryEntryId));
        long commentsCount = Optional.ofNullable(commentPreviewAssembler.countDiaryEntries(List.of(diaryEntryId), viewerId))
                .orElseGet(Map::of)
                .getOrDefault(diaryEntryId, 0L);
        List<UserPreviewDTO> watchedWith = loadWatchedWith(List.of(diaryEntryId))
                .getOrDefault(diaryEntryId, List.of());
        Map<ContentCoordinate, ContentCardDTO> cardsByCoordinate = assembleDiaryCards(viewerId, owner, List.of(entry));
        ContentCardDTO card = cardFor(entry.getContent(), cardsByCoordinate);
        String customPosterUrl = card == null
                ? loadPostersForOwner(owner.getId(), List.of(entry)).get(entry.getContent().getId())
                : card.customPosterUrl();

        return enrichDiaryEntryResponse(entry, likedEntryIds.contains(diaryEntryId), commentsCount,
                watchedWith, customPosterUrl, card, seriesTitleFor(entry.getContent(), cardsByCoordinate),
                seriesPosterPathFor(entry.getContent(), cardsByCoordinate),
                seriesCustomPosterUrlFor(entry.getContent(), cardsByCoordinate));
    }

    @Override
    @Transactional(readOnly = true)
    public List<DiaryEntryResponseDTO> getDiaryEntriesByIds(UUID viewerId, UUID userId, List<UUID> entryIds) {
        if (entryIds == null || entryIds.isEmpty()) {
            return List.of();
        }
        if (entryIds.size() > 500) {
            throw new BadRequestException("At most 500 diary entry IDs can be requested");
        }

        User target = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        assertCanViewDiary(viewerId, userId, target);

        List<UUID> uniqueIds = entryIds.stream().filter(Objects::nonNull).distinct().toList();
        if (uniqueIds.isEmpty()) {
            return List.of();
        }
        Map<UUID, Integer> requestedOrder = IntStream.range(0, uniqueIds.size()).boxed()
                .collect(Collectors.toMap(uniqueIds::get, index -> index));
        List<DiaryEntry> entries = diaryEntryRepository.findByIdInWithContentAndUser(uniqueIds).stream()
                .filter(entry -> userId.equals(entry.getUser().getId()))
                .sorted(Comparator.comparingInt(entry -> requestedOrder.getOrDefault(entry.getId(), Integer.MAX_VALUE)))
                .toList();
        return enrichDiaryPage(viewerId, userId, target, new PageImpl<>(entries)).getContent();
    }

    @Override
    public List<DiaryDaySummaryDTO> getDiaryDailySummary(
            UUID viewerId, UUID userId, ContentType type, LocalDate dateFrom, LocalDate dateTo,
            Boolean hasReview, String seriesTmdbId, Integer score, Integer scoreFrom, Integer scoreTo) {
        User target = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        assertCanViewDiary(viewerId, userId, target);
        validateRawDiaryType(type);
        validateScoreRange(score, scoreFrom, scoreTo);

        String normalizedSeriesTmdbId = seriesTmdbId == null ? null : seriesTmdbId.trim();
        if (seriesTmdbId != null && normalizedSeriesTmdbId.isEmpty()) {
            throw new BadRequestException("seriesTmdbId cannot be blank");
        }

        return diaryEntryReadRepository.findDailySummary(new DiaryEntrySearchCriteria(
                        userId, type, dateFrom, dateTo, hasReview, normalizedSeriesTmdbId,
                        score, scoreFrom, scoreTo))
                .stream()
                .map(row -> new DiaryDaySummaryDTO(row.date(), row.plays(), row.totalMinutes()))
                .toList();
    }

    @Override
    public List<DiarySeriesOptionDTO> getDiarySeriesOptions(UUID viewerId, UUID userId) {
        User target = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));

        assertCanViewDiary(viewerId, userId, target);

        Comparator<DiarySeriesOptionDTO> comparator = Comparator
                .comparing(DiarySeriesOptionDTO::entriesCount, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(DiarySeriesOptionDTO::title, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                .thenComparing(DiarySeriesOptionDTO::seriesTmdbId, Comparator.nullsLast(Comparator.naturalOrder()));

        return diaryEntryRepository.findSeriesEntryCountsByUserId(userId).stream()
                .map(row -> new DiarySeriesOptionDTO(
                        row.getSeriesTmdbId(), resolveSeriesTitle(row.getSeriesTmdbId(), target.getPreferredLanguage()),
                        row.getEntriesCount()))
                .sorted(comparator)
                .toList();
    }

    private String resolveSeriesTitle(String seriesTmdbId, String language) {
        return switch (tmdbClient.getTvFullDetails(seriesTmdbId, language)) {
            case TmdbLookupResult.Found<TmdbTvFullDetails> found -> found.value().name();
            case TmdbLookupResult.NotFound<TmdbTvFullDetails> ignored -> null;
            case TmdbLookupResult.Unavailable<TmdbTvFullDetails> ignored -> throw tmdbUnavailable();
        };
    }

    @Override
    public List<SeriesInProgressResponseDTO> getHomeNextEpisodeCandidates(
            UUID viewerId, UUID userId, int limit) {
        User target = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));

        assertCanViewDiary(viewerId, userId, target);

        int effectiveLimit = Math.min(Math.max(limit, 0), HOME_NEXT_EPISODES_MAX_LIMIT);
        if (effectiveLimit == 0) {
            return List.of();
        }

        List<SeriesInProgressResponseDTO> candidatesWithNextEpisode = new ArrayList<>(effectiveLimit);
        Integer afterCompletionSortOrder = null;
        LocalDate afterDate = null;
        LocalDateTime afterCreatedAt = null;
        String afterSeriesTmdbId = null;
        while (candidatesWithNextEpisode.size() < effectiveLimit) {
            Slice<SeriesProgressReadRepository.SeriesProgressCandidate> window =
                    seriesProgressReadRepository.findHomeCandidateSliceAfterByUserId(
                            userId,
                            afterCompletionSortOrder,
                            afterDate,
                            afterCreatedAt,
                            afterSeriesTmdbId,
                            PageRequest.of(0, HOME_NEXT_EPISODES_BATCH_SIZE));
            List<SeriesProgressReadRepository.SeriesProgressCandidate> batch = window.getContent();
            if (batch.isEmpty()) break;
            List<SeriesInProgressResponseDTO> presented;
            try {
                presented = assembleSeriesProgressRows(target, userId, batch, refreshSnapshots(batch), false).content();
            } catch (TmdbUnavailableException exception) {
                if (candidatesWithNextEpisode.isEmpty()) {
                    throw exception;
                }
                break;
            }

            candidatesWithNextEpisode.addAll(presented.stream()
                    .filter(candidate -> !seriesProgressAssembler.isAtFullProgress(
                            candidate.watchedEpisodeCount(), candidate.totalEpisodeCount()))
                    .filter(candidate -> candidate.nextEpisode() != null)
                    .limit(effectiveLimit - candidatesWithNextEpisode.size())
                    .toList());
            if (!window.hasNext()) break;
            SeriesProgressReadRepository.SeriesProgressCandidate lastCandidate = batch.getLast();
            afterCompletionSortOrder = lastCandidate.getCompletionSortOrder();
            afterDate = lastCandidate.getLastWatchedDate();
            afterCreatedAt = lastCandidate.getLastWatchedCreatedAt();
            afterSeriesTmdbId = lastCandidate.getSeriesTmdbId();
        }

        return List.copyOf(candidatesWithNextEpisode);
    }

    @Override
    public Page<SeriesInProgressResponseDTO> getSeriesInProgress(UUID viewerId, UUID userId, Integer pageNumber, Integer pageSize) {
        SeriesInProgressPageResponseDTO result = getSeriesInProgress(
                viewerId, userId, pageNumber, pageSize,
                SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED, Sort.Direction.DESC);
        return new PageImpl<>(result.content(), pageRequestFactory.build(pageNumber, pageSize),
                result.totalElements());
    }

    @Override
    public SeriesInProgressPageResponseDTO getSeriesInProgress(
            UUID viewerId,
            UUID userId,
            Integer pageNumber,
            Integer pageSize,
            SeriesProgressReadRepository.SeriesProgressSort sortBy,
            Sort.Direction direction) {
        User target = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));

        assertCanViewDiary(viewerId, userId, target);

        SeriesProgressReadRepository.SeriesProgressSort effectiveSort = sortBy == null
                ? SeriesProgressReadRepository.SeriesProgressSort.LAST_WATCHED
                : sortBy;
        Sort.Direction effectiveDirection = direction == null ? Sort.Direction.DESC : direction;
        PageRequest pageRequest = pageRequestFactory.build(pageNumber, pageSize);

        Page<SeriesProgressReadRepository.SeriesProgressCandidate> allCandidates =
                seriesProgressReadRepository.findStartedCandidatesByUserId(
                        userId, effectiveSort, effectiveDirection, Pageable.unpaged());
        List<SeriesProgressReadRepository.SeriesProgressCandidate> allRows = allCandidates.getContent();
        List<SeriesProgressReadRepository.SeriesProgressCandidate> pageRows = pageRows(allRows, pageRequest);
        Map<String, SeriesProgressMetadataRefreshService.Snapshot> pageSnapshots = refreshSnapshots(pageRows);
        if (pageRefreshChangedSortKey(pageRows, pageSnapshots, effectiveSort)) {
            allRows = seriesProgressReadRepository.findStartedCandidatesByUserId(
                    userId, effectiveSort, effectiveDirection, Pageable.unpaged()).getContent();
            pageRows = pageRows(allRows, pageRequest);
            Set<String> alreadyRefreshed = pageSnapshots.keySet();
            List<SeriesProgressReadRepository.SeriesProgressCandidate> rowsToRefresh = pageRows.stream()
                    .filter(row -> !alreadyRefreshed.contains(row.getSeriesTmdbId()))
                    .toList();
            pageSnapshots = mergeSnapshots(pageSnapshots, refreshSnapshots(rowsToRefresh));
        }
        Set<String> pageSeriesIds = pageRows.stream()
                .map(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .collect(Collectors.toSet());
        List<String> offPageSeriesIds = allRows.stream()
                .map(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .filter(seriesTmdbId -> !pageSeriesIds.contains(seriesTmdbId))
                .distinct()
                .toList();
        Map<String, SeriesProgressMetadataRefreshService.Snapshot> snapshots = mergeSnapshots(
                pageSnapshots, seriesProgressMetadataRefreshService.getCachedSnapshotsAndWarmAsync(
                        offPageSeriesIds, LocalDate.now(clock)));
        AssembledSeriesProgress assembled = assembleSeriesProgressRows(
                target, userId, pageRows, snapshots, true);
        List<SeriesInProgressResponseDTO> content = assembled.content().stream()
                .map(seriesProgressAssembler::splitCompletedSeasonProgress)
                .toList();
        SeriesInProgressAggregateDTO aggregate = calculateAggregate(userId, allRows, snapshots);

        return new SeriesInProgressPageResponseDTO(
                content,
                pageRequest.getPageNumber() + 1,
                pageRequest.getPageSize(),
                allRows.size(),
                totalPages(allRows.size(), pageRequest.getPageSize()),
                pageRequest.getOffset() + pageRows.size() < allRows.size(),
                aggregate,
                assembled.backdropPath());
    }

    private List<SeriesProgressReadRepository.SeriesProgressCandidate> pageRows(
            List<SeriesProgressReadRepository.SeriesProgressCandidate> rows, PageRequest pageRequest) {
        long offset = pageRequest.getOffset();
        if (offset >= rows.size()) return List.of();
        int start = (int) offset;
        int end = (int) Math.min((long) rows.size(), offset + pageRequest.getPageSize());
        return rows.subList(start, end);
    }

    private int totalPages(int totalElements, int pageSize) {
        return totalElements == 0 ? 0 : (int) ((totalElements + (long) pageSize - 1) / pageSize);
    }

    private boolean pageRefreshChangedSortKey(
            List<SeriesProgressReadRepository.SeriesProgressCandidate> rows,
            Map<String, SeriesProgressMetadataRefreshService.Snapshot> snapshots,
            SeriesProgressReadRepository.SeriesProgressSort sort) {
        for (SeriesProgressReadRepository.SeriesProgressCandidate row : rows) {
            SeriesProgressMetadataRefreshService.Snapshot snapshot = snapshots.get(row.getSeriesTmdbId());
            SeriesProgressMetadataRefreshService.SeriesSnapshot series = snapshot == null ? null : snapshot.series();
            if (series == null) continue;
            if (completionSortOrder(row.getTotalReleasedEpisodeCount(), row.getWatchedEpisodeCount())
                    != completionSortOrder(series.regularReleasedEpisodeCount(), row.getWatchedEpisodeCount())) {
                return true;
            }
            boolean changed = switch (sort) {
                case LAST_WATCHED -> false;
                case LAST_RELEASED -> !Objects.equals(
                        row.getLastReleasedEpisodeDate(), series.lastReleasedEpisodeDate());
                case REMAINING_EPISODES -> !Objects.equals(
                        row.getRemainingEpisodeCount(),
                        remainingCount(series.regularReleasedEpisodeCount(), row.getWatchedEpisodeCount()));
                case REMAINING_RUNTIME -> !Objects.equals(
                        row.getRemainingRuntimeMinutes(), remainingRuntime(row, series.totalKnownRuntime()));
            };
            if (changed) {
                return true;
            }
        }
        return false;
    }

    private int completionSortOrder(Integer totalReleasedEpisodes, Long watchedEpisodes) {
        return totalReleasedEpisodes != null && totalReleasedEpisodes > 0 && watchedEpisodes != null
                && watchedEpisodes >= totalReleasedEpisodes ? 1 : 0;
    }

    private Long remainingCount(Integer total, Long watched) {
        return total == null || watched == null ? null : Math.max((long) total - watched, 0L);
    }

    private Long remainingRuntime(
            SeriesProgressReadRepository.SeriesProgressCandidate row, Integer totalKnownRuntime) {
        if (totalKnownRuntime == null || !Boolean.TRUE.equals(row.getWatchedRuntimeComplete())
                || row.getWatchedRuntimeMinutes() == null) {
            return null;
        }
        return Math.max((long) totalKnownRuntime - row.getWatchedRuntimeMinutes(), 0L);
    }

    private Map<String, SeriesProgressMetadataRefreshService.Snapshot> mergeSnapshots(
            Map<String, SeriesProgressMetadataRefreshService.Snapshot> first,
            Map<String, SeriesProgressMetadataRefreshService.Snapshot> second) {
        Map<String, SeriesProgressMetadataRefreshService.Snapshot> merged = new LinkedHashMap<>(first);
        if (second != null) merged.putAll(second);
        return Map.copyOf(merged);
    }

    private AssembledSeriesProgress assembleSeriesProgressRows(
            User target,
            UUID userId,
            List<SeriesProgressReadRepository.SeriesProgressCandidate> rows,
            Map<String, SeriesProgressMetadataRefreshService.Snapshot> snapshots,
            boolean includeLastWatchedTitle) {
        if (rows.isEmpty()) {
            return new AssembledSeriesProgress(List.of(), null);
        }

        List<String> seriesIds = rows.stream()
                .map(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .distinct()
                .toList();
        Map<String, Map<Integer, DiaryEntryRepository.SeasonProgress>> watchedProgress =
                loadWatchedProgress(userId, seriesIds);
        Map<String, String> customPosterBySeries = loadSeriesPosters(userId, seriesIds);

        Map<String, SeriesInProgressResponseDTO> baseResponses = new LinkedHashMap<>();
        rows.forEach(row -> baseResponses.put(
                row.getSeriesTmdbId(),
                toDetailedSeriesResponse(
                        row,
                        snapshots.get(row.getSeriesTmdbId()),
                        watchedProgress.getOrDefault(row.getSeriesTmdbId(), Map.of()),
                        customPosterBySeries.get(row.getSeriesTmdbId()))));

        Set<WatchedEpisodeCoordinate> watchedCoordinates = Optional.ofNullable(
                        diaryEntryRepository.findWatchedEpisodeCoordinates(userId, seriesIds))
                .orElseGet(Set::of);
        Map<String, List<SeasonProgressDTO>> seasonProgressBySeries = baseResponses.values().stream()
                .collect(Collectors.toMap(
                        SeriesInProgressResponseDTO::seriesTmdbId,
                        SeriesInProgressResponseDTO::seasonProgress,
                        (first, ignored) -> first,
                        LinkedHashMap::new));
        Map<String, SeriesProgressPresentationEnricher.Enrichment> presentation = Optional.ofNullable(
                        seriesProgressPresentationEnricher.enrich(
                                target, rows, seasonProgressBySeries, watchedCoordinates, includeLastWatchedTitle))
                .orElseGet(Map::of);

        List<SeriesInProgressResponseDTO> content = rows.stream()
                .map(row -> {
                    SeriesInProgressResponseDTO base = baseResponses.get(row.getSeriesTmdbId());
                    SeriesProgressPresentationEnricher.Enrichment enrichment = presentation.get(row.getSeriesTmdbId());
                    return enrichment == null
                            ? base
                            : base.withPresentation(
                                    enrichment.seriesTitle(), enrichment.seriesPosterPath(),
                                    enrichment.lastWatchedEpisodeTitle(), enrichment.nextEpisode());
                })
                .toList();
        String firstSeriesId = rows.get(0).getSeriesTmdbId();
        SeriesProgressPresentationEnricher.Enrichment firstPresentation = presentation.get(firstSeriesId);
        String backdropPath = firstPresentation == null ? null : firstPresentation.seriesBackdropPath();
        return new AssembledSeriesProgress(content, backdropPath);
    }

    private record AssembledSeriesProgress(
            List<SeriesInProgressResponseDTO> content,
            String backdropPath) {
        private AssembledSeriesProgress {
            content = List.copyOf(content);
        }
    }

    private Map<String, SeriesProgressMetadataRefreshService.Snapshot> refreshSnapshots(
            List<SeriesProgressReadRepository.SeriesProgressCandidate> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }

        LocalDate today = LocalDate.now(clock);
        List<String> seriesTmdbIds = rows.stream()
                .map(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .distinct()
                .toList();
        return seriesProgressMetadataRefreshService.getSnapshotsForRead(seriesTmdbIds, today);
    }

    private Map<String, Map<Integer, DiaryEntryRepository.SeasonProgress>> loadWatchedProgress(
            UUID userId, List<String> seriesTmdbIds) {
        if (seriesTmdbIds.isEmpty()) {
            return Map.of();
        }

        List<DiaryEntryRepository.SeasonProgress> progress = Optional.ofNullable(
                diaryEntryRepository.findWatchedEpisodeProgressByUserIdAndSeriesTmdbIds(userId, seriesTmdbIds))
                .orElseGet(List::of);
        return progress.stream().collect(Collectors.groupingBy(
                DiaryEntryRepository.SeasonProgress::getSeriesTmdbId,
                LinkedHashMap::new,
                Collectors.toMap(
                        DiaryEntryRepository.SeasonProgress::getSeasonNumber,
                        row -> row,
                        (first, second) -> first,
                        LinkedHashMap::new)));
    }

    private SeriesInProgressResponseDTO toDetailedSeriesResponse(
            SeriesProgressReadRepository.SeriesProgressCandidate row,
            SeriesProgressMetadataRefreshService.Snapshot snapshot,
            Map<Integer, DiaryEntryRepository.SeasonProgress> watchedProgress,
            String customPosterUrl) {
        return seriesProgressAssembler.toDetailedSeriesResponse(
                row, snapshot, watchedProgress, customPosterUrl);
    }

    private SeriesInProgressAggregateDTO calculateAggregate(
            UUID userId,
            List<SeriesProgressReadRepository.SeriesProgressCandidate> rows,
            Map<String, SeriesProgressMetadataRefreshService.Snapshot> snapshots) {
        long releasedEpisodeCount = 0L;
        long knownRuntime = 0L;
        boolean completeRuntime = true;
        long fallbackWatchedEpisodeCount = 0L;
        long fallbackWatchedRuntimeMinutes = 0L;

        for (SeriesProgressReadRepository.SeriesProgressCandidate row : rows) {
            SeriesProgressMetadataRefreshService.Snapshot snapshot = snapshots.get(row.getSeriesTmdbId());
            SeriesProgressMetadataRefreshService.SeriesSnapshot series = snapshot == null ? null : snapshot.series();
            Integer released = series != null ? series.regularReleasedEpisodeCount() : row.getTotalReleasedEpisodeCount();
            Integer runtime = series != null ? series.totalKnownRuntime() : row.getTotalKnownRuntime();
            releasedEpisodeCount += valueOrZero(released);
            if (runtime == null) {
                completeRuntime = false;
            } else {
                knownRuntime += runtime;
            }
            if (!Boolean.TRUE.equals(row.getWatchedRuntimeComplete())) {
                completeRuntime = false;
            }
            fallbackWatchedEpisodeCount += valueOrZero(row.getWatchedEpisodeCount());
            fallbackWatchedRuntimeMinutes += valueOrZero(row.getWatchedRuntimeMinutes());
        }

        SeriesProgressReadRepository.SeriesProgressTotals totals =
                seriesProgressReadRepository.findStartedGlobalTotalsByUserId(userId);
        long watchedEpisodeCount = totals == null || totals.getWatchedEpisodeCount() == null
                ? fallbackWatchedEpisodeCount
                : totals.getWatchedEpisodeCount();
        long watchedRuntimeMinutes = totals == null || totals.getWatchedRuntimeMinutes() == null
                ? fallbackWatchedRuntimeMinutes
                : totals.getWatchedRuntimeMinutes();
        if (totals != null && !Boolean.TRUE.equals(totals.getWatchedRuntimeComplete())) {
            completeRuntime = false;
        }
        Long remainingRuntimeMinutes = completeRuntime
                ? Math.max(knownRuntime - watchedRuntimeMinutes, 0L)
                : null;

        return new SeriesInProgressAggregateDTO(
                rows.stream().map(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId).distinct().count(),
                watchedEpisodeCount,
                releasedEpisodeCount,
                Math.max(releasedEpisodeCount - watchedEpisodeCount, 0L),
                remainingRuntimeMinutes);
    }

    private long valueOrZero(Number value) {
        return value == null ? 0L : value.longValue();
    }

    private Map<String, Map<Integer, Long>> loadWatchedEpisodeCountsBySeriesAndSeason(
            UUID userId, List<String> seriesTmdbIds) {
        if (seriesTmdbIds.isEmpty()) {
            return Map.of();
        }

        List<DiaryEntryRepository.SeasonProgressCount> counts = Optional.ofNullable(
                diaryEntryRepository.findWatchedEpisodeCountsByUserIdAndSeriesTmdbIds(userId, seriesTmdbIds))
                .orElseGet(List::of);
        return counts.stream().collect(Collectors.groupingBy(
                DiaryEntryRepository.SeasonProgressCount::getSeriesTmdbId,
                LinkedHashMap::new,
                Collectors.toMap(
                        DiaryEntryRepository.SeasonProgressCount::getSeasonNumber,
                        DiaryEntryRepository.SeasonProgressCount::getWatchedEpisodeCount,
                        Long::sum,
                        LinkedHashMap::new)));
    }

    private Map<String, String> loadSeriesPosters(UUID userId, List<String> seriesTmdbIds) {
        if (seriesTmdbIds.isEmpty()) {
            return Map.of();
        }
        return Optional.ofNullable(userContentPosterService.findSeriesPosters(userId, seriesTmdbIds))
                .orElseGet(Map::of);
    }

    private SeriesInProgressResponseDTO toSeriesInProgressResponse(
            DiaryEntryRepository.SeriesInProgress row,
            Map<Integer, Long> watchedEpisodeCountsBySeason,
            String customPosterUrl) {
        TmdbTvFullDetails details = tmdbClient
                .getTvFullDetails(row.getSeriesTmdbId(), TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE)
                .toOptional()
                .orElseThrow(this::tmdbUnavailable);

        SeriesProgressDetails progress = calculateSeriesProgress(
                row.getSeriesTmdbId(), details, watchedEpisodeCountsBySeason);
        Integer totalEpisodeCount = progress.totalEpisodeCount();
        Double watchedPercentage = totalEpisodeCount == null
                ? null
                : Math.min(100.0, row.getWatchedEpisodeCount() * 100.0 / totalEpisodeCount);

        return new SeriesInProgressResponseDTO(
                row.getSeriesTmdbId(), row.getMaxSeasonNumber(), row.getMaxEpisodeNumber(), row.getLastWatchedDate(),
                row.getWatchedEpisodeCount(), totalEpisodeCount, watchedPercentage, progress.seasonProgress(),
                null, null, null, totalEpisodeCount, null, null, null, null, customPosterUrl,
                null, null, null, null);
    }

    private SeriesProgressDetails calculateSeriesProgress(
            String seriesTmdbId, TmdbTvFullDetails details, Map<Integer, Long> watchedEpisodeCountsBySeason) {
        if (details.seasons() == null) {
            return new SeriesProgressDetails(List.of(), null);
        }

        List<SeasonProgressDTO> seasonProgress = details.seasons().stream()
                .filter(Objects::nonNull)
                .map(TmdbSeasonSummary::seasonNumber)
                .filter(seasonNumber -> seasonNumber != null && seasonNumber > 0)
                .distinct()
                .sorted()
                .map(seasonNumber -> toSeasonProgress(
                        seriesTmdbId, seasonNumber, watchedEpisodeCountsBySeason.getOrDefault(seasonNumber, 0L)))
                .filter(Objects::nonNull)
                .toList();

        int totalEpisodeCount = seasonProgress.stream()
                .mapToInt(SeasonProgressDTO::totalEpisodeCount)
                .sum();
        return totalEpisodeCount > 0
                ? new SeriesProgressDetails(seasonProgress, totalEpisodeCount)
                : new SeriesProgressDetails(List.of(), null);
    }

    private SeasonProgressDTO toSeasonProgress(String seriesTmdbId, Integer seasonNumber, long watchedEpisodeCount) {
        int totalEpisodeCount = airedEpisodeCount(fetchSeasonDetails(
                seriesTmdbId, seasonNumber, TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE));
        if (totalEpisodeCount == 0) {
            return null;
        }

        double watchedPercentage = Math.min(100.0, watchedEpisodeCount * 100.0 / totalEpisodeCount);
        return new SeasonProgressDTO(seasonNumber, watchedEpisodeCount, totalEpisodeCount, watchedPercentage);
    }

    private record SeriesProgressDetails(List<SeasonProgressDTO> seasonProgress, Integer totalEpisodeCount) {
    }

    @Override
    public Page<ContentReviewResponseDTO> getReviewsForContent(UUID viewerId, UUID contentId, Integer pageNumber, Integer pageSize) {
        return getReviewsForContentInternal(viewerId, contentId, null, pageNumber, pageSize);
    }

    @Override
    public Page<ContentReviewResponseDTO> getReviewsForContent(
            UUID viewerId, UUID contentId, ContentReviewSort sort, Integer pageNumber, Integer pageSize) {
        return getReviewsForContentInternal(viewerId, contentId,
                sort == null ? ContentReviewSort.RECENT : sort, pageNumber, pageSize);
    }

    private Page<ContentReviewResponseDTO> getReviewsForContentInternal(
            UUID viewerId, UUID contentId, ContentReviewSort sort, Integer pageNumber, Integer pageSize) {
        if (!contentRepository.existsById(contentId)) {
            throw new NotFoundException("Content not found");
        }

        PageRequest pageRequest = pageRequestFactory.build(pageNumber, pageSize);
        Page<DiaryEntryRepository.ContentReviewKey> reviewKeys = sort == null
                ? diaryEntryRepository.findContentReviewKeys(contentId, viewerId, pageRequest)
                : diaryEntryRepository.findContentReviewKeys(contentId, viewerId, sort.name(), pageRequest);

        return mapReviewKeys(viewerId, pageRequest, reviewKeys, false);
    }

    @Override
    public Page<ContentReviewResponseDTO> getUserReviews(
            UUID viewerId, UUID userId, Integer pageNumber, Integer pageSize) {
        return getUserReviews(viewerId, userId, pageNumber, pageSize, null);
    }

    @Override
    public Page<ContentReviewResponseDTO> getUserReviews(
            UUID viewerId, UUID userId, Integer pageNumber, Integer pageSize, DiaryReviewFilter filter) {
        User target = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        assertCanViewDiary(viewerId, userId, target);

        PageRequest pageRequest = pageRequestFactory.build(pageNumber, pageSize);
        if (filter == null || filter.isEmpty()) {
            return mapReviewKeys(viewerId, pageRequest,
                    diaryEntryRepository.findUserReviewKeys(userId, pageRequest), true);
        }
        validateScoreRange(null, filter.scoreFrom(), filter.scoreTo());
        if (filter.dateFrom() != null && filter.dateTo() != null && filter.dateFrom().isAfter(filter.dateTo())) {
            throw new BadRequestException("dateFrom cannot be greater than dateTo");
        }
        DiaryEntrySort sort = filter.sortBy() == null ? DiaryEntrySort.NEWEST : filter.sortBy();
        String type = filter.type() == null ? null : filter.type().name();
        Page<DiaryEntryRepository.ContentReviewKey> reviewKeys = diaryEntryRepository.findFilteredUserReviewKeys(
                userId, type, filter.dateFrom(), filter.dateTo(), filter.scoreFrom(), filter.scoreTo(),
                filter.theaterOnly(), sort.name(), pageRequest);
        return mapReviewKeys(viewerId, pageRequest, reviewKeys, true);
    }

    private Page<ContentReviewResponseDTO> mapReviewKeys(
            UUID viewerId,
            PageRequest pageRequest,
            Page<DiaryEntryRepository.ContentReviewKey> reviewKeys,
            boolean includeSeriesPresentation) {

        List<UUID> diaryIds = reviewKeys.getContent().stream()
                .filter(key -> ContentReviewSource.DIARY.name().equals(key.getSource()))
                .map(DiaryEntryRepository.ContentReviewKey::getReviewId)
                .toList();
        List<UUID> droppedIds = reviewKeys.getContent().stream()
                .filter(key -> ContentReviewSource.DROPPED.name().equals(key.getSource()))
                .map(DiaryEntryRepository.ContentReviewKey::getReviewId)
                .toList();
        List<UUID> contentReviewIds = reviewKeys.getContent().stream()
                .filter(key -> ContentReviewSource.CONTENT_REVIEW.name().equals(key.getSource()))
                .map(DiaryEntryRepository.ContentReviewKey::getReviewId)
                .toList();

        Map<UUID, DiaryEntry> diaryById = diaryIds.isEmpty()
                ? Map.of()
                : diaryEntryRepository.findByIdInWithContentAndUser(diaryIds).stream()
                        .collect(Collectors.toMap(DiaryEntry::getId, entry -> entry));
        Map<UUID, DroppedEntry> droppedById = droppedIds.isEmpty()
                ? Map.of()
                : droppedEntryRepository.findByIdInWithUserAndContent(droppedIds).stream()
                        .collect(Collectors.toMap(DroppedEntry::getId, entry -> entry));
        Map<UUID, ContentReview> contentReviewsById = contentReviewIds.isEmpty() ? Map.of()
                : contentReviewRepository.findAllById(contentReviewIds).stream()
                        .collect(Collectors.toMap(ContentReview::getId, entry -> entry));
        Map<UUID, User> contentReviewUsers = contentReviewsById.isEmpty() ? Map.of()
                : userRepository.findAllById(contentReviewsById.values().stream()
                        .map(ContentReview::getUserId).distinct().toList()).stream()
                        .collect(Collectors.toMap(User::getId, user -> user));
        Map<UUID, Content> contentReviewContents = contentReviewsById.isEmpty() ? Map.of()
                : contentRepository.findAllById(contentReviewsById.values().stream()
                        .map(ContentReview::getContentId).distinct().toList()).stream()
                        .collect(Collectors.toMap(Content::getId, content -> content));
        Set<UUID> likedContentReviewIds = contentReviewIds.isEmpty() || viewerId == null ? Set.of()
                : likeRepository.findLikedContentReviewIds(viewerId, contentReviewIds);
        Map<UUID, Long> contentReviewLikeCounts = contentReviewIds.isEmpty() ? Map.of()
                : likeRepository.countByContentReviewIdIn(contentReviewIds).stream()
                        .collect(Collectors.toMap(LikeRepository.ContentReviewLikeCount::getReviewId,
                                LikeRepository.ContentReviewLikeCount::getCount));
        Map<UUID, Long> contentReviewCommentCounts = contentReviewIds.isEmpty() ? Map.of()
                : commentRepository.countVisibleContentReviewComments(viewerId, contentReviewIds).stream()
                        .collect(Collectors.toMap(CommentRepository.ContentReviewCommentCount::getContentReviewId,
                                CommentRepository.ContentReviewCommentCount::getCount));

        Set<UUID> likedDiaryIds = likeService.getLikedDiaryEntryIds(viewerId, diaryIds);
        Set<UUID> likedDroppedIds = likeService.getLikedDroppedEntryIds(viewerId, droppedIds);
        Map<UUID, Long> commentCountsByDiaryId = Optional.ofNullable(commentPreviewAssembler.countDiaryEntries(diaryIds, viewerId))
                .orElseGet(Map::of);
        Map<UUID, Long> commentCountsByDroppedId = Optional.ofNullable(commentPreviewAssembler.countDroppedEntries(droppedIds, viewerId))
                .orElseGet(Map::of);
        Map<UUID, List<UserPreviewDTO>> watchedWithByEntryId = loadWatchedWith(diaryIds);
        List<UserContentPosterService.UserContentPosterKey> posterKeys = diaryIds.stream()
                .map(diaryById::get)
                .map(entry -> new UserContentPosterService.UserContentPosterKey(
                        entry.getUser().getId(), entry.getContent().getId()))
                .distinct()
                .toList();
        Map<UserContentPosterService.UserContentPosterKey, String> customPosterByAuthorAndContent = posterKeys.isEmpty()
                ? Map.of()
                : userContentPosterService.findByUserAndContentPairs(posterKeys);

        List<ContentReviewResponseDTO> reviews = reviewKeys.getContent().stream()
                .map(key -> toContentReviewResponse(key, diaryById, droppedById, contentReviewsById,
                        contentReviewUsers, contentReviewContents, likedContentReviewIds,
                        contentReviewLikeCounts, contentReviewCommentCounts, likedDiaryIds, likedDroppedIds,
                        commentCountsByDiaryId, commentCountsByDroppedId, watchedWithByEntryId,
                        customPosterByAuthorAndContent))
                .toList();
        Map<UUID, ReviewCardPresentation> cardsByReviewId = assembleReviewCards(
                viewerId, reviews, includeSeriesPresentation);
        var followStatuses = viewerFollowStatusReader.read(viewerId, reviews.stream()
                .map(ContentReviewResponseDTO::userId).toList());
        reviews = reviews.stream()
                .map(review -> review.withViewerFollowStatus(
                        followStatuses.getOrDefault(review.userId(), ViewerFollowStatus.NONE)))
                .map(review -> {
                    ReviewCardPresentation presentation = cardsByReviewId.get(review.id());
                    if (presentation == null) return review;
                    ContentReviewResponseDTO withCard = review.withCard(presentation.card());
                    return includeSeriesPresentation
                            ? withCard.withSeriesPresentation(presentation.seriesTitle(), presentation.seriesPosterPath())
                            : withCard;
                })
                .toList();

        return new PageImpl<>(reviews, pageRequest, reviewKeys.getTotalElements());
    }

    private record ReviewCardPresentation(
            ContentCardDTO card, String seriesTitle, String seriesPosterPath) {
    }

    private ContentReviewResponseDTO toContentReviewResponse(
            DiaryEntryRepository.ContentReviewKey key,
            Map<UUID, DiaryEntry> diaryById,
            Map<UUID, DroppedEntry> droppedById,
            Map<UUID, ContentReview> contentReviewsById,
            Map<UUID, User> contentReviewUsers,
            Map<UUID, Content> contentReviewContents,
            Set<UUID> likedContentReviewIds,
            Map<UUID, Long> contentReviewLikeCounts,
            Map<UUID, Long> contentReviewCommentCounts,
            Set<UUID> likedDiaryIds,
            Set<UUID> likedDroppedIds,
            Map<UUID, Long> commentCountsByDiaryId,
            Map<UUID, Long> commentCountsByDroppedId,
            Map<UUID, List<UserPreviewDTO>> watchedWithByEntryId,
            Map<UserContentPosterService.UserContentPosterKey, String> customPosterByAuthorAndContent) {
        if (ContentReviewSource.DIARY.name().equals(key.getSource())) {
            DiaryEntry entry = diaryById.get(key.getReviewId());
            UserContentPosterService.UserContentPosterKey posterKey = new UserContentPosterService.UserContentPosterKey(
                    entry.getUser().getId(), entry.getContent().getId());
            DiaryEntryResponseDTO diaryResponse = enrichDiaryEntryResponse(
                    entry,
                    likedDiaryIds.contains(entry.getId()),
                    commentCountsByDiaryId.getOrDefault(entry.getId(), 0L),
                    watchedWithByEntryId.getOrDefault(entry.getId(), List.of()),
                    customPosterByAuthorAndContent.get(posterKey));
            return ContentReviewResponseDTO.fromDiary(diaryResponse, userMapper.userToUserPreviewDto(entry.getUser()));
        }

        if (ContentReviewSource.CONTENT_REVIEW.name().equals(key.getSource())) {
            ContentReview review = contentReviewsById.get(key.getReviewId());
            User owner = contentReviewUsers.get(review.getUserId());
            Content content = contentReviewContents.get(review.getContentId());
            return ContentReviewResponseDTO.fromContentReview(
                    review, userMapper.userToUserPreviewDto(owner), contentMapper.contentToContentRefDto(content),
                    Math.toIntExact(contentReviewLikeCounts.getOrDefault(review.getId(), 0L)),
                    contentReviewCommentCounts.getOrDefault(review.getId(), 0L),
                    likedContentReviewIds.contains(review.getId()));
        }

        DroppedEntry entry = droppedById.get(key.getReviewId());
        return new ContentReviewResponseDTO(
                entry.getId(), ContentReviewSource.DROPPED, entry.getUser().getId(),
                userMapper.userToUserPreviewDto(entry.getUser()),
                contentMapper.contentToContentRefDto(entry.getContent()), entry.getComment(), null, null, null, null,
                null, null, entry.getCreatedAt(), entry.getUpdatedAt(), entry.getLikesCount(),
                commentCountsByDroppedId.getOrDefault(entry.getId(), 0L),
                likedDroppedIds.contains(entry.getId()), List.of(), null);
    }

    private Map<UUID, ReviewCardPresentation> assembleReviewCards(
            UUID viewerId, Collection<ContentReviewResponseDTO> reviews, boolean includeSeriesPresentation) {
        if (reviews == null || reviews.isEmpty()) {
            return Map.of();
        }

        User viewer = viewerId == null ? null : userRepository.findById(viewerId).orElse(null);
        String language = viewer == null || viewer.getPreferredLanguage() == null
                ? TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE
                : viewer.getPreferredLanguage();
        String region = viewer == null ? null : viewer.getPreferredRegion();
        List<ContentReviewResponseDTO> visibleReviews = reviews.stream()
                .filter(review -> review != null && review.id() != null && review.userId() != null)
                .filter(review -> review.content() != null && review.content().type() != null)
                .toList();
        List<ContentCardSpec> contentSpecs = visibleReviews.stream().map(ContentReviewResponseDTO::content)
                .map(content -> new ContentCardSpec(toCoordinate(content), null, null, null, content.runtimeMinutes()))
                .toList();
        List<ContentCardSpec> seriesSpecs = !includeSeriesPresentation ? List.of() : visibleReviews.stream()
                .map(ContentReviewResponseDTO::content)
                .filter(this::hasSeriesPresentation)
                .map(content -> new ContentCardSpec(
                        new ContentCoordinate(ContentType.SERIES, content.seriesTmdbId(), null, null, null),
                        null, null, null, null))
                .toList();
        List<ContentCardSpec> specs = distinctCardSpecs(
                java.util.stream.Stream.concat(contentSpecs.stream(), seriesSpecs.stream()).toList());
        if (specs.isEmpty()) return Map.of();

        Map<ContentCoordinate, ContentCardDTO> cards = contentCardAssembler.assemble(specs,
                new ContentCardContext(language, region, null, viewerId), cardFields(false, viewerId));
        if (cards == null) return Map.of();

        Map<UUID, ReviewCardPresentation> cardsByReviewId = new LinkedHashMap<>();
        for (ContentReviewResponseDTO review : visibleReviews) {
            ContentRefDTO content = review.content();
            ContentCardDTO seriesCard = includeSeriesPresentation && hasSeriesPresentation(content)
                    ? cards.get(new ContentCoordinate(ContentType.SERIES, content.seriesTmdbId(), null, null, null))
                    : null;
            cardsByReviewId.put(review.id(), new ReviewCardPresentation(cards.get(toCoordinate(content)),
                    seriesCard == null ? null : seriesCard.title(),
                    seriesCard == null ? null : seriesCard.posterPath()));
        }
        return cardsByReviewId;
    }

    private boolean hasSeriesPresentation(ContentRefDTO content) {
        return content != null
                && (content.type() == ContentType.EPISODE || content.type() == ContentType.SEASON)
                && content.seriesTmdbId() != null
                && !content.seriesTmdbId().isBlank();
    }

    private List<ContentCardSpec> distinctCardSpecs(Collection<ContentCardSpec> specs) {
        return specs.stream()
                .collect(Collectors.toMap(
                        ContentCardSpec::coordinate,
                        spec -> spec,
                        (first, ignored) -> first,
                        LinkedHashMap::new))
                .values().stream()
                .toList();
    }

    private ContentCardDTO cardFor(ContentRefDTO content, Map<ContentCoordinate, ContentCardDTO> cardsByCoordinate) {
        if (content == null || content.type() == null) {
            return null;
        }
        return cardsByCoordinate.get(toCoordinate(content));
    }

    private ContentCoordinate toCoordinate(ContentRefDTO content) {
        return new ContentCoordinate(content.type(), content.tmdbId(), content.seriesTmdbId(),
                content.seasonNumber(), content.episodeNumber());
    }

    private void assertCanViewDiary(UUID viewerId, UUID targetUserId, User target) {
        userBlockAccessService.assertContentVisible(viewerId, targetUserId);
        if (Boolean.TRUE.equals(target.getIsProfilePublic()) || viewerId.equals(targetUserId)) {
            return;
        }

        boolean viewerFollowsTarget = followerRepository
                .existsByFollowerIdAndFollowedIdAndStatus(viewerId, targetUserId, FollowStatus.ACCEPTED);

        if (!viewerFollowsTarget) {
            throw new ForbiddenException("This user profile is private");
        }
    }

    private LocalDate startOfYear(Integer year) {
        if (year < 1 || year > 9999) {
            throw new BadRequestException("year must be between 1 and 9999");
        }
        try {
            return LocalDate.of(year, 1, 1);
        } catch (DateTimeException e) {
            throw new BadRequestException("year is invalid");
        }
    }

    private LocalDate endOfYear(Integer year) {
        return LocalDate.of(year, 12, 31);
    }

    @Override
    @Transactional
    public DiaryEntryCreationResultDTO createDiaryEntry(UUID userId, DiaryEntryCreationDTO diaryEntryCreationDTO) {
        assertWatchedInTheaterAllowed(diaryEntryCreationDTO.content().type(), diaryEntryCreationDTO.watchedInTheater());
        if (diaryEntryCreationDTO.content().type() != ContentType.MOVIE
                && diaryEntryCreationDTO.content().type() != ContentType.EPISODE) {
            throw new BadRequestException("Diary event logging only supports content of type MOVIE or EPISODE");
        }
        assertWatchedDateNotInFuture(diaryEntryCreationDTO.watchedDate());
        List<UUID> companionIds = validateCompanions(userId, diaryEntryCreationDTO.watchedWith());
        ResolvedContentRef resolvedContent = resolveContentRefForCreation(userId, diaryEntryCreationDTO);
        ContentRefDTO contentRef = contentService.getOrCreateReference(resolvedContent.content(), resolvedContent.trustedRuntimeMinutes());
        Integer requestedWatchNumber = null;
        if (resolvedContent.content().type() == ContentType.MOVIE
                && Boolean.TRUE.equals(diaryEntryCreationDTO.isRewatch())) {
            // Hold the same owner lock while preserving the legacy first-log rewatch number.
            // The prepared writer performs local-only content lookup after this point.
            userContentMutationLock.lock(userId);
            if (diaryEntryRepository.findMaxWatchNumber(userId, contentRef.id()) == 0) {
                requestedWatchNumber = 2;
            }
        }
        WatchMutationResult mutation = diaryWatchCommandService.recordPrepared(userId, new WatchEventCommand(
                toMediaReference(resolvedContent.content()), diaryEntryCreationDTO.watchedDate(), requestedWatchNumber,
                diaryEntryCreationDTO.comment(), diaryEntryCreationDTO.score(), diaryEntryCreationDTO.watchedInTheater(),
                companionIds, null));
        if (!mutation.inserted()) {
            throw new ConflictException("This watch was already logged by a concurrent request");
        }
        if (diaryEntryCreationDTO.customPosterUrl() != null) {
            userContentPosterService.upsert(userId, contentRef.id(), diaryEntryCreationDTO.customPosterUrl());
        }
        List<DiaryEntryCreationResultDTO.EventResult> events = toEventResults(userId, List.of(mutation));
        return new DiaryEntryCreationResultDTO(events.getFirst().entry(), events, List.of());
    }

    @Override
    @Transactional(readOnly = true)
    public void assertDiaryCreationReplayAllowed(UUID userId, DiaryEntryCreationDTO request) {
        validateCompanions(userId, request.watchedWith());
    }

    private ConflictException mapWatchNumberConflict(DataIntegrityViolationException e) {
        Throwable cause = e.getCause();
        if (cause instanceof org.hibernate.exception.ConstraintViolationException cve
                && "uq_diary_entries_user_content_watch_number".equals(cve.getConstraintName())) {
            return new ConflictException("This watch was already logged by a concurrent request");
        }
        return new ConflictException("Diary entry could not be saved due to a conflict");
    }

    @Override
    @Transactional
    public List<DiaryEntryResponseDTO> createDiaryEntriesInBulk(UUID userId, DiaryEntryBulkCreationDTO dto) {
        return createDiaryEntriesInBulk(userId, dto, UUID.randomUUID().toString()).events().stream()
                .map(DiaryEntryCreationResultDTO.EventResult::entry)
                .toList();
    }

    @Override
    @Transactional
    public DiaryEntryCreationResultDTO createDiaryEntriesInBulk(
            UUID userId, DiaryEntryBulkCreationDTO dto, String idempotencyKey) {
        validateBulkRequest(dto, idempotencyKey);
        String requestHash = bulkRequestHash(dto);
        UserActionExecutor.ActionResult actionResult = userActionExecutor.execute(
                userId,
                UserActionOperation.DIARY_BULK,
                idempotencyKey,
                requestHash,
                () -> executeBulkAction(userId, dto));
        if (actionResult.responseJson() == null) {
            throw new IllegalStateException("Bulk action receipt is missing its response payload");
        }
        DiaryEntryCreationResultDTO response = actionObjectMapper.readValue(
                actionResult.responseJson(), DiaryEntryCreationResultDTO.class);
        return ensureBulkCompletionContentIds(response);
    }

    private DiaryEntryCreationResultDTO ensureBulkCompletionContentIds(DiaryEntryCreationResultDTO response) {
        List<DiaryEntryCreationResultDTO.CompletionDescriptor> missingIds = response.completions().stream()
                .filter(completion -> completion.contentId() == null)
                .toList();
        if (missingIds.isEmpty()) {
            return response;
        }

        List<ContentCoordinate> coordinates = missingIds.stream()
                .map(completion -> coordinate(completion.content()))
                .distinct()
                .toList();
        Map<ContentCoordinate, UUID> contentIds = contentRepository.findAllByCoordinates(coordinates).stream()
                .collect(Collectors.toMap(ContentCoordinate::from, Content::getId, (first, ignored) -> first));
        List<DiaryEntryCreationResultDTO.CompletionDescriptor> completions = response.completions().stream()
                .map(completion -> {
                    if (completion.contentId() != null) {
                        return completion;
                    }
                    UUID contentId = contentIds.get(coordinate(completion.content()));
                    if (contentId == null) {
                        throw new NotFoundException("Bulk completion Content reference not found");
                    }
                    return new DiaryEntryCreationResultDTO.CompletionDescriptor(
                            completion.content(), contentId, completion.pass());
                })
                .toList();
        return new DiaryEntryCreationResultDTO(response.entry(), response.events(), completions);
    }

    private ContentCoordinate coordinate(MediaReference reference) {
        return new ContentCoordinate(reference.type(), reference.tmdbId(), reference.seriesTmdbId(),
                reference.seasonNumber(), reference.episodeNumber());
    }

    private UserActionExecutor.ActionResult executeBulkAction(UUID userId, DiaryEntryBulkCreationDTO dto) {
        ContentRefCreationDTO content = dto.content();
        if (content.type() != ContentType.SEASON && content.type() != ContentType.SERIES) {
            throw new BadRequestException("Bulk logging only supports content of type SEASON or SERIES");
        }
        if (content.type() == ContentType.SEASON
                && (content.genres() != null || content.releaseYear() != null || content.countries() != null)) {
            throw new BadRequestException("genres, releaseYear and countries must not be provided when bulk logging a SEASON");
        }
        assertWatchedDateNotInFuture(dto.watchedDate());
        LocalDate cutoff = effectiveWatchedDate(dto.watchedDate());
        List<UUID> companionIds = validateCompanions(userId, dto.watchedWith());
        User user = userRepository.findById(userId).orElseThrow(() -> new NotFoundException("User not found"));
        String language = user.getPreferredLanguage();

        List<WatchMutationResult> created = new ArrayList<>();
        List<DiaryEntryCreationResultDTO.CompletionDescriptor> completions = new ArrayList<>();
        if (content.type() == ContentType.SEASON) {
            bulkLogSeason(userId, content.seriesTmdbId(), content.seasonNumber(), content.isSeriesFinale(),
                    dto.finaleEpisodeNumber(), dto.watchedDate(), cutoff, created, completions,
                    ContentType.SEASON, companionIds, user.getPreferredRegion(), language);
        } else {
            bulkLogSeries(userId, content.tmdbId(), dto.finaleSeasonNumber(), dto.seasonFinaleEpisodeNumbers(),
                    dto.watchedDate(), cutoff, created, completions, companionIds,
                    user.getPreferredRegion(), language);
        }
        if (created.isEmpty()) {
            throw new BadRequestException("Bulk request has no new episode events to record");
        }
        DiaryEntryCreationResultDTO response = new DiaryEntryCreationResultDTO(null,
                toEventResults(userId, created), completions);
        List<UUID> resourceIds = created.stream().map(WatchMutationResult::diaryEntryId).toList();
        long historyRevision = created.getLast().historyRevision();
        return new UserActionExecutor.ActionResult(
                resourceIds, historyRevision, actionObjectMapper.writeValueAsString(response));
    }

    private void validateBulkRequest(DiaryEntryBulkCreationDTO dto, String idempotencyKey) {
        if (dto == null || dto.content() == null) {
            throw new BadRequestException("Bulk diary request and content are required");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new BadRequestException("Idempotency-Key is required and must not exceed 128 characters");
        }
    }

    private String bulkRequestHash(DiaryEntryBulkCreationDTO dto) {
        ContentRefCreationDTO content = dto.content();
        StringBuilder canonical = new StringBuilder();
        appendCanonical(canonical, content.type());
        appendCanonical(canonical, content.tmdbId());
        appendCanonical(canonical, content.seriesTmdbId());
        appendCanonical(canonical, content.seasonNumber());
        appendCanonical(canonical, content.episodeNumber());
        appendCanonical(canonical, content.isSeasonFinale());
        appendCanonical(canonical, content.isSeriesFinale());
        appendCanonical(canonical, content.runtimeMinutes());
        appendCanonicalList(canonical, content.genres() == null ? null : content.genres().stream().sorted().toList());
        appendCanonical(canonical, content.releaseYear());
        appendCanonicalList(canonical, content.countries() == null ? null : content.countries().stream().sorted().toList());
        appendCanonical(canonical, dto.watchedDate());
        appendCanonical(canonical, dto.finaleEpisodeNumber());
        appendCanonical(canonical, dto.finaleSeasonNumber());
        if (dto.seasonFinaleEpisodeNumbers() == null) {
            appendCanonical(canonical, null);
        } else {
            appendCanonical(canonical, dto.seasonFinaleEpisodeNumbers().size());
            new TreeMap<>(dto.seasonFinaleEpisodeNumbers()).forEach((season, episode) -> {
                appendCanonical(canonical, season);
                appendCanonical(canonical, episode);
            });
        }
        appendCanonicalList(canonical, dto.watchedWith() == null
                ? null
                : dto.watchedWith().stream().distinct().map(UUID::toString).sorted().toList());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private void appendCanonicalList(StringBuilder canonical, List<String> values) {
        if (values == null) {
            appendCanonical(canonical, null);
            return;
        }
        appendCanonical(canonical, values.size());
        values.forEach(value -> appendCanonical(canonical, value));
    }

    private void appendCanonical(StringBuilder canonical, Object value) {
        if (value == null) {
            canonical.append("-1:");
            return;
        }
        String text = value.toString();
        canonical.append(text.length()).append(':').append(text);
    }

    private List<DiaryEntryCreationResultDTO.EventResult> toEventResults(
            UUID ownerId, List<WatchMutationResult> mutations) {
        List<UUID> diaryEntryIds = mutations.stream().map(WatchMutationResult::diaryEntryId).toList();
        Map<UUID, DiaryEntry> entriesById = diaryEntryRepository.findByIdInWithContentAndUser(diaryEntryIds).stream()
                .collect(Collectors.toMap(DiaryEntry::getId, entry -> entry));
        Map<UUID, List<UserPreviewDTO>> companions = loadWatchedWith(diaryEntryIds);
        List<DiaryEntry> entries = diaryEntryIds.stream().map(id -> {
            DiaryEntry entry = entriesById.get(id);
            if (entry == null) {
                throw new NotFoundException("Diary entry not found");
            }
            return entry;
        }).toList();
        Map<UUID, String> posters = loadPostersForOwner(ownerId, entries);
        return mutations.stream().map(mutation -> {
            DiaryEntry entry = entriesById.get(mutation.diaryEntryId());
            if (entry == null) {
                throw new NotFoundException("Diary entry not found");
            }
            DiaryEntryResponseDTO response = diaryEntryMapper.diaryEntryToResponseDto(
                    entry, false, companions.getOrDefault(entry.getId(), List.of()))
                    .withCustomPosterUrl(posters.get(entry.getContent().getId()));
            return new DiaryEntryCreationResultDTO.EventResult(mutation, response);
        }).toList();
    }

    private MediaReference toMediaReference(ContentRefCreationDTO content) {
        return switch (content.type()) {
            case MOVIE -> MediaReference.movie(content.tmdbId());
            case EPISODE -> MediaReference.episode(
                    content.seriesTmdbId(), content.seasonNumber(), content.episodeNumber());
            default -> throw new BadRequestException("Diary watch events only support MOVIE or EPISODE content");
        };
    }

    private Set<CompletionKey> completedPassKeys(
            List<VersionedCompletionScope> scopes,
            List<DiaryEntry> history) {
        List<EpisodeWatch> watches = toEpisodeWatches(history);
        return scopes.stream()
                .flatMap(scope -> completionCalculator.calculate(scope.scope(), watches).stream()
                        .map(pass -> new CompletionKey(scope.scope().reference(), pass.watchNumber())))
                .collect(Collectors.toSet());
    }

    private List<DiaryEntryCreationResultDTO.CompletionDescriptor> newCompletionDescriptors(
            List<VersionedCompletionScope> scopes,
            List<DiaryEntry> history,
            Set<CompletionKey> completedBefore,
            Map<MediaReference, UUID> contentIdsByReference) {
        List<EpisodeWatch> watches = toEpisodeWatches(history);
        Map<CompletionKey, DiaryEntryCreationResultDTO.CompletionDescriptor> newlyCompleted = new LinkedHashMap<>();
        for (VersionedCompletionScope versionedScope : scopes) {
            MediaReference reference = versionedScope.scope().reference();
            for (CompletedPass pass : completionCalculator.calculate(versionedScope.scope(), watches)) {
                CompletionKey key = new CompletionKey(reference, pass.watchNumber());
                if (!completedBefore.contains(key)) {
                    UUID contentId = contentIdsByReference.get(reference);
                    if (contentId == null) {
                        throw new IllegalStateException("Completed bulk scope has no local Content ID");
                    }
                    newlyCompleted.putIfAbsent(key,
                            new DiaryEntryCreationResultDTO.CompletionDescriptor(
                                    reference, contentId, pass));
                }
            }
        }
        return List.copyOf(newlyCompleted.values());
    }

    private List<EpisodeWatch> toEpisodeWatches(List<DiaryEntry> history) {
        return history.stream()
                .filter(entry -> entry.getContent().getType() == ContentType.EPISODE)
                .filter(entry -> entry.getContent().getSeasonNumber() != null
                        && entry.getContent().getEpisodeNumber() != null)
                .filter(entry -> entry.getWatchNumber() != null && entry.getWatchNumber() > 0)
                .map(entry -> new EpisodeWatch(
                        entry.getId(),
                        new EpisodeCoordinate(entry.getContent().getSeasonNumber(), entry.getContent().getEpisodeNumber()),
                        entry.getWatchNumber(),
                        entry.getWatchedDate(),
                        entry.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant(),
                        entry.getWatchedAt()))
                .toList();
    }

    private record CompletionKey(MediaReference content, int watchNumber) { }

    @Override
    @Transactional
    public DiaryEntryResponseDTO updateDiaryEntry(UUID userId, UUID diaryEntryId, DiaryEntryUpdateDTO diaryEntryUpdateDTO) {
        DiaryEntry entry = findOwnedEntry(userId, diaryEntryId);
        LocalDate watchedDate = diaryEntryUpdateDTO.watchedDate();
        List<UUID> companionIds = diaryEntryUpdateDTO.watchedWith() == null
                ? null
                : validateCompanions(userId, diaryEntryUpdateDTO.watchedWith());

        if (watchedDate != null) {
            assertWatchedDateNotInFuture(watchedDate);
            Content updatedContent = entry.getContent();
            assertWatchedDateNotBeforeRelease(watchedDate,
                    resolveReleaseDate(updatedContent.getType(), updatedContent.getTmdbId(), updatedContent.getSeriesTmdbId(),
                            updatedContent.getSeasonNumber(), updatedContent.getEpisodeNumber()));
        }
        if (diaryEntryUpdateDTO.watchedInTheater() != null) {
            assertWatchedInTheaterAllowed(entry.getContent().getType(), diaryEntryUpdateDTO.watchedInTheater());
        }

        userContentMutationLock.lock(userId);
        if (!diaryEntryRepository.existsById(diaryEntryId)) {
            throw new NotFoundException("Diary entry not found");
        }
        try {
            entityManager.refresh(entry);
        } catch (EntityNotFoundException e) {
            throw new NotFoundException("Diary entry not found");
        }
        if (!entry.getUser().getId().equals(userId)) {
            throw new NotFoundException("Diary entry not found");
        }

        if (diaryEntryUpdateDTO.comment() != null) {
            entry.setComment(diaryEntryUpdateDTO.comment());
        }
        if (diaryEntryUpdateDTO.score() != null) {
            entry.setScore(diaryEntryUpdateDTO.score());
        }
        if (watchedDate != null) {
            entry.setWatchedDate(watchedDate);
        }
        if (diaryEntryUpdateDTO.watchedInTheater() != null) {
            entry.setWatchedInTheater(diaryEntryUpdateDTO.watchedInTheater());
        }
        if (companionIds != null) {
            watchCompanionRepository.deleteByDiaryEntryId(entry.getId());
            saveCompanions(entry, companionIds);
        }

        entry.setIgnore(false);
        entry.setUpdatedAt(LocalDateTime.now());

        DiaryEntry saved = diaryEntryRepository.save(entry);
        markProjectionChanged(userId, saved.getContent());
        if (diaryEntryUpdateDTO.customPosterUrl() != null) {
            userContentPosterService.upsert(userId, saved.getContent().getId(), diaryEntryUpdateDTO.customPosterUrl());
        }
        boolean likedByMe = likeService.getLikedDiaryEntryIds(userId, List.of(saved.getId())).contains(saved.getId());
        List<UserPreviewDTO> watchedWith = loadWatchedWith(List.of(saved.getId())).getOrDefault(saved.getId(), List.of());
        Map<UUID, String> customPosterByContentId = loadPostersForOwner(userId, List.of(saved));
        return enrichDiaryEntryResponse(saved, likedByMe, watchedWith,
                customPosterByContentId.get(saved.getContent().getId()));
    }

    private DiaryEntryResponseDTO enrichDiaryEntryResponse(
            DiaryEntry entry, boolean likedByMe, long commentsCount,
            List<UserPreviewDTO> watchedWith, String customPosterUrl, ContentCardDTO card) {
        return enrichDiaryEntryResponse(entry, likedByMe, commentsCount, watchedWith, customPosterUrl, card, null, null);
    }

    private DiaryEntryResponseDTO enrichDiaryEntryResponse(
            DiaryEntry entry, boolean likedByMe, long commentsCount,
            List<UserPreviewDTO> watchedWith, String customPosterUrl, ContentCardDTO card,
            String seriesTitle, String seriesPosterPath) {
        return enrichDiaryEntryResponse(entry, likedByMe, commentsCount, watchedWith, customPosterUrl, card,
                seriesTitle, seriesPosterPath, null);
    }

    private DiaryEntryResponseDTO enrichDiaryEntryResponse(
            DiaryEntry entry, boolean likedByMe, long commentsCount,
            List<UserPreviewDTO> watchedWith, String customPosterUrl, ContentCardDTO card,
            String seriesTitle, String seriesPosterPath, String seriesCustomPosterUrl) {
        return diaryEntryMapper.diaryEntryToResponseDto(entry, likedByMe, watchedWith)
                .withCommentsCount(commentsCount)
                .withCustomPosterUrl(customPosterUrl)
                .withCard(card)
                .withSeriesTitle(seriesTitle)
                .withSeriesPosterPath(seriesPosterPath)
                .withSeriesCustomPosterUrl(seriesCustomPosterUrl);
    }

    private DiaryEntryResponseDTO enrichDiaryEntryResponse(
            DiaryEntry entry, boolean likedByMe, long commentsCount,
            List<UserPreviewDTO> watchedWith, String customPosterUrl) {
        return enrichDiaryEntryResponse(entry, likedByMe, commentsCount, watchedWith, customPosterUrl, null);
    }

    private DiaryEntryResponseDTO enrichDiaryEntryResponse(
            DiaryEntry entry, boolean likedByMe, List<UserPreviewDTO> watchedWith, String customPosterUrl) {
        return enrichDiaryEntryResponse(entry, likedByMe, 0L, watchedWith, customPosterUrl);
    }

    private Map<ContentCoordinate, ContentCardDTO> assembleDiaryCards(
            UUID viewerId, User target, Collection<DiaryEntry> entries) {
        List<ContentCardSpec> specs = new ArrayList<>(entries.stream()
                .map(DiaryEntry::getContent)
                .filter(content -> content != null && content.getType() != null)
                .map(content -> new ContentCardSpec(
                        ContentCoordinate.from(content), null, null, null, content.getRuntimeMinutes()))
                .toList());
        specs.addAll(entries.stream()
                .map(DiaryEntry::getContent)
                .filter(content -> content != null && content.getType() == ContentType.EPISODE)
                .map(Content::getSeriesTmdbId)
                .filter(seriesTmdbId -> seriesTmdbId != null && !seriesTmdbId.isBlank())
                .map(seriesTmdbId -> new ContentCardSpec(
                        new ContentCoordinate(ContentType.SERIES, seriesTmdbId, null, null, null),
                        null, null, null, null))
                .toList());
        specs = distinctCardSpecs(specs);
        if (specs.isEmpty()) {
            return Map.of();
        }
        Map<ContentCoordinate, ContentCardDTO> cards = contentCardAssembler.assemble(
                specs,
                new ContentCardContext(target.getPreferredLanguage(), target.getPreferredRegion(), target.getId(), viewerId),
                cardFields(true, viewerId));
        return cards == null ? Map.of() : cards;
    }

    private Set<ContentCardFieldSet> cardFields(boolean includeSocialMetadata, UUID viewerId) {
        EnumSet<ContentCardFieldSet> fields = EnumSet.of(ContentCardFieldSet.BASIC_METADATA, ContentCardFieldSet.STATS);
        if (includeSocialMetadata) {
            fields.add(ContentCardFieldSet.SOCIAL_METADATA);
        }
        if (viewerId != null) {
            fields.add(ContentCardFieldSet.VIEWER_STATE);
            fields.add(ContentCardFieldSet.WATCHLIST_PROGRESS);
        }
        return Set.copyOf(fields);
    }

    private ContentCardDTO cardFor(Content content, Map<ContentCoordinate, ContentCardDTO> cardsByCoordinate) {
        if (content == null || content.getType() == null) {
            return null;
        }
        return cardsByCoordinate.get(ContentCoordinate.from(content));
    }

    private String seriesPosterPathFor(Content content, Map<ContentCoordinate, ContentCardDTO> cardsByCoordinate) {
        ContentCardDTO seriesCard = seriesCardFor(content, cardsByCoordinate);
        return seriesCard == null ? null : seriesCard.posterPath();
    }

    private String seriesCustomPosterUrlFor(
            Content content, Map<ContentCoordinate, ContentCardDTO> cardsByCoordinate) {
        ContentCardDTO seriesCard = seriesCardFor(content, cardsByCoordinate);
        return seriesCard == null ? null : seriesCard.customPosterUrl();
    }

    private String seriesTitleFor(Content content, Map<ContentCoordinate, ContentCardDTO> cardsByCoordinate) {
        ContentCardDTO seriesCard = seriesCardFor(content, cardsByCoordinate);
        return seriesCard == null ? null : seriesCard.title();
    }

    private ContentCardDTO seriesCardFor(Content content, Map<ContentCoordinate, ContentCardDTO> cardsByCoordinate) {
        if (content == null || content.getType() != ContentType.EPISODE
                || content.getSeriesTmdbId() == null || content.getSeriesTmdbId().isBlank()) {
            return null;
        }
        return cardsByCoordinate.get(new ContentCoordinate(
                ContentType.SERIES, content.getSeriesTmdbId(), null, null, null));
    }

    private String customPosterUrl(
            DiaryEntry entry,
            Map<ContentCoordinate, ContentCardDTO> cardsByCoordinate,
            Map<UUID, String> fallbackPostersByContentId) {
        ContentCardDTO card = cardFor(entry.getContent(), cardsByCoordinate);
        if (card != null && card.customPosterUrl() != null) {
            return card.customPosterUrl();
        }
        return entry.getContent() == null
                ? null
                : fallbackPostersByContentId.get(entry.getContent().getId());
    }

    private Map<UUID, String> loadPostersForOwner(UUID ownerId, Collection<DiaryEntry> entries) {
        List<UUID> contentIds = entries.stream()
                .map(DiaryEntry::getContent)
                .filter(Objects::nonNull)
                .map(Content::getId)
                .distinct()
                .toList();
        return contentIds.isEmpty()
                ? Map.of()
                : userContentPosterService.findByUserAndContentIds(ownerId, contentIds);
    }

    private void assertWatchedInTheaterAllowed(ContentType contentType, Boolean watchedInTheater) {
        if (watchedInTheater != null && contentType != ContentType.MOVIE) {
            throw new BadRequestException("watchedInTheater can only be set for content of type MOVIE");
        }
    }

    private LocalDate effectiveWatchedDate(LocalDate watchedDate) {
        return watchedDate != null ? watchedDate : LocalDate.now();
    }

    private void assertWatchedDateNotInFuture(LocalDate watchedDate) {
        if (watchedDate != null && watchedDate.isAfter(LocalDate.now())) {
            throw new BadRequestException("watchedDate cannot be in the future");
        }
    }

    private void assertWatchedDateNotBeforeRelease(LocalDate watchedDate, LocalDate releaseDate) {
        if (watchedDate != null && releaseDate != null && watchedDate.isBefore(releaseDate)) {
            throw new BadRequestException("watchedDate cannot predate the content's release date (" + releaseDate + ")");
        }
    }

    private LocalDate resolveReleaseDate(ContentType type, String tmdbId, String seriesTmdbId, Integer seasonNumber,
            Integer episodeNumber) {
        return switch (type) {
            case MOVIE -> tmdbClient.getMovieFullDetails(tmdbId, TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE).toOptional()
                    .map(TmdbMovieFullDetails::releaseDate).map(this::parseTmdbDate).orElse(null);
            case EPISODE -> tmdbClient.getSeasonFullDetails(seriesTmdbId, seasonNumber, TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE)
                    .toOptional().map(season -> episodeAirDate(season, episodeNumber)).orElse(null);
            case SEASON, SERIES -> null;
        };
    }

    private record ResolvedContentRef(ContentRefCreationDTO content, boolean trustedRuntimeMinutes) {
    }

    private ResolvedContentRef resolveContentRefForCreation(UUID userId, DiaryEntryCreationDTO dto) {
        ContentRefCreationDTO content = dto.content();
        if (content.type() != ContentType.EPISODE && content.type() != ContentType.MOVIE) {
            return new ResolvedContentRef(content, false);
        }

        String language = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"))
                .getPreferredLanguage();

        if (content.type() == ContentType.EPISODE) {
            return withDerivedEpisodeFinaleFlags(content, dto.watchedDate(), language);
        }

        if (content.tmdbId() == null || content.tmdbId().isBlank()) {
            return new ResolvedContentRef(content, false);
        }
        assertWatchedDateNotBeforeRelease(dto.watchedDate(),
                resolveReleaseDate(ContentType.MOVIE, content.tmdbId(), null, null, null));
        return new ResolvedContentRef(content, false);
    }

    private ResolvedContentRef withDerivedEpisodeFinaleFlags(ContentRefCreationDTO dto, LocalDate watchedDate, String language) {
        if (dto.seriesTmdbId() == null || dto.seriesTmdbId().isBlank() || dto.seasonNumber() == null || dto.episodeNumber() == null) {
            return new ResolvedContentRef(dto, false);
        }

        Optional<TmdbSeasonFullDetails> seasonDetails = tmdbClient
                .getSeasonFullDetails(dto.seriesTmdbId(), dto.seasonNumber(), language).toOptional();
        if (seasonDetails.isEmpty()) {
            return new ResolvedContentRef(dto, false);
        }

        assertWatchedDateNotBeforeRelease(watchedDate, episodeAirDate(seasonDetails.get(), dto.episodeNumber()));

        Integer runtimeMinutes = episodeRuntimeMinutesFromTmdb(seasonDetails.get()).get(dto.episodeNumber());
        boolean trustedRuntimeMinutes = runtimeMinutes != null;

        int airedEpisodeCount = airedEpisodeCount(seasonDetails.get());
        if (airedEpisodeCount == 0) {
            return new ResolvedContentRef(withRuntimeMinutes(dto, runtimeMinutes), trustedRuntimeMinutes);
        }

        boolean isSeasonFinale = dto.episodeNumber() == airedEpisodeCount;
        Boolean seasonFinaleFlag = isSeasonFinale ? Boolean.TRUE : null;
        Boolean seriesFinaleFlag = isSeasonFinale
                ? deriveSeriesFinaleFlag(dto.seriesTmdbId(), dto.seasonNumber(), language, effectiveWatchedDate(watchedDate))
                : null;

        ContentRefCreationDTO resolved = new ContentRefCreationDTO(dto.tmdbId(), dto.type(), dto.seriesTmdbId(), dto.seasonNumber(),
                dto.episodeNumber(), seasonFinaleFlag, seriesFinaleFlag, runtimeMinutes, dto.genres(), dto.releaseYear(), dto.countries());
        return new ResolvedContentRef(resolved, trustedRuntimeMinutes);
    }

    private ContentRefCreationDTO withRuntimeMinutes(ContentRefCreationDTO dto, Integer runtimeMinutes) {
        return new ContentRefCreationDTO(dto.tmdbId(), dto.type(), dto.seriesTmdbId(), dto.seasonNumber(), dto.episodeNumber(),
                dto.isSeasonFinale(), dto.isSeriesFinale(), runtimeMinutes, dto.genres(), dto.releaseYear(), dto.countries());
    }

    private Boolean deriveSeriesFinaleFlag(String seriesTmdbId, Integer seasonNumber, String language, LocalDate cutoff) {
        return tmdbClient.getTvFullDetails(seriesTmdbId, language).toOptional()
                .map(series -> latestAiredSeasonNumber(series.seasons(), cutoff))
                .filter(latest -> latest >= 1 && seasonNumber != null && seasonNumber == latest)
                .map(latest -> Boolean.TRUE)
                .orElse(null);
    }

    private List<UUID> validateCompanions(UUID ownerId, List<UUID> companionIds) {
        if (companionIds == null || companionIds.isEmpty()) {
            return List.of();
        }

        List<UUID> distinct = companionIds.stream().distinct().toList();
        for (UUID companionId : distinct) {
            if (companionId.equals(ownerId)) {
                throw new BadRequestException("watchedWith cannot include yourself");
            }
            if (!followerRepository.existsByFollowerIdAndFollowedIdAndStatus(ownerId, companionId, FollowStatus.ACCEPTED)) {
                throw new BadRequestException("watchedWith can only include users you follow");
            }
        }
        return distinct;
    }

    private void saveCompanions(DiaryEntry entry, List<UUID> companionIds) {
        if (companionIds == null || companionIds.isEmpty()) {
            return;
        }

        LocalDateTime now = LocalDateTime.now();
        List<WatchCompanion> companions = companionIds.stream()
                .map(companionId -> WatchCompanion.builder()
                        .diaryEntry(entry)
                        .user(userRepository.getReferenceById(companionId))
                        .createdAt(now)
                        .build())
                .toList();
        watchCompanionRepository.saveAll(companions);
    }

    private Map<UUID, List<UserPreviewDTO>> loadWatchedWith(List<UUID> diaryEntryIds) {
        if (diaryEntryIds.isEmpty()) {
            return Map.of();
        }
        return watchCompanionRepository.findByDiaryEntryIdIn(diaryEntryIds).stream()
                .collect(Collectors.groupingBy(wc -> wc.getDiaryEntry().getId(),
                        Collectors.mapping(wc -> userMapper.userToUserPreviewDto(wc.getUser()), Collectors.toList())));
    }

    @Override
    @Transactional
    public void deleteDiaryEntry(UUID userId, UUID diaryEntryId) {
        userContentMutationLock.lock(userId);
        DiaryEntry entry = findOwnedEntry(userId, diaryEntryId);
        diaryEntryRepository.delete(entry);
        diaryEntryRepository.flush();
        importLedger.markDeletedByTarget(userId, "DIARY_ENTRY", entry.getId());
        markProjectionChanged(userId, entry.getContent());
    }

    @Override
    @Transactional
    public void deleteAllDiaryEntriesForSeries(UUID userId, String seriesTmdbId) {
        userContentMutationLock.lock(userId);
        List<DiaryEntry> allEntries = diaryEntryRepository.findEpisodeEntriesBySeriesForUser(userId, seriesTmdbId);
        List<ImportedWatchAssertion> assertions = importedWatchAssertionRepository
                .findByUserIdAndSeriesTmdbId(userId, seriesTmdbId);

        deleteWatchHistory(userId, seriesTmdbId, allEntries, assertions);
    }

    @Override
    @Transactional
    public void deleteDiaryEntriesForSeason(UUID userId, String seriesTmdbId, int seasonNumber) {
        if (seriesTmdbId.isBlank() || seriesTmdbId.length() > 20 || seasonNumber < 0) {
            throw new BadRequestException("A non-blank seriesTmdbId and a non-negative seasonNumber are required");
        }
        String tmdbId = seriesTmdbId.trim();
        userContentMutationLock.lock(userId);
        List<DiaryEntry> entries = diaryEntryRepository.findEpisodeEntriesByUserIdAndSeriesTmdbIdAndSeasonNumber(
                userId, tmdbId, seasonNumber);
        List<ImportedWatchAssertion> assertions = importedWatchAssertionRepository.findByUserIdAndSeason(
                userId, tmdbId, seasonNumber);
        deleteWatchHistory(userId, tmdbId, entries, assertions);
    }

    @Override
    @Transactional
    public void deleteDiaryEntries(UUID userId, List<UUID> ids) {
        Set<UUID> requestedIds = Set.copyOf(ids);
        userContentMutationLock.lock(userId);
        List<DiaryEntry> entries = diaryEntryRepository.findOwnedEntriesWithContent(userId, requestedIds);
        if (entries.size() != requestedIds.size()) {
            throw new NotFoundException("Diary entry not found");
        }
        deleteDiaryEvents(userId, entries);
        entries.stream().map(DiaryEntry::getContent).filter(content -> content.getType() == ContentType.EPISODE)
                .map(Content::getSeriesTmdbId).filter(Objects::nonNull).distinct().sorted()
                .forEach(seriesTmdbId -> diaryProjectionInvalidator.markSeriesChanged(userId, seriesTmdbId));
    }

    private void deleteWatchHistory(UUID userId, String seriesTmdbId,
            List<DiaryEntry> entries, List<ImportedWatchAssertion> assertions) {
        deleteDiaryEvents(userId, entries);
        if (!assertions.isEmpty()) {
            List<UUID> ids = assertions.stream().map(ImportedWatchAssertion::getId).toList();
            importedWatchAssertionRepository.deleteAllByIdInBatch(ids);
            importLedger.markDeletedByTargets(userId, "IMPORTED_WATCH_ASSERTION", ids);
        }
        if (!entries.isEmpty() || !assertions.isEmpty()) {
            diaryProjectionInvalidator.markSeriesChanged(userId, seriesTmdbId);
        }
    }

    private void deleteDiaryEvents(UUID userId, List<DiaryEntry> entries) {
        if (!entries.isEmpty()) {
            List<UUID> ids = entries.stream().map(DiaryEntry::getId).toList();
            diaryEntryRepository.deleteAllByIdInBatch(ids);
            importLedger.markDeletedByTargets(userId, "DIARY_ENTRY", ids);
        }
    }

    private void markProjectionChanged(UUID userId, Content content) {
        if (content.getType() == ContentType.EPISODE && content.getSeriesTmdbId() != null) {
            diaryProjectionInvalidator.markSeriesChanged(userId, content.getSeriesTmdbId());
        }
    }

    static final int MAX_BULK_EPISODES = 2000;

    private record EpisodeKey(Integer seasonNumber, Integer episodeNumber) {
    }

    private record BulkPassPlan(int targetWatchNumber, Set<EpisodeKey> existingTargetEpisodes) {
        private BulkPassPlan {
            existingTargetEpisodes = Set.copyOf(existingTargetEpisodes);
        }

        private boolean needsEpisode(EpisodeKey key) {
            return !existingTargetEpisodes.contains(key);
        }
    }

    private record SeriesFinaleLookup(
            int finaleSeasonNumber,
            TmdbLookupResult<TmdbTvFullDetails> seriesLookup) {
    }

    private void bulkLogSeason(UUID userId, String seriesTmdbId, Integer seasonNumber, Boolean isSeriesFinale,
            Integer explicitFinaleEpisodeNumber, LocalDate watchedDate, LocalDate cutoff,
            List<WatchMutationResult> created, List<DiaryEntryCreationResultDTO.CompletionDescriptor> completions,
            ContentType requestedType, List<UUID> companionIds, String region, String language) {
        TmdbLookupResult<TmdbSeasonFullDetails> seasonLookup = fetchSeasonLookup(seriesTmdbId, seasonNumber, language);
        TmdbSeasonFullDetails seasonDetails = seasonLookup.toOptional().orElseThrow(this::tmdbUnavailable);
        int finaleEpisodeNumber = resolveSeasonFinaleEpisodeNumber(seriesTmdbId, seasonNumber, explicitFinaleEpisodeNumber,
                seasonDetails, cutoff);
        if (finaleEpisodeNumber > MAX_BULK_EPISODES && finaleEpisodeNumber > realSeasonEpisodeCount(seasonDetails)) {
            throw new BadRequestException("Season has more than " + MAX_BULK_EPISODES
                    + " episodes, exceeding the bulk log limit, and the requested episode count could not be verified against TMDB");
        }

        List<Integer> episodeNumbers = bulkEpisodeNumbers(seasonDetails, finaleEpisodeNumber, cutoff);
        Map<Integer, List<Integer>> episodeNumbersBySeason = Map.of(seasonNumber, episodeNumbers);
        Map<Integer, Integer> finaleEpisodeNumbersBySeason = Map.of(seasonNumber, finaleEpisodeNumber);
        Map<Integer, Map<Integer, Integer>> runtimesBySeason = Map.of(
                seasonNumber, episodeRuntimeMinutesFromTmdb(seasonDetails));
        Map<Integer, Boolean> seriesFinaleBySeason = new LinkedHashMap<>();
        seriesFinaleBySeason.put(seasonNumber, isSeriesFinale);
        Map<EpisodeKey, ContentRefDTO> episodeReferences = resolveBulkEpisodeReferences(
                seriesTmdbId, episodeNumbersBySeason, finaleEpisodeNumbersBySeason,
                runtimesBySeason, seriesFinaleBySeason);
        Map<MediaReference, UUID> contentIdsByReference = resolveBulkCompletionReferences(
                seriesTmdbId, episodeNumbersBySeason, finaleEpisodeNumbersBySeason, episodeReferences);

        List<VersionedCompletionScope> completionScopes = new ArrayList<>();
        if (seasonNumber > 0) {
            TmdbLookupResult<TmdbTvFullDetails> seriesLookup = tmdbClient.getTvFullDetails(seriesTmdbId, language);
            Instant loadedAt = Instant.now();
            boolean isSeriesFinaleSeason = Boolean.TRUE.equals(isSeriesFinale)
                    || contentRepository.findBySeriesTmdbIdAndTypeAndIsSeriesFinaleTrue(
                            seriesTmdbId, ContentType.SEASON)
                            .map(Content::getSeasonNumber)
                            .filter(seasonNumber::equals)
                            .isPresent();
            CalendarScheduleLookup preparedLookup = calendarScheduleProvider.prepareSeason(
                    seriesTmdbId, seasonNumber, region, language, seasonLookup, seriesLookup);
            CalendarScheduleBatch preparedSeason = null;
            if (preparedLookup == null) {
                completionScopes.add(completionScopeLoader.load(
                        MediaReference.season(seriesTmdbId, seasonNumber), region, language, loadedAt));
            } else {
                if (!(preparedLookup instanceof CalendarScheduleLookup.Found found)
                        || found.batch() == null) {
                    throw tmdbUnavailable();
                }
                preparedSeason = found.batch();
                completionScopes.add(completionScopeLoader.loadPrepared(
                        MediaReference.season(seriesTmdbId, seasonNumber), region, language, loadedAt, preparedSeason));
                if (preparedSeason.origin() == TmdbLookupOrigin.REMOTE) {
                    calendarScheduleSynchronizer.synchronize(preparedSeason, loadedAt);
                }
            }
            if (isSeriesFinaleSeason) {
                CalendarScheduleLookup preparedSeriesLookup = preparedSeason == null ? null
                        : calendarScheduleProvider.loadSeriesPrepared(
                                seriesTmdbId, region, language, seriesLookup, Map.of(seasonNumber, seasonLookup));
                if (preparedSeriesLookup instanceof CalendarScheduleLookup.FoundSeries foundSeries) {
                    completionScopes.add(completionScopeLoader.loadPreparedSeries(
                            MediaReference.series(seriesTmdbId), region, language, loadedAt, foundSeries.schedule()));
                    calendarScheduleSynchronizer.synchronizeSeries(foundSeries.schedule(), loadedAt);
                } else if (preparedSeriesLookup == null) {
                    completionScopes.add(completionScopeLoader.load(
                            MediaReference.series(seriesTmdbId), region, language, loadedAt));
                } else {
                    throw tmdbUnavailable();
                }
            }
        }

        userContentMutationLock.lock(userId);

        List<DiaryEntry> priorHistory = diaryEntryRepository.findEpisodeEntriesBySeriesForUser(userId, seriesTmdbId);
        Set<CompletionKey> completedBefore = completedPassKeys(completionScopes, priorHistory);
        BulkPassPlan passPlan = buildBulkPassPlan(
                episodeNumbers.stream().map(episodeNumber -> new EpisodeKey(seasonNumber, episodeNumber)).toList(),
                diaryEntryRepository.findEpisodeEntriesByUserIdAndSeriesTmdbIdAndSeasonNumber(userId, seriesTmdbId, seasonNumber));
        for (int episodeNumber : episodeNumbers) {
            WatchMutationResult event = bulkLogEpisode(userId, seriesTmdbId, seasonNumber, episodeNumber,
                    watchedDate, requestedType, companionIds,
                    episodeReferences.get(new EpisodeKey(seasonNumber, episodeNumber)), passPlan);
            if (event != null && event.inserted()) {
                created.add(event);
            }
        }
        List<DiaryEntry> updatedHistory = diaryEntryRepository.findEpisodeEntriesBySeriesForUser(userId, seriesTmdbId);
        completions.addAll(newCompletionDescriptors(
                completionScopes, updatedHistory, completedBefore, contentIdsByReference));
    }

    private BulkPassPlan buildBulkPassPlan(List<EpisodeKey> eligibleEpisodes, List<DiaryEntry> history) {
        Set<EpisodeKey> eligibleEpisodeSet = Set.copyOf(eligibleEpisodes);
        Map<Integer, Set<EpisodeKey>> episodesByWatchNumber = history.stream()
                .filter(entry -> entry.getWatchNumber() != null && entry.getWatchNumber() > 0)
                .collect(Collectors.groupingBy(DiaryEntry::getWatchNumber,
                        Collectors.mapping(this::episodeKey, Collectors.toSet())));
        int maximumWatchNumber = episodesByWatchNumber.keySet().stream().mapToInt(Integer::intValue).max().orElse(0);
        int targetWatchNumber = 1;
        while (targetWatchNumber <= maximumWatchNumber
                && episodesByWatchNumber.getOrDefault(targetWatchNumber, Set.of()).containsAll(eligibleEpisodeSet)) {
            targetWatchNumber++;
        }
        Set<EpisodeKey> existingTargetEpisodes = episodesByWatchNumber.getOrDefault(targetWatchNumber, Set.of());
        return new BulkPassPlan(targetWatchNumber, existingTargetEpisodes);
    }

    private EpisodeKey episodeKey(DiaryEntry entry) {
        Content content = entry.getContent();
        return new EpisodeKey(content.getSeasonNumber(), content.getEpisodeNumber());
    }

    private TmdbSeasonFullDetails fetchSeasonDetails(String seriesTmdbId, Integer seasonNumber, String language) {
        return fetchSeasonLookup(seriesTmdbId, seasonNumber, language).toOptional().orElseThrow(this::tmdbUnavailable);
    }

    private TmdbLookupResult<TmdbSeasonFullDetails> fetchSeasonLookup(
            String seriesTmdbId, Integer seasonNumber, String language) {
        return tmdbClient.getSeasonFullDetails(seriesTmdbId, seasonNumber, language);
    }

    private Map<Integer, Integer> episodeRuntimeMinutesFromTmdb(TmdbSeasonFullDetails season) {
        if (season.episodes() == null) {
            return Map.of();
        }
        return season.episodes().stream()
                .filter(episode -> episode.episodeNumber() != null && episode.runtime() != null)
                .collect(Collectors.toMap(TmdbEpisodeSummary::episodeNumber, TmdbEpisodeSummary::runtime, (a, b) -> a));
    }

    private LocalDate episodeAirDate(TmdbSeasonFullDetails season, Integer episodeNumber) {
        if (season.episodes() == null) {
            return null;
        }
        return season.episodes().stream()
                .filter(episode -> Objects.equals(episodeNumber, episode.episodeNumber()))
                .map(TmdbEpisodeSummary::airDate)
                .map(this::parseTmdbDate)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    private int realSeasonEpisodeCount(TmdbSeasonFullDetails season) {
        return season.episodes() == null ? 0 : season.episodes().size();
    }

    private int airedEpisodeCount(TmdbSeasonFullDetails season) {
        return airedEpisodeNumbers(season, LocalDate.now()).size();
    }

    private List<Integer> airedEpisodeNumbers(TmdbSeasonFullDetails season, LocalDate cutoff) {
        if (season.episodes() == null) {
            return List.of();
        }
        return season.episodes().stream()
                .filter(episode -> episode.episodeNumber() != null && episode.episodeNumber() > 0)
                .filter(episode -> {
                    LocalDate airDate = parseTmdbDate(episode.airDate());
                    return airDate != null && !airDate.isAfter(cutoff);
                })
                .map(TmdbEpisodeSummary::episodeNumber)
                .distinct()
                .sorted()
                .toList();
    }

    private List<Integer> bulkEpisodeNumbers(TmdbSeasonFullDetails season, int finaleEpisodeNumber, LocalDate cutoff) {
        List<Integer> airedEpisodeNumbers = airedEpisodeNumbers(season, cutoff);
        if (airedEpisodeNumbers.isEmpty()) {
            return IntStream.rangeClosed(1, finaleEpisodeNumber).boxed().toList();
        }
        return airedEpisodeNumbers.stream()
                .filter(episodeNumber -> episodeNumber <= finaleEpisodeNumber)
                .toList();
    }

    private boolean hasParseableEpisodeAirDates(TmdbSeasonFullDetails season) {
        return season.episodes() != null && season.episodes().stream()
                .map(TmdbEpisodeSummary::airDate)
                .map(this::parseTmdbDate)
                .anyMatch(Objects::nonNull);
    }

    private boolean isEpisodeReleasedByCutoff(TmdbSeasonFullDetails season, Integer episodeNumber, LocalDate cutoff) {
        if (episodeNumber == null) {
            return false;
        }
        LocalDate airDate = episodeAirDate(season, episodeNumber);
        return airDate != null && !airDate.isAfter(cutoff);
    }

    private LocalDate parseTmdbDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeException e) {
            return null;
        }
    }

    private TmdbUnavailableException tmdbUnavailable() {
        return new TmdbUnavailableException("TMDB is currently unavailable");
    }

    private int resolveSeasonFinaleEpisodeNumber(String seriesTmdbId, Integer seasonNumber, Integer explicitFinaleEpisodeNumber,
            TmdbSeasonFullDetails seasonDetails, LocalDate cutoff) {
        Optional<Content> existingFinale = contentRepository
                .findBySeriesTmdbIdAndSeasonNumberAndTypeAndIsSeasonFinaleTrue(seriesTmdbId, seasonNumber, ContentType.EPISODE);
        boolean hasParseableEpisodeDates = hasParseableEpisodeAirDates(seasonDetails);
        List<Integer> airedEpisodeNumbers = airedEpisodeNumbers(seasonDetails, cutoff);
        if (existingFinale.isPresent()) {
            Integer existingEpisodeNumber = existingFinale.get().getEpisodeNumber();
            LocalDate existingAirDate = episodeAirDate(seasonDetails, existingEpisodeNumber);
            if (existingEpisodeNumber != null
                    && (isEpisodeReleasedByCutoff(seasonDetails, existingEpisodeNumber, cutoff)
                    || (!hasParseableEpisodeDates && existingAirDate == null))) {
                if (!airedEpisodeNumbers.isEmpty()) {
                    int latestAiredEpisodeNumber = airedEpisodeNumbers.get(airedEpisodeNumbers.size() - 1);
                    return Math.max(existingEpisodeNumber, latestAiredEpisodeNumber);
                }
                return existingEpisodeNumber;
            }
        }

        if (!airedEpisodeNumbers.isEmpty()) {
            return airedEpisodeNumbers.get(airedEpisodeNumbers.size() - 1);
        }
        if (hasParseableEpisodeDates) {
            throw new BadRequestException("No episodes in season " + seasonNumber + " have been released by " + cutoff);
        }

        if (explicitFinaleEpisodeNumber == null) {
            throw new BadRequestException("finaleEpisodeNumber is required when season " + seasonNumber + " has no known finale episode yet");
        }
        if (explicitFinaleEpisodeNumber < 1) {
            throw new BadRequestException("finaleEpisodeNumber for season " + seasonNumber + " must be greater than or equal to 1");
        }
        int realSeasonEpisodeCount = realSeasonEpisodeCount(seasonDetails);
        if (realSeasonEpisodeCount > 0 && explicitFinaleEpisodeNumber > realSeasonEpisodeCount) {
            throw new BadRequestException("finaleEpisodeNumber for season " + seasonNumber + " exceeds the " + realSeasonEpisodeCount
                    + " episodes known by TMDB for this season");
        }
        return explicitFinaleEpisodeNumber;
    }

    private WatchMutationResult bulkLogEpisode(UUID userId, String seriesTmdbId, Integer seasonNumber, int episodeNumber,
            LocalDate watchedDate, ContentType requestedType, List<UUID> companionIds, ContentRefDTO episodeRef,
            BulkPassPlan passPlan) {
        EpisodeKey episodeKey = new EpisodeKey(seasonNumber, episodeNumber);
        if (!passPlan.needsEpisode(episodeKey)) {
            return null;
        }
        ContentRefDTO resolvedReference = Objects.requireNonNull(episodeRef,
                "Bulk episode references must be resolved before acquiring the content-state lock");
        WatchMutationResult mutation = diaryWatchCommandService.recordPrepared(userId, new WatchEventCommand(
                MediaReference.episode(seriesTmdbId, seasonNumber, episodeNumber), watchedDate, passPlan.targetWatchNumber(),
                null, null, null, companionIds, null));
        if (mutation.inserted() && isBelowRequestedLevel(ContentType.EPISODE, requestedType)) {
            diaryEntryRepository.findById(mutation.diaryEntryId()).ifPresent(entry -> entry.setIgnore(true));
        }
        return mutation;
    }

    private ContentRefDTO resolveBulkEpisodeReference(String seriesTmdbId, Integer seasonNumber, int episodeNumber,
            Boolean isSeasonFinale, Boolean isSeriesFinale, Integer runtimeMinutes) {
        boolean requestedSeasonFinale = Boolean.TRUE.equals(isSeasonFinale);
        boolean matchesKnownGlobalSeasonFinale = !requestedSeasonFinale || contentRepository
                .findBySeriesTmdbIdAndSeasonNumberAndTypeAndIsSeasonFinaleTrue(seriesTmdbId, seasonNumber, ContentType.EPISODE)
                .map(Content::getEpisodeNumber)
                .map(existingEpisodeNumber -> existingEpisodeNumber == episodeNumber)
                .orElse(true);
        boolean matchesKnownGlobalSeriesFinale = !Boolean.TRUE.equals(isSeriesFinale) || contentRepository
                .findBySeriesTmdbIdAndTypeAndIsSeriesFinaleTrue(seriesTmdbId, ContentType.SEASON)
                .map(Content::getSeasonNumber)
                .map(existingSeasonNumber -> existingSeasonNumber == seasonNumber)
                .orElse(true);
        Boolean seasonFinaleFlag = requestedSeasonFinale && matchesKnownGlobalSeasonFinale ? Boolean.TRUE : null;
        Boolean seriesFinaleFlag = requestedSeasonFinale && matchesKnownGlobalSeasonFinale && matchesKnownGlobalSeriesFinale
                && Boolean.TRUE.equals(isSeriesFinale)
                ? Boolean.TRUE : null;
        return contentService.getOrCreateReference(new ContentRefCreationDTO(
                null, ContentType.EPISODE, seriesTmdbId, seasonNumber, episodeNumber,
                seasonFinaleFlag, seriesFinaleFlag, runtimeMinutes, null), true);
    }

    private Map<EpisodeKey, ContentRefDTO> resolveBulkEpisodeReferences(
            String seriesTmdbId,
            Map<Integer, List<Integer>> episodeNumbersBySeason,
            Map<Integer, Integer> finaleEpisodeNumbersBySeason,
            Map<Integer, Map<Integer, Integer>> runtimesBySeason,
            Map<Integer, Boolean> seriesFinaleBySeason) {
        Map<EpisodeKey, ContentRefDTO> references = new LinkedHashMap<>();
        episodeNumbersBySeason.forEach((seasonNumber, episodeNumbers) -> {
            int finaleEpisodeNumber = finaleEpisodeNumbersBySeason.get(seasonNumber);
            Map<Integer, Integer> runtimes = runtimesBySeason.getOrDefault(seasonNumber, Map.of());
            for (int episodeNumber : episodeNumbers) {
                references.put(new EpisodeKey(seasonNumber, episodeNumber), resolveBulkEpisodeReference(
                        seriesTmdbId, seasonNumber, episodeNumber,
                        episodeNumber == finaleEpisodeNumber ? Boolean.TRUE : null,
                        seriesFinaleBySeason.get(seasonNumber), runtimes.get(episodeNumber)));
            }
        });
        return references;
    }

    private Map<MediaReference, UUID> resolveBulkCompletionReferences(
            String seriesTmdbId,
            Map<Integer, List<Integer>> episodeNumbersBySeason,
            Map<Integer, Integer> finaleEpisodeNumbersBySeason,
            Map<EpisodeKey, ContentRefDTO> episodeReferences) {
        Map<MediaReference, UUID> contentIdsByReference = new LinkedHashMap<>();
        ContentRefDTO series = contentService.getOrCreateReference(new ContentRefCreationDTO(
                seriesTmdbId, ContentType.SERIES, null, null, null, null, null));
        contentIdsByReference.put(MediaReference.series(seriesTmdbId), series.id());
        episodeNumbersBySeason.forEach((seasonNumber, episodeNumbers) -> {
            Integer finaleEpisodeNumber = finaleEpisodeNumbersBySeason.get(seasonNumber);
            ContentRefDTO finaleEpisode = finaleEpisodeNumber == null
                    ? null
                    : episodeReferences.get(new EpisodeKey(seasonNumber, finaleEpisodeNumber));
            Boolean isSeriesFinale = finaleEpisode == null ? null : finaleEpisode.isSeriesFinale();
            ContentRefDTO season = contentService.getOrCreateReference(new ContentRefCreationDTO(
                    null, ContentType.SEASON, seriesTmdbId, seasonNumber, null, null, isSeriesFinale));
            contentIdsByReference.put(MediaReference.season(seriesTmdbId, seasonNumber), season.id());
        });
        return Map.copyOf(contentIdsByReference);
    }

    private void resolveCompletionReferencesBeforeLock(Content content) {
        if (content.getType() == ContentType.EPISODE) {
            Optional<Content> finaleEpisode = contentRepository
                    .findBySeriesTmdbIdAndSeasonNumberAndTypeAndIsSeasonFinaleTrue(
                            content.getSeriesTmdbId(), content.getSeasonNumber(), ContentType.EPISODE);
            if (finaleEpisode.isEmpty()) {
                return;
            }
            Boolean isSeriesFinale = finaleEpisode.get().getIsSeriesFinale();
            contentService.getOrCreateReference(new ContentRefCreationDTO(
                    null, ContentType.SEASON, content.getSeriesTmdbId(), content.getSeasonNumber(), null,
                    null, isSeriesFinale));
            if (Boolean.TRUE.equals(isSeriesFinale)
                    || contentRepository.findBySeriesTmdbIdAndTypeAndIsSeriesFinaleTrue(
                            content.getSeriesTmdbId(), ContentType.SEASON).isPresent()) {
                contentService.getOrCreateReference(new ContentRefCreationDTO(
                        content.getSeriesTmdbId(), ContentType.SERIES, null, null, null, null, null));
            }
        } else if (content.getType() == ContentType.SEASON) {
            contentService.getOrCreateReference(new ContentRefCreationDTO(
                    content.getSeriesTmdbId(), ContentType.SERIES, null, null, null, null, null));
        }
    }

    private void bulkLogSeries(UUID userId, String seriesTmdbId, Integer explicitFinaleSeasonNumber,
            Map<Integer, Integer> seasonFinaleEpisodeNumbers, LocalDate watchedDate, LocalDate cutoff,
            List<WatchMutationResult> created, List<DiaryEntryCreationResultDTO.CompletionDescriptor> completions,
            List<UUID> companionIds, String region, String language) {
        SeriesFinaleLookup finaleLookup = resolveSeriesFinaleSeasonNumber(
                seriesTmdbId, explicitFinaleSeasonNumber, cutoff, language);
        int finaleSeasonNumber = finaleLookup.finaleSeasonNumber();
        TmdbLookupResult<TmdbTvFullDetails> seriesLookup = finaleLookup.seriesLookup();

        Map<Integer, TmdbSeasonFullDetails> seasonDetailsByNumber = new LinkedHashMap<>();
        Map<Integer, TmdbLookupResult<TmdbSeasonFullDetails>> seasonLookupsByNumber = new LinkedHashMap<>();
        Map<Integer, Integer> finaleEpisodeNumbersBySeason = new LinkedHashMap<>();
        Map<Integer, List<Integer>> episodeNumbersBySeason = new LinkedHashMap<>();
        int totalEpisodes = 0;
        for (int seasonNumber = 1; seasonNumber <= finaleSeasonNumber; seasonNumber++) {
            TmdbLookupResult<TmdbSeasonFullDetails> seasonLookup = fetchSeasonLookup(seriesTmdbId, seasonNumber, language);
            TmdbSeasonFullDetails seasonDetails = seasonLookup.toOptional().orElseThrow(this::tmdbUnavailable);
            seasonLookupsByNumber.put(seasonNumber, seasonLookup);
            seasonDetailsByNumber.put(seasonNumber, seasonDetails);
            int finaleEpisodeNumber = resolveSeasonFinaleEpisodeNumber(seriesTmdbId, seasonNumber,
                    explicitFinaleEpisodeNumberFor(seasonFinaleEpisodeNumbers, seasonNumber), seasonDetails, cutoff);
            finaleEpisodeNumbersBySeason.put(seasonNumber, finaleEpisodeNumber);
            List<Integer> episodeNumbers = bulkEpisodeNumbers(seasonDetails, finaleEpisodeNumber, cutoff);
            episodeNumbersBySeason.put(seasonNumber, episodeNumbers);
            totalEpisodes += episodeNumbers.size();
        }
        if (totalEpisodes > MAX_BULK_EPISODES) {
            TmdbTvFullDetails series = seriesLookup.toOptional().orElseThrow(this::tmdbUnavailable);
            Integer realEpisodeCount = series.numberOfEpisodes();
            if (realEpisodeCount == null || totalEpisodes > realEpisodeCount) {
                throw new BadRequestException("Series has more than " + MAX_BULK_EPISODES
                        + " episodes, exceeding the bulk log limit, and the requested episode count could not be verified against TMDB");
            }
        }

        Map<Integer, Map<Integer, Integer>> runtimesBySeason = new LinkedHashMap<>();
        seasonDetailsByNumber.forEach((seasonNumber, details) ->
                runtimesBySeason.put(seasonNumber, episodeRuntimeMinutesFromTmdb(details)));
        Map<Integer, Boolean> seriesFinaleBySeason = new LinkedHashMap<>();
        for (int seasonNumber = 1; seasonNumber <= finaleSeasonNumber; seasonNumber++) {
            seriesFinaleBySeason.put(seasonNumber, seasonNumber == finaleSeasonNumber);
        }
        Map<EpisodeKey, ContentRefDTO> episodeReferences = resolveBulkEpisodeReferences(
                seriesTmdbId, episodeNumbersBySeason, finaleEpisodeNumbersBySeason,
                runtimesBySeason, seriesFinaleBySeason);
        Map<MediaReference, UUID> contentIdsByReference = resolveBulkCompletionReferences(
                seriesTmdbId, episodeNumbersBySeason, finaleEpisodeNumbersBySeason, episodeReferences);

        List<VersionedCompletionScope> completionScopes = new ArrayList<>();
        Instant loadedAt = Instant.now();
        CalendarScheduleLookup preparedSeriesLookup = calendarScheduleProvider.loadSeriesPrepared(
                seriesTmdbId, region, language, seriesLookup, seasonLookupsByNumber);
        CalendarSeriesSchedule preparedSeries = preparedSeriesLookup instanceof CalendarScheduleLookup.FoundSeries found
                ? found.schedule() : null;
        if (preparedSeries != null) {
            completionScopes.add(completionScopeLoader.loadPreparedSeries(
                    MediaReference.series(seriesTmdbId), region, language, loadedAt, preparedSeries));
            calendarScheduleSynchronizer.synchronizeSeries(preparedSeries, loadedAt);
            Map<Integer, CalendarScheduleBatch> preparedSeasons = preparedSeries.seasons().stream()
                    .filter(season -> season.schedule().seasonNumber() <= finaleSeasonNumber)
                    .collect(Collectors.toMap(season -> season.schedule().seasonNumber(), season -> new CalendarScheduleBatch(
                            preparedSeries.key(), season.origin(), loadedAt, null, season.schedule(),
                            season.expectedEpisodeCount())));
            Map<Integer, VersionedCompletionScope> confirmedSeasons = completionScopeLoader.confirmPreparedCachedSeasons(
                    seriesTmdbId, region, language, loadedAt, preparedSeasons);
            for (int seasonNumber = 1; seasonNumber <= finaleSeasonNumber; seasonNumber++) {
                VersionedCompletionScope confirmed = confirmedSeasons.get(seasonNumber);
                if (confirmed != null) {
                    completionScopes.add(confirmed);
                    continue;
                }
                CalendarScheduleBatch preparedSeason = preparedSeasons.get(seasonNumber);
                if (preparedSeason == null) {
                    completionScopes.add(completionScopeLoader.load(
                            MediaReference.season(seriesTmdbId, seasonNumber), region, language, loadedAt));
                    continue;
                }
                completionScopes.add(completionScopeLoader.loadPrepared(
                        MediaReference.season(seriesTmdbId, seasonNumber), region, language, loadedAt, preparedSeason));
            }
        } else if (preparedSeriesLookup == null) {
            completionScopes.add(completionScopeLoader.load(
                    MediaReference.series(seriesTmdbId), region, language, loadedAt));
            for (int seasonNumber = 1; seasonNumber <= finaleSeasonNumber; seasonNumber++) {
                completionScopes.add(completionScopeLoader.load(
                        MediaReference.season(seriesTmdbId, seasonNumber), region, language, loadedAt));
            }
        } else {
            if (preparedSeriesLookup instanceof CalendarScheduleLookup.NotFound notFound) {
                if (notFound.seasonNumber() != null) {
                    throw new NotFoundException("Season " + notFound.seasonNumber() + " was not found");
                }
                throw new NotFoundException("Series was not found");
            }
            throw tmdbUnavailable();
        }

        userContentMutationLock.lock(userId);

        List<DiaryEntry> priorHistory = diaryEntryRepository.findEpisodeEntriesBySeriesForUser(userId, seriesTmdbId);
        Set<CompletionKey> completedBefore = completedPassKeys(completionScopes, priorHistory);
        List<EpisodeKey> eligibleEpisodes = episodeNumbersBySeason.entrySet().stream()
                .flatMap(entry -> entry.getValue().stream().map(episodeNumber -> new EpisodeKey(entry.getKey(), episodeNumber)))
                .toList();
        BulkPassPlan passPlan = buildBulkPassPlan(
                eligibleEpisodes,
                priorHistory);

        for (int seasonNumber = 1; seasonNumber <= finaleSeasonNumber; seasonNumber++) {
            for (int episodeNumber : episodeNumbersBySeason.get(seasonNumber)) {
                WatchMutationResult event = bulkLogEpisode(userId, seriesTmdbId, seasonNumber, episodeNumber,
                        watchedDate, ContentType.SERIES, companionIds,
                        episodeReferences.get(new EpisodeKey(seasonNumber, episodeNumber)), passPlan);
                if (event != null && event.inserted()) {
                    created.add(event);
                }
            }
        }
        List<DiaryEntry> updatedHistory = diaryEntryRepository.findEpisodeEntriesBySeriesForUser(userId, seriesTmdbId);
        completions.addAll(newCompletionDescriptors(
                completionScopes, updatedHistory, completedBefore, contentIdsByReference));
    }

    private Integer explicitFinaleEpisodeNumberFor(Map<Integer, Integer> seasonFinaleEpisodeNumbers, int seasonNumber) {
        return seasonFinaleEpisodeNumbers == null ? null : seasonFinaleEpisodeNumbers.get(seasonNumber);
    }

    private SeriesFinaleLookup resolveSeriesFinaleSeasonNumber(String seriesTmdbId, Integer explicitFinaleSeasonNumber, LocalDate cutoff, String language) {
        TmdbLookupResult<TmdbTvFullDetails> seriesLookup = tmdbClient.getTvFullDetails(seriesTmdbId, language);
        Optional<TmdbTvFullDetails> series = seriesLookup.toOptional();
        Optional<Content> existingFinale = contentRepository.findBySeriesTmdbIdAndTypeAndIsSeriesFinaleTrue(seriesTmdbId, ContentType.SEASON);
        boolean hasParseableSeasonDates = series.map(TmdbTvFullDetails::seasons)
                .map(this::hasParseableSeasonAirDates)
                .orElse(false);
        if (existingFinale.isPresent()
                && (series.isEmpty()
                || isSeasonReleasedByCutoff(series.get().seasons(), existingFinale.get().getSeasonNumber(), cutoff)
                || !hasParseableSeasonDates)) {
            Integer existingSeasonNumber = existingFinale.get().getSeasonNumber();
            if (existingSeasonNumber != null) {
                return new SeriesFinaleLookup(existingSeasonNumber, seriesLookup);
            }
        }

        if (series.isPresent()) {
            int latestAiredSeasonNumber = latestAiredSeasonNumber(series.get().seasons(), cutoff);
            if (latestAiredSeasonNumber >= 1) {
                return new SeriesFinaleLookup(latestAiredSeasonNumber, seriesLookup);
            }
            if (hasParseableSeasonDates) {
                throw new BadRequestException("No seasons in the series have been released by " + cutoff);
            }
        }

        if (explicitFinaleSeasonNumber == null) {
            if (series.isEmpty()) {
                throw tmdbUnavailable();
            }
            throw new BadRequestException("finaleSeasonNumber is required when the series has no known finale season yet");
        }
        int realSeasonCount = series.map(TmdbTvFullDetails::seasons).map(this::realSeasonCount).orElse(0);
        if (realSeasonCount > 0 && explicitFinaleSeasonNumber > realSeasonCount) {
            throw new BadRequestException("finaleSeasonNumber exceeds the " + realSeasonCount + " seasons known by TMDB for this series");
        }
        return new SeriesFinaleLookup(explicitFinaleSeasonNumber, seriesLookup);
    }

    private LocalDate seasonAirDate(List<TmdbSeasonSummary> seasons, Integer seasonNumber) {
        if (seasons == null || seasonNumber == null) {
            return null;
        }
        return seasons.stream()
                .filter(season -> Objects.equals(seasonNumber, season.seasonNumber()))
                .map(TmdbSeasonSummary::airDate)
                .map(this::parseTmdbDate)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    private boolean isSeasonReleasedByCutoff(List<TmdbSeasonSummary> seasons, Integer seasonNumber, LocalDate cutoff) {
        LocalDate airDate = seasonAirDate(seasons, seasonNumber);
        return airDate != null && !airDate.isAfter(cutoff);
    }

    private boolean hasParseableSeasonAirDates(List<TmdbSeasonSummary> seasons) {
        return seasons != null && seasons.stream()
                .map(TmdbSeasonSummary::airDate)
                .map(this::parseTmdbDate)
                .anyMatch(Objects::nonNull);
    }

    private int latestAiredSeasonNumber(List<TmdbSeasonSummary> seasons, LocalDate cutoff) {
        if (seasons == null) {
            return 0;
        }
        return seasons.stream()
                .filter(season -> season.seasonNumber() != null && season.seasonNumber() > 0)
                .filter(season -> {
                    LocalDate airDate = parseTmdbDate(season.airDate());
                    return airDate != null && !airDate.isAfter(cutoff);
                })
                .map(TmdbSeasonSummary::seasonNumber)
                .max(Integer::compareTo)
                .orElse(0);
    }

    private int realSeasonCount(List<TmdbSeasonSummary> seasons) {
        if (seasons == null) {
            return 0;
        }
        return (int) seasons.stream()
                .filter(season -> season.seasonNumber() != null && season.seasonNumber() > 0)
                .count();
    }

    private DiaryEntry findOwnedEntry(UUID userId, UUID diaryEntryId) {
        DiaryEntry entry = diaryEntryRepository.findById(diaryEntryId)
                .orElseThrow(() -> new NotFoundException("Diary entry not found"));

        if (!entry.getUser().getId().equals(userId)) {
            throw new NotFoundException("Diary entry not found");
        }

        return entry;
    }

    private static final Map<ContentType, Integer> HIERARCHY_LEVEL = Map.of(
            ContentType.EPISODE, 0,
            ContentType.SEASON, 1,
            ContentType.SERIES, 2);

    private boolean isBelowRequestedLevel(ContentType entryType, ContentType requestedType) {
        Integer entryLevel = HIERARCHY_LEVEL.get(entryType);
        Integer requestedLevel = HIERARCHY_LEVEL.get(requestedType);
        if (entryLevel == null || requestedLevel == null) {
            return false;
        }
        return entryLevel < requestedLevel;
    }

}
