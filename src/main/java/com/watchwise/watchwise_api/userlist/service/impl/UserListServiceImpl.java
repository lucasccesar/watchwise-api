package com.watchwise.watchwise_api.userlist.service.impl;

import com.watchwise.watchwise_api.comment.repository.CommentRepository;
import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.exception.ConflictException;
import com.watchwise.watchwise_api.common.exception.ForbiddenException;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.common.pagination.PageRequestFactory;
import com.watchwise.watchwise_api.common.tmdb.TmdbCardMetadata;
import com.watchwise.watchwise_api.common.tmdb.TmdbImagePathBuilder;
import com.watchwise.watchwise_api.common.transaction.AdvisoryLock;
import com.watchwise.watchwise_api.common.transaction.UserListStructureLock;
import com.watchwise.watchwise_api.content.dto.ContentRefDTO;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.mapper.ContentMapper;
import com.watchwise.watchwise_api.content.service.ContentCoordinate;
import com.watchwise.watchwise_api.content.service.impl.TmdbCardMetadataResolver;
import com.watchwise.watchwise_api.contentposter.service.UserContentPosterService;
import com.watchwise.watchwise_api.diaryentry.dto.SeasonProgressDTO;
import com.watchwise.watchwise_api.diaryentry.dto.SeriesInProgressResponseDTO;
import com.watchwise.watchwise_api.diaryentry.dto.SeriesInProgressAggregateDTO;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryRepository;
import com.watchwise.watchwise_api.follower.entity.FollowStatus;
import com.watchwise.watchwise_api.follower.repository.FollowerRepository;
import com.watchwise.watchwise_api.like.repository.LikeRepository;
import com.watchwise.watchwise_api.like.service.LikeService;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.userblock.service.UserBlockAccessService;
import com.watchwise.watchwise_api.platformimport.service.ImportLedger;
import com.watchwise.watchwise_api.userlist.dto.UserListBulkCreationDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListCreationDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListDetailedResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListItemBulkCreationDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListItemPage;
import com.watchwise.watchwise_api.userlist.dto.UserListItemPageMode;
import com.watchwise.watchwise_api.userlist.dto.UserListItemPageRequest;
import com.watchwise.watchwise_api.userlist.dto.UserListItemResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListItemScope;
import com.watchwise.watchwise_api.userlist.dto.UserListPatchDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListProgressItemDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListProgressAggregateDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListProgressResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListProgressScreenDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListPickerOptionDTO;
import com.watchwise.watchwise_api.userlist.entity.UserList;
import com.watchwise.watchwise_api.userlist.entity.UserListItem;
import com.watchwise.watchwise_api.userlist.entity.UserListVisibility;
import com.watchwise.watchwise_api.userlist.mapper.UserListMapper;
import com.watchwise.watchwise_api.userlist.repository.UserListRepository;
import com.watchwise.watchwise_api.userlist.repository.UserListItemRepository;
import com.watchwise.watchwise_api.userlist.service.UserListItemPageReader;
import com.watchwise.watchwise_api.userlist.service.UserListItemService;
import com.watchwise.watchwise_api.userlist.service.UserListItemsWithState;
import com.watchwise.watchwise_api.userlist.service.UserListService;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressReader;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressReadResult;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
public class UserListServiceImpl implements UserListService {

    private final UserListRepository userListRepository;
    private final UserRepository userRepository;
    private final AdvisoryLock advisoryLock;
    private final FollowerRepository followerRepository;
    private final UserListItemService userListItemService;
    private final UserListItemPageReader userListItemPageReader;
    private final UserListMapper userListMapper;
    private final ContentMapper contentMapper;
    private final LikeService likeService;
    private final PageRequestFactory pageRequestFactory;
    private final CommentRepository commentRepository;
    private final LikeRepository likeRepository;
    private final DiaryEntryRepository diaryEntryRepository;
    private final UserListItemRepository userListItemRepository;
    private final SeriesProgressReader seriesProgressReader;
    private final UserContentPosterService userContentPosterService;
    private final UserBlockAccessService userBlockAccessService;
    private final TmdbCardMetadataResolver tmdbCardMetadataResolver;
    private final ImportLedger importLedger;
    private final EntityManager entityManager;

    static final int RANK_PARK_OFFSET = 1_000_000_000;
    private static final int USER_LIST_PAGE_SIZE = 10;
    private static final Set<String> GENERIC_SORT_FIELDS = Set.of("rank", "updatedAt", "name", "likesCount");
    private static final Set<String> AGGREGATE_SORT_FIELDS = Set.of("itemsCount", "commentsCount");

