package com.watchwise.watchwise_api.watchlist.service.impl;

import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.exception.ConflictException;
import com.watchwise.watchwise_api.common.exception.ForbiddenException;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.common.pagination.PageRequestFactory;
import com.watchwise.watchwise_api.common.transaction.AdvisoryLock;
import com.watchwise.watchwise_api.common.transaction.UserContentMutationLock;
import com.watchwise.watchwise_api.content.dto.ContentCardDTO;
import com.watchwise.watchwise_api.content.dto.ContentCardFieldSet;
import com.watchwise.watchwise_api.content.dto.ContentRefCreationDTO;
import com.watchwise.watchwise_api.content.dto.ContentRefDTO;
import com.watchwise.watchwise_api.content.dto.MediaReference;
import com.watchwise.watchwise_api.content.dto.WatchlistEligibility;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.content.service.ContentCardContext;
import com.watchwise.watchwise_api.content.service.ContentCardSpec;
import com.watchwise.watchwise_api.content.service.ContentCoordinate;
import com.watchwise.watchwise_api.content.service.ContentService;
import com.watchwise.watchwise_api.content.service.ContentWatchEligibilityService;
import com.watchwise.watchwise_api.content.service.impl.ContentCardAssembler;
import com.watchwise.watchwise_api.contentreleasedatesnapshot.service.ContentReleaseDateSnapshotService;
import com.watchwise.watchwise_api.follower.entity.FollowStatus;
import com.watchwise.watchwise_api.follower.repository.FollowerRepository;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.userblock.service.UserBlockAccessService;
import com.watchwise.watchwise_api.platformimport.service.ImportLedger;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistEntryCreationDTO;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistEntryReorderDTO;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistEntryResponseDTO;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistPageResponseDTO;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistAggregateDTO;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistCardDTO;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistSort;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistStatus;
import com.watchwise.watchwise_api.watchlist.dto.WatchlistViewResponseDTO;
import com.watchwise.watchwise_api.watchlist.entity.WatchlistEntry;
import com.watchwise.watchwise_api.watchlist.mapper.WatchlistEntryMapper;
import com.watchwise.watchwise_api.watchlist.repository.WatchlistEntryRepository;
import com.watchwise.watchwise_api.watchlist.service.WatchlistEntryService;
import com.watchwise.watchwise_api.watchlist.service.ImportedWatchlistItem;
import com.watchwise.watchwise_api.watchlist.service.ImportedWatchlistWriteResult;
import com.watchwise.watchwise_api.seriesprogress.repository.SeriesProgressReadRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.PageImpl;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class WatchlistEntryServiceImpl implements WatchlistEntryService {

    private final WatchlistEntryRepository watchlistEntryRepository;
    private final UserRepository userRepository;
    private final ContentRepository contentRepository;
    private final ContentService contentService;
    private final FollowerRepository followerRepository;
    private final WatchlistEntryMapper watchlistEntryMapper;
    private final PageRequestFactory pageRequestFactory;
    private final AdvisoryLock advisoryLock;
    private final UserContentMutationLock userContentMutationLock;
    private final ContentWatchEligibilityService contentWatchEligibilityService;
    private final ContentReleaseDateSnapshotService releaseDateSnapshotService;
    private final ContentCardAssembler contentCardAssembler;
    private final SeriesProgressReadRepository seriesProgressReadRepository;
    private final UserBlockAccessService userBlockAccessService;
    private final ImportLedger importLedger;

    @Value("${app.watchlist.view.max-materialized-sort-candidates:1000}")
    private int maxMaterializedSortCandidates = 1000;

    static final int POSITION_PARK_OFFSET = 1_000_000_000;
    private static final int VIEW_DEFAULT_PAGE_SIZE = 30;
    private static final Set<ContentCardFieldSet> RESPONSE_CARD_FIELDS = Set.of(
            ContentCardFieldSet.BASIC_METADATA,
            ContentCardFieldSet.TMDB_VOTE_AVERAGE,
            ContentCardFieldSet.STATS);
    private static final Set<ContentCardFieldSet> VIEW_CARD_FIELDS = Set.of(
            ContentCardFieldSet.BASIC_METADATA,
            ContentCardFieldSet.TMDB_VOTE_AVERAGE,
            ContentCardFieldSet.STATS,
            ContentCardFieldSet.VIEWER_STATE,
            ContentCardFieldSet.SOCIAL_METADATA);

    @Override
    public WatchlistPageResponseDTO getWatchlist(
            UUID viewerId, UUID userId, ContentType type, Integer pageNumber, Integer pageSize) {
        validateType(type);

        User target = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        assertCanViewWatchlist(viewerId, userId, target);

        PageRequest pageRequest = pageRequestFactory.build(pageNumber, pageSize);
        Page<WatchlistEntry> entries = type == null
                ? watchlistEntryRepository.findByUserIdOrderByPositionAsc(userId, pageRequest)
                : watchlistEntryRepository.findByUserIdAndTypeOrderByPositionAsc(userId, type, pageRequest);
        List<WatchlistEntry> entriesForDateResolution = entriesForDateResolution(userId, type, entries);
        var dates = releaseDateSnapshotService.resolve(target, entriesForDateResolution).releaseDates();
        Map<ContentCoordinate, ContentCardDTO> cards = assembleResponseCards(target, userId, entries.getContent());
        Page<WatchlistEntryResponseDTO> mapped = entries.map(entry -> {
            WatchlistEntryResponseDTO response = withReleaseDate(
                    watchlistEntryMapper.watchlistEntryToResponseDto(entry), dates.get(entry.getId()));
            Content content = entry.getContent();
            ContentCardDTO card = content == null ? null : cards.get(ContentCoordinate.from(content));
            return withCardEnrichment(response, card);
        });
        long upcomingCount = releaseDateSnapshotService.countUpcoming(
                userId, type, target.getPreferredRegion(), LocalDate.now());
        return WatchlistPageResponseDTO.of(mapped, upcomingCount);
    }

    @Override
    public WatchlistViewResponseDTO getWatchlistView(
            UUID viewerId,
            UUID userId,
            ContentType type,
            String genre,
            WatchlistStatus status,
            WatchlistSort sort,
            String direction,
            Integer pageNumber,
            Integer pageSize,
            boolean includeGenreOptions) {
        validateType(type);

        User target = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        assertCanViewWatchlist(viewerId, userId, target);

        String normalizedGenre = normalizeGenre(genre);
        WatchlistStatus effectiveStatus = status == null ? WatchlistStatus.ALL : status;
        WatchlistSort effectiveSort = sort == null ? WatchlistSort.DATE_ADDED : sort;
        boolean descending = resolveDescending(direction);
        PageRequest pageRequest = viewPageRequest(pageNumber, pageSize);

        List<WatchlistEntry> allEntries = watchlistEntryRepository.findByUserIdWithContentForView(userId).stream()
                .filter(entry -> entry != null && entry.getContent() != null)
                .toList();
        List<WatchlistEntry> candidatesByType = allEntries.stream()
                .filter(entry -> type == null || entry.getType() == type)
                .toList();
        Map<ContentCoordinate, List<String>> filterGenres = normalizedGenre == null
                ? Map.of()
                : resolveFilterGenres(target, candidatesByType);
        List<WatchlistEntry> candidates = normalizedGenre == null ? candidatesByType : candidatesByType.stream()
                .filter(entry -> matchesGenre(entry.getContent(), normalizedGenre, filterGenres))
                .toList();

        if (requiresMaterializedSort(effectiveSort)
                && candidates.size() > maxMaterializedSortCandidates) {
            throw new BadRequestException(
                    "Sort " + effectiveSort
                            + " supports at most " + maxMaterializedSortCandidates
                            + " candidates; restrict type, genre or status");
        }

        Map<UUID, LocalDate> releaseDates = candidates.isEmpty()
                ? Map.of()
                : safeReleaseDates(target, candidates);
        Set<String> inProgressSeriesIds = inProgressSeriesIds(userId, candidates);

        List<ViewCandidate> filtered = candidates.stream()
                .map(entry -> toViewCandidate(entry, releaseDates, inProgressSeriesIds))
                .filter(candidate -> effectiveStatus == WatchlistStatus.ALL
                        || candidate.status() == effectiveStatus)
                .toList();

        Map<ContentCoordinate, ContentCardDTO> sortCards = materializedSortCards(
                target, userId, filtered, effectiveSort);
        List<ViewCandidate> sorted = sortCandidates(filtered, effectiveSort, descending, sortCards);
        WatchlistAggregateDTO aggregate = aggregate(filtered, sortCards);

        Page<ViewCandidate> page = page(sorted, pageRequest);
        Map<ContentCoordinate, ContentCardDTO> pageCards = assemblePageCards(
                target, userId, viewerId, page.getContent());
        List<WatchlistCardDTO> cards = page.getContent().stream().map(candidate -> {
            Content content = candidate.entry().getContent();
            ContentCardDTO card = pageCards.get(ContentCoordinate.from(content));
            if (card != null) {
                card = card.withContentId(content.getId());
            }
            return new WatchlistCardDTO(candidate.entry().getId(), card, candidate.entry().getPosition(),
                    candidate.entry().getCreatedAt(), candidate.releaseDate(), candidate.status());
        }).toList();

        return new WatchlistViewResponseDTO(
                cards,
                page.getNumber() + 1,
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.hasNext(),
                aggregate,
                cards.isEmpty() || cards.get(0).card() == null ? null : cards.get(0).card().backdropPath(),
                includeGenreOptions
                        ? genreOptions(target, allEntries, pageCards, sortCards, filterGenres)
                        : availableGenres(allEntries));
    }

    private List<String> genreOptions(
            User target,
            List<WatchlistEntry> entries,
            Map<ContentCoordinate, ContentCardDTO> pageCards,
            Map<ContentCoordinate, ContentCardDTO> sortCards,
            Map<ContentCoordinate, List<String>> filterGenres) {
        List<ContentCoordinate> missingGenres = entries.stream()
                .map(WatchlistEntry::getContent)
                .filter(content -> content.getGenres() == null)
                .map(ContentCoordinate::from)
                .filter(coordinate -> !filterGenres.containsKey(coordinate)
                        && !pageCards.containsKey(coordinate) && !sortCards.containsKey(coordinate))
                .distinct()
                .toList();
        Map<ContentCoordinate, List<String>> fallback = missingGenres.isEmpty()
                ? Map.of()
                : contentCardAssembler.resolveGenres(missingGenres, target.getPreferredLanguage());

        // The previous menu visited the unfiltered DATE_ADDED DESC pages before its stable locale sort.
        Set<String> genres = new LinkedHashSet<>();
        entries.stream().sorted((left, right) -> {
            int date = compareNullable(left.getCreatedAt(), right.getCreatedAt(), true);
            return date != 0 ? date : compareIds(left.getId(), right.getId());
        }).forEach(entry -> {
            Content content = entry.getContent();
            List<String> names = content.getGenres();
            if (names == null) {
                ContentCoordinate coordinate = ContentCoordinate.from(content);
                ContentCardDTO card = pageCards.get(coordinate);
                if (card == null) {
                    card = sortCards.get(coordinate);
                }
                names = filterGenres.get(coordinate);
                if (names == null) {
                    names = card == null ? fallback.get(coordinate) : card.genres();
                }
            }
            if (names != null) {
                names.stream().filter(Objects::nonNull).forEach(genres::add);
            }
        });
        return List.copyOf(genres);
    }

    private List<String> availableGenres(List<WatchlistEntry> entries) {
        Map<String, String> genresByNormalizedName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        entries.stream()
                .map(WatchlistEntry::getContent)
                .filter(Objects::nonNull)
                .map(Content::getGenres)
                .filter(Objects::nonNull)
                .flatMap(Collection::stream)
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(genre -> !genre.isEmpty())
                .forEach(genre -> genresByNormalizedName.putIfAbsent(genre, genre));
        return List.copyOf(genresByNormalizedName.values());
    }

    private String normalizeGenre(String genre) {
        if (genre == null) {
            return null;
        }
        String normalized = genre.trim();
        if (normalized.isEmpty()) {
            throw new BadRequestException("genre must not be blank");
        }
        return normalized;
    }

    private boolean resolveDescending(String direction) {
        if (direction == null) {
            return true;
        }
        if (direction.equalsIgnoreCase("desc")) {
            return true;
        }
        if (direction.equalsIgnoreCase("asc")) {
            return false;
        }
        throw new BadRequestException("direction must be one of: ASC, DESC");
    }

    private PageRequest viewPageRequest(Integer pageNumber, Integer pageSize) {
        return pageRequestFactory.build(
                pageNumber == null ? 1 : pageNumber,
                pageSize == null ? VIEW_DEFAULT_PAGE_SIZE : pageSize);
    }

    private Map<ContentCoordinate, List<String>> resolveFilterGenres(User target, List<WatchlistEntry> candidates) {
        List<ContentCoordinate> missingGenres = candidates.stream()
                .map(WatchlistEntry::getContent)
                .filter(content -> content.getGenres() == null)
                .map(ContentCoordinate::from)
                .distinct()
                .toList();
        if (missingGenres.isEmpty()) {
            return Map.of();
        }
        Map<ContentCoordinate, List<String>> resolved =
                contentCardAssembler.resolveGenres(missingGenres, target.getPreferredLanguage());
        Map<ContentCoordinate, List<String>> filterGenres = new LinkedHashMap<>();
        // Retain unsuccessful lookups locally to keep the options and the filter consistent in this response.
        missingGenres.forEach(coordinate -> filterGenres.put(coordinate, resolved.getOrDefault(coordinate, List.of())));
        return filterGenres;
    }

    private boolean matchesGenre(Content content, String genre, Map<ContentCoordinate, List<String>> filterGenres) {
        List<String> genres = content.getGenres();
        if (genres == null) {
            genres = filterGenres.getOrDefault(ContentCoordinate.from(content), List.of());
        }
        return genres.stream().anyMatch(genre::equalsIgnoreCase);
    }

    private Map<UUID, LocalDate> safeReleaseDates(User target, List<WatchlistEntry> candidates) {
        ContentReleaseDateSnapshotService.WatchlistDateResolution resolution =
                releaseDateSnapshotService.resolve(target, candidates);
        return resolution == null || resolution.releaseDates() == null
                ? Map.of()
                : resolution.releaseDates();
    }

    private Set<String> inProgressSeriesIds(UUID ownerId, List<WatchlistEntry> candidates) {
        Set<String> seriesIds = candidates.stream()
                .map(WatchlistEntry::getContent)
                .filter(content -> content.getType() == ContentType.SERIES)
                .map(Content::getTmdbId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (seriesIds.isEmpty()) {
            return Set.of();
        }
        return seriesProgressReadRepository.findProgressByUserIdAndSeriesTmdbIds(ownerId, seriesIds).stream()
                .filter(row -> row.getWatchedEpisodeCount() != null && row.getWatchedEpisodeCount() > 0)
                .filter(row -> row.getRemainingEpisodeCount() == null || row.getRemainingEpisodeCount() > 0)
                .map(SeriesProgressReadRepository.SeriesProgressCandidate::getSeriesTmdbId)
                .filter(Objects::nonNull)
                .collect(Collectors.toUnmodifiableSet());
    }

    private ViewCandidate toViewCandidate(
            WatchlistEntry entry,
            Map<UUID, LocalDate> releaseDates,
            Set<String> inProgressSeriesIds) {
        LocalDate releaseDate = releaseDates.get(entry.getId());
        WatchlistStatus status = statusFor(entry.getContent(), releaseDate, inProgressSeriesIds);
        return new ViewCandidate(entry, releaseDate, status);
    }

    private WatchlistStatus statusFor(
            Content content, LocalDate releaseDate, Set<String> inProgressSeriesIds) {
        if (releaseDate != null && releaseDate.isAfter(LocalDate.now())) {
            return WatchlistStatus.UPCOMING;
        }
        if (content.getType() == ContentType.SERIES
                && inProgressSeriesIds.contains(content.getTmdbId())) {
            return WatchlistStatus.IN_PROGRESS;
        }
        return WatchlistStatus.NEW;
    }

    private boolean requiresMaterializedSort(WatchlistSort sort) {
        return sort == WatchlistSort.TITLE || sort == WatchlistSort.RATING;
    }

    private Map<ContentCoordinate, ContentCardDTO> materializedSortCards(
            User target, UUID ownerId, List<ViewCandidate> candidates, WatchlistSort sort) {
        if (sort == WatchlistSort.RATING) {
            return assembleCards(target, ownerId, null, candidates, Set.of(
                    ContentCardFieldSet.BASIC_METADATA, ContentCardFieldSet.STATS,
                    ContentCardFieldSet.TMDB_VOTE_AVERAGE));
        }
        if (sort == WatchlistSort.TITLE) {
            return assembleCards(target, ownerId, null, candidates, Set.of(ContentCardFieldSet.BASIC_METADATA));
        }

        // Ordering and totals can fall back to metadata for a movie runtime.
        // A series' average episode duration cannot substitute for its total duration.
        List<ViewCandidate> moviesWithoutRuntime = candidates.stream()
                .filter(candidate -> candidate.entry().getContent().getType() == ContentType.MOVIE
                        && candidate.entry().getContent().getRuntimeMinutes() == null)
                .toList();
        return assembleCards(target, ownerId, null, moviesWithoutRuntime, Set.of(ContentCardFieldSet.BASIC_METADATA));
    }

    private List<ViewCandidate> sortCandidates(
            List<ViewCandidate> candidates,
            WatchlistSort sort,
            boolean descending,
            Map<ContentCoordinate, ContentCardDTO> sortCards) {
        Comparator<ViewCandidate> comparator = (left, right) -> {
            int compared = switch (sort) {
                case DATE_ADDED -> compareNullable(
                        left.entry().getCreatedAt(), right.entry().getCreatedAt(), descending);
                case RELEASE_DATE -> compareNullable(
                        left.releaseDate(), right.releaseDate(), descending);
                case RUNTIME -> compareNullable(
                        runtimeMinutes(sortCards, left), runtimeMinutes(sortCards, right), descending);
                case RATING -> compareRatings(sortCards, left, right, descending);
                case TITLE -> compareNullable(
                        title(sortCards, left), title(sortCards, right), descending);
            };
            if (compared != 0) {
                return compared;
            }
            return compareIds(left.entry().getId(), right.entry().getId());
        };
        return candidates.stream().sorted(comparator).toList();
    }

    private <T extends Comparable<? super T>> int compareNullable(T left, T right, boolean descending) {
        if (left == null && right == null) {
            return 0;
        }
        if (left == null) {
            return 1;
        }
        if (right == null) {
            return -1;
        }
        int compared = left.compareTo(right);
        return descending ? -compared : compared;
    }

    private int compareIds(UUID left, UUID right) {
        if (left == null && right == null) {
            return 0;
        }
        if (left == null) {
            return 1;
        }
        if (right == null) {
            return -1;
        }
        return left.compareTo(right);
    }

    private Long runtimeMinutes(Content content) {
        Integer runtime = content.getType() == ContentType.SERIES
                ? content.getTotalRuntimeMinutes()
                : content.getRuntimeMinutes();
        return runtime == null ? null : runtime.longValue();
    }

    private Double rating(Map<ContentCoordinate, ContentCardDTO> cards, ViewCandidate candidate) {
        ContentCardDTO card = cards.get(ContentCoordinate.from(candidate.entry().getContent()));
        return card == null || card.stats() == null ? null : card.stats().averageScore();
    }

    private int compareRatings(
            Map<ContentCoordinate, ContentCardDTO> cards,
            ViewCandidate left,
            ViewCandidate right,
            boolean descending) {
        int communityCompared = compareNullable(
                rating(cards, left), rating(cards, right), descending);
        if (communityCompared != 0) {
            return communityCompared;
        }
        return compareNullable(
                tmdbVoteAverage(cards, left), tmdbVoteAverage(cards, right), descending);
    }

    private Double tmdbVoteAverage(Map<ContentCoordinate, ContentCardDTO> cards, ViewCandidate candidate) {
        ContentCardDTO card = cards.get(ContentCoordinate.from(candidate.entry().getContent()));
        return card == null ? null : card.tmdbVoteAverage();
    }

    private String title(Map<ContentCoordinate, ContentCardDTO> cards, ViewCandidate candidate) {
        ContentCardDTO card = cards.get(ContentCoordinate.from(candidate.entry().getContent()));
        return card == null || card.title() == null ? null : card.title().toLowerCase(Locale.ROOT);
    }

    private WatchlistAggregateDTO aggregate(
            List<ViewCandidate> candidates, Map<ContentCoordinate, ContentCardDTO> cards) {
        long movieCount = candidates.stream()
                .filter(candidate -> candidate.entry().getType() == ContentType.MOVIE)
                .count();
        long seriesCount = candidates.stream()
                .filter(candidate -> candidate.entry().getType() == ContentType.SERIES)
                .count();
        long runtime = candidates.stream()
                .mapToLong(candidate -> runtimeMinutes(cards, candidate) == null
                        ? 0L : runtimeMinutes(cards, candidate))
                .sum();
        long upcomingCount = candidates.stream()
                .filter(candidate -> candidate.status() == WatchlistStatus.UPCOMING)
                .count();
        return new WatchlistAggregateDTO(candidates.size(), movieCount, seriesCount, runtime, upcomingCount);
    }

    private Long runtimeMinutes(
            Map<ContentCoordinate, ContentCardDTO> cards, ViewCandidate candidate) {
        Long persisted = runtimeMinutes(candidate.entry().getContent());
        if (persisted != null) {
            return persisted;
        }
        if (candidate.entry().getContent().getType() != ContentType.MOVIE) {
            return null;
        }
        ContentCardDTO card = cards.get(ContentCoordinate.from(candidate.entry().getContent()));
        return card == null || card.runtimeMinutes() == null ? null : card.runtimeMinutes().longValue();
    }

    private Page<ViewCandidate> page(List<ViewCandidate> sorted, PageRequest pageRequest) {
        long offset = pageRequest.getOffset();
        int fromIndex = offset >= sorted.size() ? sorted.size() : (int) offset;
        int toIndex = Math.min(fromIndex + pageRequest.getPageSize(), sorted.size());
        return new PageImpl<>(sorted.subList(fromIndex, toIndex), pageRequest, sorted.size());
    }

    private Map<ContentCoordinate, ContentCardDTO> assemblePageCards(
            User target, UUID ownerId, UUID viewerId, List<ViewCandidate> candidates) {
        return assembleCards(target, ownerId, viewerId, candidates, VIEW_CARD_FIELDS);
    }

    private Map<ContentCoordinate, ContentCardDTO> assembleResponseCards(
            User target, UUID ownerId, List<WatchlistEntry> entries) {
        List<ContentCardSpec> specs = entries.stream()
                .map(WatchlistEntry::getContent)
                .filter(Objects::nonNull)
                .map(content -> new ContentCardSpec(ContentCoordinate.from(content), null, null, null, null))
                .toList();
        if (specs.isEmpty()) {
            return Map.of();
        }
        Map<ContentCoordinate, ContentCardDTO> cards = contentCardAssembler.assemble(
                specs,
                new ContentCardContext(target.getPreferredLanguage(), target.getPreferredRegion(), ownerId, null),
                RESPONSE_CARD_FIELDS);
        return cards == null ? Map.of() : cards;
    }

    private Map<ContentCoordinate, ContentCardDTO> assembleCards(
            User target,
            UUID ownerId,
            UUID viewerId,
            Collection<ViewCandidate> candidates,
            Set<ContentCardFieldSet> fields) {
        if (candidates.isEmpty()) {
            return Map.of();
        }
        List<ContentCardSpec> specs = candidates.stream()
                .map(candidate -> new ContentCardSpec(
                        ContentCoordinate.from(candidate.entry().getContent()),
                        null,
                        null,
                        candidate.releaseDate(),
                        knownRuntimeForCard(candidate.entry().getContent()),
                        candidate.entry().getContent().getGenres()))
                .toList();
        Map<ContentCoordinate, ContentCardDTO> cards = contentCardAssembler.assemble(
                specs,
                new ContentCardContext(target.getPreferredLanguage(), target.getPreferredRegion(), ownerId, viewerId),
                fields);
        return cards == null ? Map.of() : cards;
    }

    private Integer knownRuntimeForCard(Content content) {
        return content.getType() == ContentType.MOVIE ? content.getRuntimeMinutes() : null;
    }

    private record ViewCandidate(
            WatchlistEntry entry, LocalDate releaseDate, WatchlistStatus status) {
    }

    private List<WatchlistEntry> entriesForDateResolution(
            UUID userId, ContentType type, Page<WatchlistEntry> page) {
        Map<UUID, WatchlistEntry> entries = new LinkedHashMap<>();
        page.getContent().forEach(entry -> entries.put(entry.getId(), entry));
        if (type == null || type == ContentType.SERIES) {
            watchlistEntryRepository.findByUserIdAndTypeOrderByPositionAsc(userId, ContentType.SERIES)
                    .forEach(entry -> entries.putIfAbsent(entry.getId(), entry));
        }
        return new ArrayList<>(entries.values());
    }

    private WatchlistEntryResponseDTO withReleaseDate(
            WatchlistEntryResponseDTO response, LocalDate releaseDate) {
        return new WatchlistEntryResponseDTO(
                response.id(), response.type(), response.content(), response.position(),
                response.createdAt(), response.updatedAt(), releaseDate,
                response.numberOfEpisodes(), response.tmdbVoteAverage(), response.communityAverageScore());
    }

    private WatchlistEntryResponseDTO withCardEnrichment(
            WatchlistEntryResponseDTO response, ContentCardDTO card) {
        Double communityAverageScore = card == null || card.stats() == null
                ? null
                : card.stats().averageScore();
        return new WatchlistEntryResponseDTO(
                response.id(), response.type(), response.content(), response.position(),
                response.createdAt(), response.updatedAt(), response.releaseDate(),
                card == null ? null : card.numberOfEpisodes(),
                card == null ? null : card.tmdbVoteAverage(),
                communityAverageScore);
    }

    private void assertCanViewWatchlist(UUID viewerId, UUID targetUserId, User target) {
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

    @Override
    @Transactional
    public WatchlistEntryResponseDTO insertEntry(
            UUID userId, ContentType type, WatchlistEntryCreationDTO watchlistEntryCreationDTO) {
        validateType(type);

        ContentRefCreationDTO contentRefCreation = new ContentRefCreationDTO(
                watchlistEntryCreationDTO.tmdbId(), type, null, null, null, null, null);
        ContentRefDTO contentRef = contentService.getOrCreateReference(contentRefCreation);
        User user = userRepository.getReferenceById(userId);
        Content content = contentRepository.getReferenceById(contentRef.id());
        releaseDateSnapshotService.writeThrough(user, content);

        MediaReference mediaReference = type == ContentType.MOVIE
                ? MediaReference.movie(contentRef.tmdbId())
                : MediaReference.series(contentRef.tmdbId());
        userContentMutationLock.lock(userId);
        WatchlistEligibility eligibility = contentWatchEligibilityService
                .getWatchlistEligibility(userId, mediaReference);
        if (!eligibility.allowed()) {
            throw new ConflictException("Content already has watched activity");
        }
        advisoryLock.lock(lockIdentity(userId));

        long currentCount = watchlistEntryRepository.countByUserId(userId);
        LocalDateTime now = LocalDateTime.now();

        WatchlistEntry newEntry = WatchlistEntry.builder()
                .user(user)
                .content(content)
                .type(type)
                .position(Math.toIntExact(currentCount + 1))
                .createdAt(now)
                .updatedAt(now)
                .build();

        try {
            WatchlistEntry saved = watchlistEntryRepository.save(newEntry);
            watchlistEntryRepository.flush();
            return watchlistEntryMapper.watchlistEntryToResponseDto(saved);
        } catch (DataIntegrityViolationException e) {
            throw mapUniqueConstraintViolation(e);
        }
    }

    @Override
    @Transactional
    public List<ImportedWatchlistWriteResult> appendImportedEntries(UUID userId, List<ImportedWatchlistItem> items) {
        if (userId == null || items == null) throw new IllegalArgumentException("Owner and items are required");
        if (items.isEmpty()) return List.of();

        List<UUID> contentIds = items.stream().map(ImportedWatchlistItem::contentId).distinct().toList();
        Map<UUID, Content> contentById = contentRepository.findAllById(contentIds).stream()
                .collect(Collectors.toMap(Content::getId, content -> content));
        if (contentById.size() != contentIds.size()) throw new NotFoundException("Watchlist content not found");
        for (ImportedWatchlistItem item : items) {
            validateType(item.content().type());
            if (!matchesReference(contentById.get(item.contentId()), item.content())) {
                throw new BadRequestException("Watchlist content reference does not match its resolved content");
            }
        }

        userContentMutationLock.lock(userId);
        List<MediaReference> references = items.stream().map(ImportedWatchlistItem::content).distinct().toList();
        Map<MediaReference, WatchlistEligibility> eligibility = contentWatchEligibilityService
                .getWatchlistEligibility(userId, references);
        advisoryLock.lock(lockIdentity(userId));

        Map<UUID, WatchlistEntry> existingByContentId = watchlistEntryRepository
                .findByUserIdAndContentIdInWithContent(userId, contentIds).stream()
                .collect(Collectors.toMap(entry -> entry.getContent().getId(), entry -> entry));
        User owner = userRepository.getReferenceById(userId);
        int position = Math.toIntExact(watchlistEntryRepository.countByUserId(userId) + 1);
        LocalDateTime now = LocalDateTime.now();
        Map<UUID, WatchlistEntry> pending = new LinkedHashMap<>();
        Map<UUID, ImportedWatchlistWriteResult> resultByContentId = new LinkedHashMap<>();

        for (ImportedWatchlistItem item : items) {
            UUID contentId = item.contentId();
            if (resultByContentId.containsKey(contentId)) continue;
            WatchlistEntry existing = existingByContentId.get(contentId);
            if (existing != null) {
                resultByContentId.put(contentId, new ImportedWatchlistWriteResult(contentId, existing.getId(),
                        ImportedWatchlistWriteResult.Outcome.ALREADY_PRESENT, "ALREADY_IN_WATCHLIST"));
                continue;
            }
            WatchlistEligibility allowed = eligibility.get(item.content());
            if (allowed == null || !allowed.allowed()) {
                resultByContentId.put(contentId, new ImportedWatchlistWriteResult(contentId, null,
                        ImportedWatchlistWriteResult.Outcome.INELIGIBLE,
                        allowed == null ? "WATCHED_CONTENT" : allowed.reason()));
                continue;
            }

            Content content = contentById.get(contentId);
            WatchlistEntry entry = WatchlistEntry.builder().user(owner).content(content).type(item.content().type())
                    .position(position++).createdAt(now).updatedAt(now).build();
            pending.put(contentId, entry);
        }

        try {
            List<WatchlistEntry> saved = watchlistEntryRepository.saveAll(pending.values());
            watchlistEntryRepository.flush();
            for (WatchlistEntry entry : saved) {
                resultByContentId.put(entry.getContent().getId(), new ImportedWatchlistWriteResult(
                        entry.getContent().getId(), entry.getId(), ImportedWatchlistWriteResult.Outcome.INSERTED, null));
            }
            return items.stream().map(ImportedWatchlistItem::contentId).distinct()
                    .map(resultByContentId::get).toList();
        } catch (DataIntegrityViolationException exception) {
            throw mapUniqueConstraintViolation(exception);
        }
    }

    private boolean matchesReference(Content content, MediaReference reference) {
        if (content == null || content.getType() != reference.type()) return false;
        return switch (reference.type()) {
            case MOVIE, SERIES -> reference.tmdbId().equals(content.getTmdbId());
            case SEASON, EPISODE -> reference.seriesTmdbId().equals(content.getSeriesTmdbId())
                    && reference.seasonNumber().equals(content.getSeasonNumber())
                    && (reference.type() != ContentType.EPISODE
                    || reference.episodeNumber().equals(content.getEpisodeNumber()));
        };
    }

    @Override
    @Transactional
    public void removeEntry(UUID userId, ContentType type, UUID watchlistEntryId) {
        validateType(type);
        advisoryLock.lock(lockIdentity(userId));

        WatchlistEntry entry = watchlistEntryRepository.findById(watchlistEntryId)
                .orElseThrow(() -> new NotFoundException("Watchlist entry not found"));

        if (!entry.getUser().getId().equals(userId) || entry.getType() != type) {
            throw new NotFoundException("Watchlist entry not found");
        }

        deleteAndCloseGap(entry);
    }

    @Override
    @Transactional
    public void removeEntryByTmdbId(UUID userId, ContentType type, String tmdbId) {
        validateType(type);
        String id = tmdbId.trim();
        if (id.isBlank() || id.length() > 20) {
            throw new BadRequestException("tmdbId must contain between 1 and 20 characters");
        }
        advisoryLock.lock(lockIdentity(userId));
        watchlistEntryRepository.findByUserIdAndTypeAndTmdbId(userId, type, id)
                .ifPresent(this::deleteAndCloseGap);
    }

    @Override
    @Transactional
    public void removeEntryIfPresent(UUID userId, ContentType type, UUID contentId) {
        validateType(type);
        advisoryLock.lock(lockIdentity(userId));
        watchlistEntryRepository.findByUserIdAndTypeAndContentId(userId, type, contentId)
                .ifPresent(this::deleteAndCloseGap);
    }

    private void deleteAndCloseGap(WatchlistEntry entry) {
        UUID userId = entry.getUser().getId();
        int removedPosition = entry.getPosition();
        importLedger.markDeletedByTarget(userId, "WATCHLIST_ENTRY", entry.getId());
        watchlistEntryRepository.delete(entry);
        watchlistEntryRepository.flush();
        watchlistEntryRepository.parkPositionsInRange(
                userId, removedPosition + 1, Integer.MAX_VALUE, POSITION_PARK_OFFSET);
        watchlistEntryRepository.settleParkedPositions(userId, POSITION_PARK_OFFSET, -1);
    }

    @Override
    @Transactional
    public WatchlistEntryResponseDTO moveEntry(
            UUID userId, ContentType type, UUID watchlistEntryId, WatchlistEntryReorderDTO reorderDTO) {
        validateType(type);
        advisoryLock.lock(lockIdentity(userId));

        WatchlistEntry entry = watchlistEntryRepository.findById(watchlistEntryId)
                .orElseThrow(() -> new NotFoundException("Watchlist entry not found"));

        if (!entry.getUser().getId().equals(userId) || entry.getType() != type) {
            throw new NotFoundException("Watchlist entry not found");
        }

        long currentCount = watchlistEntryRepository.countByUserId(userId);
        int oldPosition = entry.getPosition();
        int newPosition = reorderDTO.position();

        if (newPosition > currentCount) {
            throw new BadRequestException(
                    "position cannot be greater than " + currentCount + ", the last position in the watchlist");
        }
        if (newPosition == oldPosition) {
            return watchlistEntryMapper.watchlistEntryToResponseDto(entry);
        }

        try {
            return performMove(entry, oldPosition, newPosition, currentCount);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("Watchlist entry could not be reordered due to a concurrent update");
        }
    }

    private WatchlistEntryResponseDTO performMove(
            WatchlistEntry entry, int oldPosition, int newPosition, long currentCount) {
        UUID userId = entry.getUser().getId();
        entry.setPosition(Math.toIntExact(currentCount + 1));
        watchlistEntryRepository.save(entry);
        watchlistEntryRepository.flush();

        boolean movingForward = newPosition < oldPosition;
        int rangeStart = movingForward ? newPosition : oldPosition + 1;
        int rangeEnd = movingForward ? oldPosition - 1 : newPosition;
        int shiftDelta = movingForward ? 1 : -1;

        watchlistEntryRepository.parkPositionsInRange(
                userId, rangeStart, rangeEnd, POSITION_PARK_OFFSET);
        watchlistEntryRepository.settleParkedPositions(userId, POSITION_PARK_OFFSET, shiftDelta);

        entry.setPosition(newPosition);
        WatchlistEntry saved = watchlistEntryRepository.save(entry);
        watchlistEntryRepository.flush();
        return watchlistEntryMapper.watchlistEntryToResponseDto(saved);
    }

    private ConflictException mapUniqueConstraintViolation(DataIntegrityViolationException e) {
        String constraintName = extractConstraintName(e);
        if ("uq_watchlist_entries_user_id_type_content_id".equals(constraintName)) {
            return new ConflictException("This content is already in your watchlist");
        }
        if ("uq_watchlist_entries_user_id_position".equals(constraintName)) {
            return new ConflictException("This position was just taken by a concurrent insert");
        }
        return new ConflictException("Unable to insert this content into your watchlist");
    }

    private String extractConstraintName(DataIntegrityViolationException e) {
        Throwable cause = e.getCause();
        if (cause instanceof org.hibernate.exception.ConstraintViolationException cve) {
            return cve.getConstraintName();
        }
        return null;
    }

    private void validateType(ContentType type) {
        if (type != null && type != ContentType.MOVIE && type != ContentType.SERIES) {
            throw new BadRequestException("type must be MOVIE or SERIES");
        }
    }

    private String lockIdentity(UUID userId) {
        return "watchlist|" + userId;
    }
}