    @Override
    @Transactional(readOnly = true)
    public Page<UserListPickerOptionDTO> getOwnedListPicker(UUID ownerId, UUID contentId, Integer page, Integer size) {
        validateUserListPageSize(size);
        PageRequest request = pageRequestFactory.build(page, size, USER_LIST_PAGE_SIZE);
        Page<UserListRepository.PickerList> lists = userListRepository.findPickerPage(ownerId, request);
        List<UUID> ids = lists.getContent().stream().map(UserListRepository.PickerList::getId).toList();

        Map<UUID, Long> counts = userListItemService.getItemsCountByListIds(ids);
        Map<UUID, Long> nestedCounts = userListItemService.countNestedListsByListIds(ids);
        Map<UUID, UserListItemScope> scopes = userListItemService.getItemScopeByListIds(ids, nestedCounts);
        Map<UUID, UUID> contentItemIds = userListItemService.getContentItemIdsByListId(ids, contentId);
        return lists.map(list -> {
            UUID listId = list.getId();
            UUID contentItemId = contentItemIds.get(listId);
            return new UserListPickerOptionDTO(
                    listId, list.getName(), list.getVisibility(), scopes.get(listId),
                    counts.getOrDefault(listId, 0L), contentItemId != null, contentItemId);
        });
    }

    @Override
    public Page<UserListResponseDTO> getUserLists(UUID viewerId, UUID userId, Integer pageNumber, Integer pageSize,
            String sortBy, String sortDirection, UUID contentId) {
        User target = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        userBlockAccessService.assertContentVisible(viewerId, userId);

        boolean isOwner = viewerId.equals(userId);
        boolean viewerFollowsTarget = !isOwner && viewerFollowsTarget(viewerId, userId);

        assertCanViewLists(target, isOwner, viewerFollowsTarget);

        if (sortBy != null && !GENERIC_SORT_FIELDS.contains(sortBy) && !AGGREGATE_SORT_FIELDS.contains(sortBy)) {
            throw new BadRequestException("sortBy must be one of: rank, updatedAt, name, likesCount, itemsCount, commentsCount");
        }
        assertValidSortDirection(sortDirection);
        validateUserListPageSize(pageSize);

        List<UserListVisibility> visibilities = isOwner
                ? List.of(UserListVisibility.values())
                : visibleVisibilitiesFor(viewerFollowsTarget);

        Page<UserList> lists;
        if (sortBy != null && AGGREGATE_SORT_FIELDS.contains(sortBy)) {
            PageRequest pageRequest = pageRequestFactory.build(pageNumber, pageSize, USER_LIST_PAGE_SIZE);
            String direction = "desc".equals(sortDirection) ? "DESC" : "ASC";
            List<String> visibilityNames = visibilities.stream().map(Enum::name).toList();
            lists = "itemsCount".equals(sortBy)
                    ? userListRepository.findByUserIdOrderByItemsCount(userId, visibilityNames, direction, pageRequest)
                    : userListRepository.findByUserIdOrderByCommentsCount(userId, visibilityNames, direction, pageRequest);
        } else {
            PageRequest pageRequest = pageRequestFactory.build(
                    pageNumber, pageSize, USER_LIST_PAGE_SIZE, sortBy, sortDirection);
            lists = isOwner
                    ? userListRepository.findByUserId(userId, pageRequest)
                    : userListRepository.findByUserIdAndVisibilityIn(userId, visibilities, pageRequest);
        }

        return mapToResponseDtoPage(lists, viewerId, contentId);
    }

    @Override
    public Page<UserListResponseDTO> getDiscoverLists(UUID viewerId, Integer pageNumber, Integer pageSize) {
        validateUserListPageSize(pageSize);
        PageRequest pageRequest = pageRequestFactory.build(pageNumber, pageSize, USER_LIST_PAGE_SIZE);
        Page<UserList> lists = userListRepository
                .findVisibleByVisibility(viewerId, UserListVisibility.PUBLIC, pageRequest);
        return mapToResponseDtoPage(lists, viewerId, null);
    }

    private void validateUserListPageSize(Integer pageSize) {
        if (pageSize != null && pageSize < USER_LIST_PAGE_SIZE) {
            throw new BadRequestException("Page size must be greater than or equal to " + USER_LIST_PAGE_SIZE);
        }
    }

    @Override
    public Page<UserListResponseDTO> getLikedLists(UUID userId, Integer pageNumber, Integer pageSize) {
        PageRequest pageRequest = pageRequestFactory.build(pageNumber, pageSize);
        Page<UserList> lists = likeRepository.findLikedListsByUserId(userId, pageRequest);

        return mapToResponseDtoPage(lists, userId, null);
    }

    private Page<UserListResponseDTO> mapToResponseDtoPage(Page<UserList> lists, UUID viewerId, UUID contentId) {
        List<UUID> listIds = lists.getContent().stream().map(UserList::getId).toList();
        Map<UUID, List<ContentRefDTO>> previewsByListId = userListItemService.getPreviewItemsByListIds(listIds);
        Map<UUID, Long> nestedListsCountByListId = userListItemService.countNestedListsByListIds(listIds);
        Map<UUID, Double> watchedPercentageByListId = userListItemService.getWatchedPercentagesByListIds(listIds, viewerId);
        Set<UUID> likedListIds = likeService.getLikedListIds(viewerId, listIds);
        Map<UUID, Long> itemsCountByListId = userListItemService.getItemsCountByListIds(listIds);
        Map<UUID, Long> totalRuntimeMinutesByListId = userListItemService.getTotalRuntimeMinutesByListIds(listIds);
        Map<UUID, Long> commentsCountByListId = commentsCountByListIds(listIds, viewerId);
        Map<UUID, UserListItemScope> itemScopeByListId =
                userListItemService.getItemScopeByListIds(listIds, nestedListsCountByListId);
        Set<UUID> listIdsContainingContent = contentId != null
                ? userListItemService.getListIdsContainingContent(listIds, contentId)
                : null;

        return lists.map(list -> userListMapper.userListToResponseDto(
                list,
                previewsByListId.getOrDefault(list.getId(), List.of()),
                nestedListsCountByListId.getOrDefault(list.getId(), 0L),
                watchedPercentageByListId.getOrDefault(list.getId(), 0.0),
                likedListIds.contains(list.getId()),
                itemsCountByListId.getOrDefault(list.getId(), 0L),
                commentsCountByListId.getOrDefault(list.getId(), 0L),
                totalRuntimeMinutesByListId.getOrDefault(list.getId(), 0L),
                itemScopeByListId.get(list.getId()),
                listIdsContainingContent == null ? null : listIdsContainingContent.contains(list.getId())));
    }

    private Map<UUID, Long> commentsCountByListIds(Collection<UUID> listIds, UUID viewerId) {
        if (listIds.isEmpty()) {
            return Map.of();
        }

        return commentRepository.countVisibleListComments(viewerId, listIds).stream()
                .collect(Collectors.toMap(
                        CommentRepository.ListCommentCount::getListId,
                        CommentRepository.ListCommentCount::getCount));
    }

    private UserListResponseDTO toResponseDto(UserList userList, UUID viewerId) {
        List<ContentRefDTO> previewItems = userListItemService.getPreviewItems(userList.getId());
        long nestedListsCount = userListItemService.countNestedLists(userList.getId());
        double watchedPercentage = userListItemService.getWatchedPercentage(userList.getId(), viewerId);
        boolean likedByMe = likeService.getLikedListIds(viewerId, List.of(userList.getId())).contains(userList.getId());
        long itemsCount = userListItemService.getItemsCount(userList.getId());
        long totalRuntimeMinutes = userListItemService.getTotalRuntimeMinutes(userList.getId());
        long commentsCount = commentRepository.countVisibleListComments(viewerId, List.of(userList.getId())).stream()
                .mapToLong(CommentRepository.ListCommentCount::getCount)
                .sum();
        UserListItemScope itemScope = userListItemService
                .getItemScopeByListIds(List.of(userList.getId()), Map.of(userList.getId(), nestedListsCount))
                .get(userList.getId());
        return userListMapper.userListToResponseDto(userList, previewItems, nestedListsCount, watchedPercentage, likedByMe,
                itemsCount, commentsCount, totalRuntimeMinutes, itemScope, null);
    }

    private void assertValidSortDirection(String sortDirection) {
        if (sortDirection != null && !sortDirection.equals("asc") && !sortDirection.equals("desc")) {
            throw new BadRequestException("sortDirection must be one of: asc, desc");
        }
    }

    private void assertCanViewLists(User target, boolean isOwner, boolean viewerFollowsTarget) {
        if (isOwner || Boolean.TRUE.equals(target.getIsProfilePublic()) || viewerFollowsTarget) {
            return;
        }

        throw new ForbiddenException("This user profile is private");
    }

    private List<UserListVisibility> visibleVisibilitiesFor(boolean viewerFollowsTarget) {
        return viewerFollowsTarget
                ? List.of(UserListVisibility.PUBLIC, UserListVisibility.FOLLOWERS)
                : List.of(UserListVisibility.PUBLIC);
    }

    @Override
    public UserListDetailedResponseDTO getUserListById(UUID viewerId, UUID listId, ContentType type, String genre,
            String sortBy, String sortDirection, Integer pageNumber, Integer pageSize) {
        UserListItemPage page = userListItemPageReader.read(new UserListItemPageRequest(
                viewerId, listId, type, genre, sortBy, sortDirection, null, pageNumber, pageSize,
                UserListItemPageMode.RAW));
        UserListDetailedResponseDTO response = userListMapper.userListToDetailedResponseDto(
                page.userList(), page.items(), page.watchedPercentage(), Boolean.TRUE.equals(page.likedByMe()),
                page.itemsCount(), page.commentsCount(), page.totalRuntimeMinutes(), page.itemScope(), page.page(),
                page.size(), page.totalElements(), page.totalPages(), page.hasNext());
        String backdropPath = resolveFirstItemBackdropPath(viewerId, page.items());
        return new UserListDetailedResponseDTO(
                response.id(), response.name(), response.description(), response.visibility(),
                response.watchedPercentage(), response.createdAt(), response.updatedAt(), response.items(),
                response.itemsPage(), response.itemsSize(), response.itemsTotalElements(), response.itemsTotalPages(),
                response.itemsHasNext(), response.likesCount(), response.likedByMe(), response.itemsCount(),
                response.commentsCount(), response.totalRuntimeMinutes(), response.rank(), response.itemScope(),
                backdropPath);
    }

    private String resolveFirstItemBackdropPath(UUID viewerId, List<UserListItemResponseDTO> items) {
        if (items == null || items.isEmpty()) {
            return null;
        }
        ContentRefDTO firstContent = items.get(0).content();
        if (firstContent == null) {
            return null;
        }
        ContentCoordinate coordinate = backdropCoordinate(firstContent);
        if (coordinate == null) {
            return null;
        }
        String language = userRepository.findById(viewerId)
                .map(User::getPreferredLanguage)
                .filter(value -> !value.isBlank())
                .orElse("en-US");
        return tmdbCardMetadataResolver.resolve(coordinate, language)
                .toOptional()
                .map(TmdbCardMetadata::backdropPath)
                .map(TmdbImagePathBuilder::backdropPath)
                .orElse(null);
    }

    private ContentCoordinate backdropCoordinate(ContentRefDTO content) {
        return switch (content.type()) {
            case MOVIE, SERIES -> hasText(content.tmdbId())
                    ? new ContentCoordinate(content.type(), content.tmdbId(), null, null, null)
                    : null;
            case SEASON, EPISODE -> hasText(content.seriesTmdbId())
                    ? new ContentCoordinate(ContentType.SERIES, content.seriesTmdbId(), null, null, null)
                    : null;
        };
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    @Override
    public UserListProgressResponseDTO getUserListProgress(UUID viewerId, UUID listId) {
        ListProgress progress = calculateListProgress(viewerId, listId, false);
        UserList userList = progress.list();
        List<UserListProgressItemDTO> items = progress.items().stream().map(row -> {
            UserListItem item = row.item();
            return new UserListProgressItemDTO(
                    item.getId(), contentMapper.contentToContentRefDto(item.getContent()), item.getPosition(),
                    item.getDescription(), item.getCreatedAt(), item.getUpdatedAt(),
                    row.poster(), row.series(), row.season());
        }).toList();
        long commentsCount = commentsCountByListIds(List.of(listId), viewerId).getOrDefault(listId, 0L);
        long totalRuntimeMinutes = userListItemService.getTotalRuntimeMinutes(listId);
        boolean likedByMe = likeService.getLikedListIds(viewerId, List.of(listId)).contains(listId);
        UserListItemScope itemScope = userListItemService.getItemScope(listId);

        return new UserListProgressResponseDTO(
                userList.getId(), userList.getName(), userList.getDescription(), userList.getVisibility(),
                userList.getCreatedAt(), userList.getUpdatedAt(), userList.getLikesCount(), likedByMe,
                progress.originalItemCount(), commentsCount, totalRuntimeMinutes, userList.getRank(), itemScope,
                items.size(), progress.watchedItems(), progress.watchedPercentage(),
                items, progress.movies(), progress.series(),
                1, items.size(), items.size(), items.isEmpty() ? 0 : 1, false, progress.backdrop());
    }

    @Override
    public UserListProgressScreenDTO getUserListProgressScreen(UUID viewerId, UUID listId) {
        ListProgress progress = calculateListProgress(viewerId, listId, true);
        UserList list = progress.list();
        List<UserListProgressScreenDTO.Item> items = progress.items().stream().map(row -> {
            UserListItem item = row.item();
            return new UserListProgressScreenDTO.Item(
                    item.getId(), UserListProgressScreenDTO.ContentIdentity.from(item.getContent()),
                    item.getPosition(), item.getDescription(), row.poster(),
                    UserListProgressScreenDTO.Series.from(row.series()),
                    UserListProgressScreenDTO.Season.from(row.season()));
        }).toList();
        return new UserListProgressScreenDTO(
                list.getId(), list.getName(), list.getDescription(), items.size(),
                progress.watchedItems(), progress.watchedPercentage(), items, progress.movies(), progress.series());
    }

    private ListProgress calculateListProgress(UUID viewerId, UUID listId, boolean screen) {
        UserList userList = userListRepository.findById(listId)
                .orElseThrow(() -> new NotFoundException("List not found"));

        assertListIsVisibleTo(viewerId, userList);

        List<UserListItem> items = userListItemRepository
                .findByUserListIdWithContentAndChildListOrderByPositionAsc(listId);
        if (items.stream().anyMatch(item -> item.getChildList() != null)) {
            throw new BadRequestException("List progress is only available for content lists");
        }

        List<UserListItem> contentItems = items.stream()
                .filter(item -> item.getContent() != null)
                .toList();
        List<UserListItem> posterItems = screen
                ? contentItems.stream().filter(item -> item.getContent().getType() == ContentType.SERIES).toList()
                : contentItems;
        Map<UUID, String> customPosterByContentId = loadPostersForOwner(userList.getUser().getId(), posterItems);
        Set<UUID> directContentIds = contentItems.stream()
                .filter(item -> item.getContent().getType() == ContentType.MOVIE
                        || item.getContent().getType() == ContentType.EPISODE)
                .map(UserListItem::getContent)
                .map(Content::getId)
                .collect(Collectors.toSet());
        Set<UUID> watchedDirectContentIds = directContentIds.isEmpty()
                ? Set.of()
                : diaryEntryRepository.findWatchedDirectContentIds(viewerId, directContentIds);

        List<String> seriesTmdbIds = contentItems.stream()
                .map(UserListItem::getContent)
                .filter(content -> content.getType() == ContentType.SERIES
                        || content.getType() == ContentType.SEASON)
                .map(this::seriesTmdbIdForProgress)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        SeriesProgressReadResult seriesProgressResult = readListSeriesProgress(viewerId, seriesTmdbIds, posterItems, screen);
        Map<String, SeriesInProgressResponseDTO> seriesProgressById =
                seriesProgressResult.progressBySeriesId();

        List<ListProgressItem> progressItems = new ArrayList<>();
        long watchedItems = 0L;
        for (UserListItem item : contentItems) {
            Content content = item.getContent();
            SeriesInProgressResponseDTO seriesProgress = null;
            SeasonProgressDTO seasonProgress = null;
            boolean watched = false;

            if (content.getType() == ContentType.MOVIE || content.getType() == ContentType.EPISODE) {
                watched = watchedDirectContentIds.contains(content.getId());
            } else if (content.getType() == ContentType.SERIES) {
                seriesProgress = seriesProgressById.get(content.getTmdbId());
                watched = isComplete(seriesProgress == null ? null : seriesProgress.watchedPercentage());
            } else if (content.getType() == ContentType.SEASON) {
                seriesProgress = seriesProgressById.get(content.getSeriesTmdbId());
                seasonProgress = findSeasonProgress(seriesProgress, content.getSeasonNumber());
                watched = isComplete(seasonProgress == null ? null : seasonProgress.watchedPercentage());
            }

            if (watched) {
                watchedItems++;
            }
            progressItems.add(new ListProgressItem(
                    item,
                    customPosterByContentId.get(content.getId()),
                    content.getType() == ContentType.SERIES ? seriesProgress : null,
                    seasonProgress));
        }

        long totalItems = contentItems.size();
        double watchedPercentage = totalItems == 0 ? 0.0 : watchedItems * 100.0 / totalItems;
        List<Content> movieContents = contentItems.stream()
                .map(UserListItem::getContent)
                .filter(content -> content.getType() == ContentType.MOVIE)
                .toList();
        long watchedMovieItems = movieContents.stream()
                .filter(content -> watchedDirectContentIds.contains(content.getId()))
                .count();
        long movieRuntimeMinutes = movieContents.stream()
                .map(Content::getRuntimeMinutes)
                .filter(Objects::nonNull)
                .mapToLong(Integer::longValue)
                .sum();
        long watchedMovieRuntimeMinutes = movieContents.stream()
                .filter(content -> watchedDirectContentIds.contains(content.getId()))
                .map(Content::getRuntimeMinutes)
                .filter(Objects::nonNull)
                .mapToLong(Integer::longValue)
                .sum();
        UserListProgressAggregateDTO movieProgress = new UserListProgressAggregateDTO(
                movieContents.size(),
                watchedMovieItems,
                movieContents.size() - watchedMovieItems,
                movieRuntimeMinutes,
                watchedMovieRuntimeMinutes,
                movieRuntimeMinutes - watchedMovieRuntimeMinutes);
        SeriesInProgressAggregateDTO seriesProgressAggregate = aggregateSeriesProgress(seriesProgressById);
        return new ListProgress(userList, items.size(), progressItems, watchedItems, watchedPercentage,
                movieProgress, seriesProgressAggregate, seriesProgressResult.backdropPath());
    }

    private SeriesProgressReadResult readListSeriesProgress(
            UUID viewerId, List<String> seriesIds, List<UserListItem> posterItems, boolean screen) {
        if (seriesIds.isEmpty()) {
            return SeriesProgressReadResult.empty();
        }
        if (!screen) {
            return seriesProgressReader.readForSeriesIds(viewerId, seriesIds);
        }
        Set<String> cardSeriesIds = posterItems.stream().map(UserListItem::getContent)
                .map(Content::getTmdbId).filter(Objects::nonNull).collect(Collectors.toSet());
        return seriesProgressReader.readForListScreen(viewerId, seriesIds, cardSeriesIds);
    }

    private record ListProgress(
            UserList list, int originalItemCount, List<ListProgressItem> items,
            long watchedItems, double watchedPercentage, UserListProgressAggregateDTO movies,
            SeriesInProgressAggregateDTO series, String backdrop) {
    }

    private record ListProgressItem(
            UserListItem item, String poster, SeriesInProgressResponseDTO series, SeasonProgressDTO season) {
    }

    private SeriesInProgressAggregateDTO aggregateSeriesProgress(
            Map<String, SeriesInProgressResponseDTO> seriesProgressById) {
        long watchedEpisodeCount = seriesProgressById.values().stream()
                .map(SeriesInProgressResponseDTO::watchedEpisodeCount)
                .filter(Objects::nonNull)
                .mapToLong(Long::longValue)
                .sum();
        long totalReleasedEpisodeCount = seriesProgressById.values().stream()
                .map(SeriesInProgressResponseDTO::totalReleasedEpisodeCount)
                .filter(Objects::nonNull)
                .mapToLong(Integer::longValue)
                .sum();
        long remainingEpisodeCount = seriesProgressById.values().stream()
                .map(SeriesInProgressResponseDTO::remainingEpisodeCount)
                .filter(Objects::nonNull)
                .mapToLong(Long::longValue)
                .sum();
        boolean remainingRuntimeKnown = seriesProgressById.values().stream()
                .allMatch(progress -> progress.remainingRuntimeMinutes() != null);
        Long remainingRuntimeMinutes = remainingRuntimeKnown
                ? seriesProgressById.values().stream()
                        .mapToLong(progress -> progress.remainingRuntimeMinutes())
                        .sum()
                : null;

        return new SeriesInProgressAggregateDTO(
                seriesProgressById.size(),
                watchedEpisodeCount,
                totalReleasedEpisodeCount,
                remainingEpisodeCount,
                remainingRuntimeMinutes);
    }

    private Map<UUID, String> loadPostersForOwner(UUID ownerId, List<UserListItem> items) {
        List<UUID> contentIds = items.stream()
                .map(UserListItem::getContent)
                .filter(Objects::nonNull)
                .map(Content::getId)
                .distinct()
                .toList();
        return contentIds.isEmpty()
                ? Map.of()
                : userContentPosterService.findByUserAndContentIds(ownerId, contentIds);
    }

    private String seriesTmdbIdForProgress(Content content) {
        return content.getType() == ContentType.SERIES
                ? content.getTmdbId()
                : content.getSeriesTmdbId();
    }

    private SeasonProgressDTO findSeasonProgress(
            SeriesInProgressResponseDTO seriesProgress, Integer seasonNumber) {
        if (seriesProgress == null || seasonNumber == null) {
            return null;
        }
        return Stream.concat(
                        seriesProgress.seasonProgress().stream(),
                        seriesProgress.completedSeasonProgress().stream())
                .filter(season -> Objects.equals(season.seasonNumber(), seasonNumber))
                .findFirst()
                .orElse(null);
    }

    private boolean isComplete(Double percentage) {
        return percentage != null && percentage >= 100.0;
    }

    private UserListItemScope resolveItemScopeFromLoadedItems(List<UserListItemResponseDTO> items) {
        boolean hasNestedLists = items.stream().anyMatch(item -> item.childList() != null);
        Set<ContentType> types = items.stream()
                .filter(item -> item.content() != null)
                .map(item -> item.content().type())
                .collect(Collectors.toSet());
        return UserListItemScope.resolve(types, hasNestedLists);
    }

    private void assertListIsVisibleTo(UUID viewerId, UserList userList) {
        UUID ownerId = userList.getUser().getId();
        userBlockAccessService.assertContentVisible(viewerId, ownerId);

        if (viewerId.equals(ownerId) || userList.getVisibility() == UserListVisibility.PUBLIC) {
            return;
        }

        if (userList.getVisibility() == UserListVisibility.FOLLOWERS && viewerFollowsTarget(viewerId, ownerId)) {
            return;
        }

        throw new ForbiddenException("This list is private");
    }

    private boolean viewerFollowsTarget(UUID viewerId, UUID targetUserId) {
        return followerRepository.existsByFollowerIdAndFollowedIdAndStatus(viewerId, targetUserId, FollowStatus.ACCEPTED);
    }

    @Override
    @Transactional
    public UserListResponseDTO createUserList(UUID userId, UserListCreationDTO userListCreationDTO) {
        User user = userRepository.findByIdForListCreation(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        LocalDateTime now = LocalDateTime.now();

        UserList userList = UserList.builder()
                .user(user)
                .name(userListCreationDTO.name())
                .description(userListCreationDTO.description())
                .visibility(userListCreationDTO.visibility() != null ? userListCreationDTO.visibility() : UserListVisibility.PUBLIC)
                .rank((int) userListRepository.countByUserIdAndRankIsNotNull(userId) + 1)
                .createdAt(now)
                .updatedAt(now)
                .build();

        return userListMapper.userListToResponseDto(userListRepository.save(userList), List.of(), 0L, 0.0, false, 0L, 0L, 0L, null, null);
    }

    @Override
    @Transactional
    public UserListDetailedResponseDTO createUserListWithItems(UUID userId, UserListBulkCreationDTO userListBulkCreationDTO) {
        List<ContentRefDTO> resolvedContentRefs = userListItemService
                .resolveBulkContentReferences(userListBulkCreationDTO.items());
        User user = userRepository.findByIdForListCreation(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        LocalDateTime now = LocalDateTime.now();

        UserList userList = UserList.builder()
                .user(user)
                .name(userListBulkCreationDTO.name())
                .description(userListBulkCreationDTO.description())
                .visibility(userListBulkCreationDTO.visibility() != null ? userListBulkCreationDTO.visibility() : UserListVisibility.PUBLIC)
                .rank((int) userListRepository.countByUserIdAndRankIsNotNull(userId) + 1)
                .createdAt(now)
                .updatedAt(now)
                .build();

        UserList savedList = userListRepository.save(userList);

        UserListItemsWithState itemsWithState = userListItemService.addItemsWithState(
                userId, savedList.getId(), new UserListItemBulkCreationDTO(userListBulkCreationDTO.items()),
                resolvedContentRefs);
        List<UserListItemResponseDTO> items = itemsWithState.items();
        double watchedPercentage = itemsWithState.watchedPercentage();
        long totalRuntimeMinutes = userListItemService.getTotalRuntimeMinutes(savedList.getId());
        UserListItemScope itemScope = resolveItemScopeFromLoadedItems(items);
        int itemsCount = items.size();
        int itemsTotalPages = items.isEmpty() ? 0 : 1;

        return userListMapper.userListToDetailedResponseDto(savedList, items, watchedPercentage, false,
                itemsCount, 0L, totalRuntimeMinutes, itemScope, 1, itemsCount, itemsCount, itemsTotalPages, false);
    }

    @Override
    @Transactional
    public UserListResponseDTO updateUserList(UUID userId, UUID listId, UserListPatchDTO userListPatchDTO) {
        try {
            return toResponseDto(saveUserListPatch(userId, listId, userListPatchDTO), userId);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("List could not be reordered due to a concurrent update");
        }
    }

    @Override
    @Transactional
    public void updateUserListWithoutRepresentation(UUID userId, UUID listId, UserListPatchDTO userListPatchDTO) {
        try {
            saveUserListPatch(userId, listId, userListPatchDTO);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("List could not be reordered due to a concurrent update");
        }
    }

    private UserList saveUserListPatch(UUID userId, UUID listId, UserListPatchDTO userListPatchDTO) {
        lockUserForListMutation(userId);
        UserList userList = findOwnedList(userId, listId);

        applyPatch(userList, userListPatchDTO);
        userList.setUpdatedAt(LocalDateTime.now());

        if (userListPatchDTO.rank() != null) {
            applyRankChange(userList, userListPatchDTO.rank());
        }
        return userListRepository.saveAndFlush(userList);
    }

    private void applyRankChange(UserList userList, int newRank) {
        UUID userId = userList.getUser().getId();

        if (userList.getRank() == null) {
            long rankedCount = userListRepository.countByUserIdAndRankIsNotNull(userId);
            userList.setRank((int) rankedCount + 1);
            userListRepository.saveAndFlush(userList);
        }

        long currentCount = userListRepository.countByUserIdAndRankIsNotNull(userId);
        int oldRank = userList.getRank();

        if (newRank > currentCount) {
            throw new BadRequestException("rank cannot be greater than " + currentCount + ", the last rank among your lists");
        }

        if (newRank == oldRank) {
            return;
        }

        userList.setRank((int) currentCount + 1);
        userListRepository.saveAndFlush(userList);

        boolean movingForward = newRank < oldRank;
        int rangeStart = movingForward ? newRank : oldRank + 1;
        int rangeEnd = movingForward ? oldRank - 1 : newRank;
        int shiftDelta = movingForward ? 1 : -1;

        userListRepository.parkRanksInRange(userId, rangeStart, rangeEnd, RANK_PARK_OFFSET);
        userListRepository.settleParkedRanks(userId, RANK_PARK_OFFSET, shiftDelta);

        userList.setRank(newRank);
    }

    private void applyPatch(UserList userList, UserListPatchDTO userListPatchDTO) {
        if (userListPatchDTO.name() != null) {
            String newName = userListPatchDTO.name().trim();
            if (newName.isEmpty()) {
                throw new BadRequestException("Name must not be blank");
            }
            if (!newName.equals(userList.getName())) {
                userList.setName(newName);
            }
        }

        if (userListPatchDTO.description() != null && !userListPatchDTO.description().equals(userList.getDescription())) {
            userList.setDescription(userListPatchDTO.description());
        }

        if (userListPatchDTO.visibility() != null && userListPatchDTO.visibility() != userList.getVisibility()) {
            userList.setVisibility(userListPatchDTO.visibility());
        }
    }

    @Override
    @Transactional
    public void deleteUserList(UUID userId, UUID listId) {
        advisoryLock.lock(UserListStructureLock.IDENTITY);
        LockedListDeletion deletion = lockListAndInboundReferencesForDeletion(userId, listId);
        UserList userList = deletion.list();
        Integer deletedRank = userList.getRank();

        importLedger.markDeletedByTarget(userId, "USER_LIST", listId);
        userListItemService.removeItemsReferencingChildLists(List.of(listId));
        if (!deletion.ownedItems().isEmpty()) {
            userListItemRepository.deleteAllByIdInBatch(
                    deletion.ownedItems().stream().map(UserListItem::getId).toList());
            // JPQL bulk deletes bypass the persistence context. The locked items no longer exist.
            deletion.ownedItems().forEach(entityManager::detach);
        }
        userListRepository.delete(userList);
        userListRepository.flush();

        if (deletedRank != null) {
            int nextRank = deletedRank;
            for (UserList laterList : userListRepository
                    .findByUserIdAndRankGreaterThanOrderByRankAscIdAsc(userId, deletedRank)) {
                if (laterList.getRank() != nextRank) {
                    laterList.setRank(nextRank);
                    userListRepository.saveAndFlush(laterList);
                }
                nextRank++;
            }
        }
    }

    private LockedListDeletion lockListAndInboundReferencesForDeletion(UUID userId, UUID listId) {
        findOwnedList(userId, listId);
        Set<UUID> parentListIds = Set.copyOf(
                userListItemRepository.findDistinctParentListIdsByChildListIdIn(List.of(listId)));
        List<UserList> parentSnapshots = parentListIds.isEmpty()
                ? List.of()
                : userListRepository.findByIdInWithUser(parentListIds);

        Map<UUID, UUID> expectedOwnerByListId = new HashMap<>();
        expectedOwnerByListId.put(listId, userId);
        TreeSet<UUID> listIdsToLock = new TreeSet<>(parentListIds);
        listIdsToLock.add(listId);
        TreeSet<UUID> ownerIdsToLock = new TreeSet<>();
        ownerIdsToLock.add(userId);
        for (UserList parent : parentSnapshots) {
            UUID parentId = parent.getId();
            UUID parentOwnerId = parent.getUser().getId();
            expectedOwnerByListId.put(parentId, parentOwnerId);
            ownerIdsToLock.add(parentOwnerId);
        }

        lockOwners(ownerIdsToLock);

        UserList lockedTarget = null;
        for (UUID affectedListId : listIdsToLock) {
            UserList affectedList = userListRepository.findByIdForUpdate(affectedListId)
                    .orElseThrow(() -> new NotFoundException("List not found"));
            entityManager.refresh(affectedList);
            UUID expectedOwnerId = expectedOwnerByListId.get(affectedListId);
            if (expectedOwnerId == null || !expectedOwnerId.equals(affectedList.getUser().getId())) {
                throw new ConflictException("List ownership changed while preparing list deletion");
            }
            if (affectedListId.equals(listId)) {
                if (!userId.equals(affectedList.getUser().getId())) {
                    throw new NotFoundException("List not found");
                }
                lockedTarget = affectedList;
            }
        }
        List<UserListItem> targetItems = List.of();
        for (UUID affectedListId : listIdsToLock) {
            List<UserListItem> items = userListItemRepository.findByUserListIdForUpdateOrderByPositionAsc(affectedListId);
            if (affectedListId.equals(listId)) {
                targetItems = items;
            }
        }

        return new LockedListDeletion(Objects.requireNonNull(lockedTarget), targetItems);
    }

    private record LockedListDeletion(UserList list, List<UserListItem> ownedItems) {
    }

    private void lockOwners(Collection<UUID> ownerIds) {
        ownerIds.stream().sorted().forEach(ownerId -> userRepository.findByIdForListCreation(ownerId)
                .orElseThrow(() -> new NotFoundException("User not found")));
    }

    private void lockUserForListMutation(UUID userId) {
        userRepository.findByIdForListCreation(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
    }

    private UserList findOwnedList(UUID userId, UUID listId) {
        UserList userList = userListRepository.findById(listId)
                .orElseThrow(() -> new NotFoundException("List not found"));

        if (!userList.getUser().getId().equals(userId)) {
            throw new NotFoundException("List not found");
        }

        return userList;
    }
}
