package com.watchwise.watchwise_api.userlist.service.impl;

import com.watchwise.watchwise_api.comment.repository.CommentRepository;
import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.exception.ConflictException;
import com.watchwise.watchwise_api.common.exception.ForbiddenException;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.common.pagination.PageRequestFactory;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.transaction.AdvisoryLock;
import com.watchwise.watchwise_api.common.transaction.UserListStructureLock;
import com.watchwise.watchwise_api.content.dto.ContentRefCreationDTO;
import com.watchwise.watchwise_api.content.dto.ContentRefDTO;
import com.watchwise.watchwise_api.content.dto.ContentStateDTO;
import com.watchwise.watchwise_api.content.dto.WatchStatus;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.mapper.ContentMapper;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.content.service.impl.TmdbCardMetadataResolver;
import com.watchwise.watchwise_api.contentrating.repository.ContentRatingRepository;
import com.watchwise.watchwise_api.contentposter.service.UserContentPosterService;
import com.watchwise.watchwise_api.diaryentry.entity.DiaryEntry;
import com.watchwise.watchwise_api.diaryentry.dto.SeasonProgressDTO;
import com.watchwise.watchwise_api.diaryentry.dto.SeriesInProgressResponseDTO;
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
import com.watchwise.watchwise_api.userlist.dto.UserListItemPageRequest;
import com.watchwise.watchwise_api.userlist.dto.UserListItemResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListItemScope;
import com.watchwise.watchwise_api.userlist.dto.UserListPatchDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListPreviewDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListProgressItemDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListProgressResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListResponseDTO;
import com.watchwise.watchwise_api.userlist.entity.UserList;
import com.watchwise.watchwise_api.userlist.entity.UserListItem;
import com.watchwise.watchwise_api.userlist.entity.UserListVisibility;
import com.watchwise.watchwise_api.userlist.mapper.UserListMapper;
import com.watchwise.watchwise_api.userlist.repository.UserListRepository;
import com.watchwise.watchwise_api.userlist.repository.UserListItemRepository;
import com.watchwise.watchwise_api.userlist.service.UserListItemService;
import com.watchwise.watchwise_api.userlist.service.impl.UserListItemPageReaderImpl;
import com.watchwise.watchwise_api.userlist.service.UserListItemsWithState;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressReader;
import com.watchwise.watchwise_api.seriesprogress.service.SeriesProgressReadResult;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserListServiceImplTest {

    @Mock
    private UserListRepository userListRepository;

    @Mock
    private EntityManager entityManager;

    @Mock
    private AdvisoryLock advisoryLock;

    @Mock
    private UserRepository userRepository;

    @Mock
    private TmdbCardMetadataResolver tmdbCardMetadataResolver;

    @Mock
    private FollowerRepository followerRepository;

    @Mock
    private UserListItemService userListItemService;

    @Mock
    private UserListMapper userListMapper;

    @Mock
    private ContentMapper contentMapper;

    @Mock
    private LikeService likeService;

    @Mock
    private CommentRepository commentRepository;

    @Mock
    private LikeRepository likeRepository;

    @Mock
    private DiaryEntryRepository diaryEntryRepository;

    @Mock
    private ContentRatingRepository contentRatingRepository;

    @Mock
    private UserListItemRepository userListItemRepository;

    @Mock
    private SeriesProgressReader seriesProgressReader;

    @Mock
    private UserContentPosterService userContentPosterService;

    @Mock
    private UserBlockAccessService userBlockAccessService;

    @Mock
    private ImportLedger importLedger;

    @Mock
    private ContentRepository contentRepository;

    @Spy
    private PageRequestFactory pageRequestFactory = new PageRequestFactory();

    @InjectMocks
    private UserListServiceImpl userListService;

    @Captor
    private ArgumentCaptor<UserList> listCaptor;

    @Captor
    private ArgumentCaptor<UserListItemBulkCreationDTO> itemsCaptor;

    @Captor
    private ArgumentCaptor<PageRequest> pageRequestCaptor;

    @Captor
    private ArgumentCaptor<List<UserListVisibility>> visibilitiesCaptor;

    private UUID lucasId;
    private UUID marinaId;
    private User lucas;
    private User marina;
    private final Map<String, List<String>> genresBySeriesId = new java.util.HashMap<>();

    @BeforeEach
    void setUp() {
        lucasId = UUID.randomUUID();
        marinaId = UUID.randomUUID();
        genresBySeriesId.clear();

        lucas = buildUser(lucasId, "lucas", true);
        marina = buildUser(marinaId, "marina", true);

        lenient().when(userRepository.findByIdForListCreation(lucasId)).thenReturn(Optional.of(lucas));
        lenient().when(userRepository.findByIdForListCreation(marinaId)).thenReturn(Optional.of(marina));
        lenient().when(tmdbCardMetadataResolver.resolve(any(), any()))
                .thenReturn(new TmdbLookupResult.Unavailable<>());
        lenient().when(userListRepository.findByIdForUpdate(any(UUID.class)))
                .thenAnswer(invocation -> userListRepository.findById(invocation.getArgument(0)));

        lenient().when(likeService.getLikedListIds(any(), any())).thenReturn(Set.of());
        lenient().when(userContentPosterService.findByUserAndContentIds(any(), any()))
                .thenReturn(Map.of());
        lenient().when(diaryEntryRepository.findPublicEpisodeRatingAggregatesBySeriesTmdbIdIn(any()))
                .thenReturn(List.of());
        lenient().when(diaryEntryRepository.findContentStatsByContentIdIn(any())).thenReturn(List.of());
        lenient().when(contentRatingRepository.findPublicStatsByContentIdIn(any())).thenReturn(List.of());
        lenient().when(contentRepository.findByTypeAndTmdbIdIn(eq(ContentType.SERIES), any()))
                .thenAnswer(invocation -> ((Set<String>) invocation.getArgument(1)).stream()
                        .filter(genresBySeriesId::containsKey)
                        .map(seriesId -> Content.builder().id(UUID.randomUUID()).type(ContentType.SERIES)
                                .tmdbId(seriesId).genres(genresBySeriesId.get(seriesId)).build())
                        .toList());
        ReflectionTestUtils.setField(userListService, "userListItemPageReader", new UserListItemPageReaderImpl(
                userListRepository, followerRepository, userListItemService, likeService, commentRepository,
                diaryEntryRepository, contentRatingRepository, contentRepository, pageRequestFactory,
                userBlockAccessService));
        lenient().when(contentMapper.contentToContentRefDto(any(Content.class)))
                .thenAnswer(invocation -> {
                    Content content = invocation.getArgument(0);
                    return new ContentRefDTO(
                            content.getId(), content.getTmdbId(), content.getType(), content.getSeriesTmdbId(),
                            content.getSeasonNumber(), content.getEpisodeNumber(), content.getIsSeasonFinale(),
                            content.getIsSeriesFinale(), content.getCreatedAt(), content.getUpdatedAt(),
                            content.getRuntimeMinutes(), content.getGenres(), content.getReleaseYear(), content.getCountries());
                });
    }

    // ---------- getUserLists ----------

    @Test
    @DisplayName("[getUserLists] Should Return Mapped Page - When Viewer Is The Profile Owner")
    void shouldReturnMappedPageWhenViewerIsTheProfileOwner() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        UserListResponseDTO dto = buildResponseDto(list);
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        when(userListRepository.findByUserId(eq(lucasId), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(list)));
        when(userListItemService.getPreviewItemsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.countNestedListsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.getWatchedPercentagesByListIds(List.of(list.getId()), lucasId)).thenReturn(Map.of());
        when(userListMapper.userListToResponseDto(list, List.of(), 0L, 0.0, false, 0L, 0L, 0L, null, null)).thenReturn(dto);

        Page<UserListResponseDTO> result = userListService.getUserLists(lucasId, lucasId, 1, 10, null, null, null);

        assertThat(result.getContent()).containsExactly(dto);
    }

    @Test
    @DisplayName("[getUserLists] Should Resolve ContainsContent True - When ContentId Is Given And The List Has That Content")
    void shouldResolveContainsContentTrueWhenContentIdIsGivenAndTheListHasThatContent() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        UUID contentId = UUID.randomUUID();
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        when(userListRepository.findByUserId(eq(lucasId), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(list)));
        when(userListItemService.getPreviewItemsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.countNestedListsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.getWatchedPercentagesByListIds(List.of(list.getId()), lucasId)).thenReturn(Map.of());
        when(userListItemService.getListIdsContainingContent(List.of(list.getId()), contentId)).thenReturn(Set.of(list.getId()));
        when(userListMapper.userListToResponseDto(eq(list), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any()))
                .thenReturn(buildResponseDto(list));

        userListService.getUserLists(lucasId, lucasId, 1, 10, null, null, contentId);

        verify(userListMapper).userListToResponseDto(eq(list), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(),
                any(), eq(true));
    }

    @Test
    @DisplayName("[getUserLists] Should Resolve ContainsContent False - When ContentId Is Given And The List Does Not Have That Content")
    void shouldResolveContainsContentFalseWhenContentIdIsGivenAndTheListDoesNotHaveThatContent() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        UUID contentId = UUID.randomUUID();
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        when(userListRepository.findByUserId(eq(lucasId), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(list)));
        when(userListItemService.getPreviewItemsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.countNestedListsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.getWatchedPercentagesByListIds(List.of(list.getId()), lucasId)).thenReturn(Map.of());
        when(userListItemService.getListIdsContainingContent(List.of(list.getId()), contentId)).thenReturn(Set.of());
        when(userListMapper.userListToResponseDto(eq(list), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any()))
                .thenReturn(buildResponseDto(list));

        userListService.getUserLists(lucasId, lucasId, 1, 10, null, null, contentId);

        verify(userListMapper).userListToResponseDto(eq(list), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(),
                any(), eq(false));
    }

    @Test
    @DisplayName("[getUserLists] Should Never Query List Content Membership - When ContentId Is Not Given")
    void shouldNeverQueryListContentMembershipWhenContentIdIsNotGiven() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        when(userListRepository.findByUserId(eq(lucasId), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(list)));
        when(userListItemService.getPreviewItemsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.countNestedListsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.getWatchedPercentagesByListIds(List.of(list.getId()), lucasId)).thenReturn(Map.of());
        when(userListMapper.userListToResponseDto(eq(list), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any()))
                .thenReturn(buildResponseDto(list));

        userListService.getUserLists(lucasId, lucasId, 1, 10, null, null, null);

        verify(userListItemService, never()).getListIdsContainingContent(any(), any());
        verify(userListMapper).userListToResponseDto(eq(list), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(),
                any(), isNull());
    }

    @Test
    @DisplayName("[getUserLists] Should Populate Preview Items And Nested Lists Count - When Mapping Each List")
    void shouldPopulatePreviewItemsAndNestedListsCountWhenMappingEachList() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        List<ContentRefDTO> previewItems = List.of(
                new ContentRefDTO(UUID.randomUUID(), "550", ContentType.MOVIE, null, null, null, null, null, null, null));
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        when(userListRepository.findByUserId(eq(lucasId), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(list)));
        when(userListItemService.getPreviewItemsByListIds(List.of(list.getId()))).thenReturn(Map.of(list.getId(), previewItems));
        when(userListItemService.countNestedListsByListIds(List.of(list.getId()))).thenReturn(Map.of(list.getId(), 2L));
        when(userListItemService.getWatchedPercentagesByListIds(List.of(list.getId()), lucasId)).thenReturn(Map.of());
        when(userListMapper.userListToResponseDto(list, previewItems, 2L, 0.0, false, 0L, 0L, 0L, null, null)).thenReturn(buildResponseDto(list));

        userListService.getUserLists(lucasId, lucasId, 1, 10, null, null, null);

        verify(userListMapper).userListToResponseDto(list, previewItems, 2L, 0.0, false, 0L, 0L, 0L, null, null);
    }

    @Test
    @DisplayName("[getUserLists] Should Populate ItemsCount, CommentsCount And TotalRuntimeMinutes - When Mapping Each List")
    void shouldPopulateItemsCountCommentsCountAndTotalRuntimeMinutesWhenMappingEachList() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        when(userListRepository.findByUserId(eq(lucasId), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(list)));
        when(userListItemService.getPreviewItemsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.countNestedListsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.getWatchedPercentagesByListIds(List.of(list.getId()), lucasId)).thenReturn(Map.of());
        when(userListItemService.getItemsCountByListIds(List.of(list.getId()))).thenReturn(Map.of(list.getId(), 4L));
        when(userListItemService.getTotalRuntimeMinutesByListIds(List.of(list.getId()))).thenReturn(Map.of(list.getId(), 360L));
        when(commentRepository.countVisibleListComments(lucasId, List.of(list.getId())))
                .thenReturn(List.of(buildListCommentCount(list.getId(), 7L)));
        when(userListMapper.userListToResponseDto(eq(list), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any()))
                .thenReturn(buildResponseDto(list));

        ArgumentCaptor<Long> itemsCountCaptor = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<Long> commentsCountCaptor = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<Long> totalRuntimeMinutesCaptor = ArgumentCaptor.forClass(Long.class);

        userListService.getUserLists(lucasId, lucasId, 1, 10, null, null, null);

        verify(userListMapper).userListToResponseDto(eq(list), any(), anyLong(), anyDouble(), anyBoolean(),
                itemsCountCaptor.capture(), commentsCountCaptor.capture(), totalRuntimeMinutesCaptor.capture(), any(), any());
        assertThat(itemsCountCaptor.getValue()).isEqualTo(4L);
        assertThat(commentsCountCaptor.getValue()).isEqualTo(7L);
        assertThat(totalRuntimeMinutesCaptor.getValue()).isEqualTo(360L);
    }

    private CommentRepository.ListCommentCount buildListCommentCount(UUID listId, long count) {
        return new CommentRepository.ListCommentCount() {
            @Override
            public UUID getListId() {
                return listId;
            }

            @Override
            public long getCount() {
                return count;
            }
        };
    }

    @Test
    @DisplayName("[getUserLists] Should Populate Watched Percentage - Using The Viewer's Own Watch History")
    void shouldPopulateWatchedPercentageUsingTheViewersOwnWatchHistoryOnGetUserLists() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        when(userListRepository.findByUserId(eq(lucasId), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(list)));
        when(userListItemService.getPreviewItemsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.countNestedListsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.getWatchedPercentagesByListIds(List.of(list.getId()), lucasId)).thenReturn(Map.of(list.getId(), 75.0));
        when(userListMapper.userListToResponseDto(list, List.of(), 0L, 75.0, false, 0L, 0L, 0L, null, null)).thenReturn(buildResponseDto(list));

        userListService.getUserLists(lucasId, lucasId, 1, 10, null, null, null);

        verify(userListMapper).userListToResponseDto(list, List.of(), 0L, 75.0, false, 0L, 0L, 0L, null, null);
    }

    @Test
    @DisplayName("[getUserLists] Should Populate Watched Percentage - Using The Viewer's History, Not The Owner's, When Viewing Another User's List")
    void shouldPopulateWatchedPercentageUsingTheViewersHistoryNotTheOwnersWhenViewingAnotherUsersList() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(marinaId, lucasId, FollowStatus.ACCEPTED)).thenReturn(false);
        when(userListRepository.findByUserIdAndVisibilityIn(eq(lucasId), any(), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(list)));
        when(userListItemService.getPreviewItemsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.countNestedListsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.getWatchedPercentagesByListIds(List.of(list.getId()), marinaId)).thenReturn(Map.of(list.getId(), 10.0));
        when(userListMapper.userListToResponseDto(list, List.of(), 0L, 10.0, false, 0L, 0L, 0L, null, null)).thenReturn(buildResponseDto(list));

        userListService.getUserLists(marinaId, lucasId, 1, 10, null, null, null);

        verify(userListItemService).getWatchedPercentagesByListIds(List.of(list.getId()), marinaId);
        verify(userListItemService, never()).getWatchedPercentagesByListIds(List.of(list.getId()), lucasId);
    }

    @Test
    @DisplayName("[getUserLists] Should Return Empty Page - When User Has No Lists")
    void shouldReturnEmptyPageWhenUserHasNoLists() {
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        when(userListRepository.findByUserId(eq(lucasId), any(PageRequest.class))).thenReturn(Page.empty());
        when(userListItemService.getPreviewItemsByListIds(List.of())).thenReturn(Map.of());
        when(userListItemService.countNestedListsByListIds(List.of())).thenReturn(Map.of());
        when(userListItemService.getWatchedPercentagesByListIds(List.of(), lucasId)).thenReturn(Map.of());

        Page<UserListResponseDTO> result = userListService.getUserLists(lucasId, lucasId, 1, 10, null, null, null);

        assertThat(result.getContent()).isEmpty();
        verify(userListMapper, never()).userListToResponseDto(any(), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any());
    }

    @Test
    @DisplayName("[getUserLists] Should Throw NotFoundException - When User Does Not Exist")
    void shouldThrowNotFoundExceptionWhenUserDoesNotExist() {
        when(userRepository.findById(lucasId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userListService.getUserLists(lucasId, lucasId, 1, 10, null, null, null))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("User not found");

        verifyNoInteractions(userListRepository);
    }

    @Test
    @DisplayName("[getUserLists] Should Query All Lists - When Viewer Is The Owner")
    void shouldQueryAllListsWhenViewerIsTheOwner() {
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        when(userListRepository.findByUserId(eq(lucasId), any(PageRequest.class))).thenReturn(Page.empty());

        userListService.getUserLists(lucasId, lucasId, 1, 10, null, null, null);

        verify(userListRepository).findByUserId(eq(lucasId), any(PageRequest.class));
        verify(userListRepository, never()).findByUserIdAndVisibilityIn(any(), any(), any());
        verifyNoInteractions(followerRepository);
    }

    @Test
    @DisplayName("[getUserLists] Should Not Throw - When Owner's Own Profile Is Private")
    void shouldNotThrowWhenOwnersOwnProfileIsPrivate() {
        User privateLucas = buildUser(lucasId, "lucas", false);
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(privateLucas));
        when(userListRepository.findByUserId(eq(lucasId), any(PageRequest.class))).thenReturn(Page.empty());

        userListService.getUserLists(lucasId, lucasId, 1, 10, null, null, null);

        verify(userListRepository).findByUserId(eq(lucasId), any(PageRequest.class));
    }

    @Test
    @DisplayName("[getUserLists] Should Query Only Public Visibility - When Target Profile Is Public And Viewer Does Not Follow")
    void shouldQueryOnlyPublicVisibilityWhenTargetProfileIsPublicAndViewerDoesNotFollow() {
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(marinaId, lucasId, FollowStatus.ACCEPTED)).thenReturn(false);
        when(userListRepository.findByUserIdAndVisibilityIn(eq(lucasId), any(), any(PageRequest.class))).thenReturn(Page.empty());

        userListService.getUserLists(marinaId, lucasId, 1, 10, null, null, null);

        verify(userListRepository).findByUserIdAndVisibilityIn(eq(lucasId), visibilitiesCaptor.capture(), any(PageRequest.class));
        assertThat(visibilitiesCaptor.getValue()).containsExactly(UserListVisibility.PUBLIC);
        verify(userListRepository, never()).findByUserId(any(), any());
    }

    @Test
    @DisplayName("[getUserLists] Should Query Public And Followers Visibility - When Viewer Follows Target")
    void shouldQueryPublicAndFollowersVisibilityWhenViewerFollowsTarget() {
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(marinaId, lucasId, FollowStatus.ACCEPTED)).thenReturn(true);
        when(userListRepository.findByUserIdAndVisibilityIn(eq(lucasId), any(), any(PageRequest.class))).thenReturn(Page.empty());

        userListService.getUserLists(marinaId, lucasId, 1, 10, null, null, null);

        verify(userListRepository).findByUserIdAndVisibilityIn(eq(lucasId), visibilitiesCaptor.capture(), any(PageRequest.class));
        assertThat(visibilitiesCaptor.getValue()).containsExactlyInAnyOrder(UserListVisibility.PUBLIC, UserListVisibility.FOLLOWERS);
    }

    @Test
    void shouldHideListsWhenTargetAndViewerAreBlocked() {
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        org.mockito.Mockito.doThrow(new NotFoundException("Resource not found"))
                .when(userBlockAccessService).assertContentVisible(marinaId, lucasId);

        assertThatThrownBy(() -> userListService.getUserLists(marinaId, lucasId, 1, 10, null, null, null))
                .isInstanceOf(NotFoundException.class);
        verifyNoInteractions(userListRepository);
    }

    @Test
    @DisplayName("[getUserLists] Should Allow Access - When Target Profile Is Private But Viewer Follows Target")
    void shouldAllowAccessWhenTargetProfileIsPrivateButViewerFollowsTarget() {
        User privateLucas = buildUser(lucasId, "lucas", false);
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(privateLucas));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(marinaId, lucasId, FollowStatus.ACCEPTED)).thenReturn(true);
        when(userListRepository.findByUserIdAndVisibilityIn(eq(lucasId), any(), any(PageRequest.class))).thenReturn(Page.empty());

        userListService.getUserLists(marinaId, lucasId, 1, 10, null, null, null);

        verify(userListRepository).findByUserIdAndVisibilityIn(eq(lucasId), any(), any(PageRequest.class));
    }

    @Test
    @DisplayName("[getUserLists] Should Throw ForbiddenException - When Target Profile Is Private And Viewer Does Not Follow")
    void shouldThrowForbiddenExceptionWhenTargetProfileIsPrivateAndViewerDoesNotFollow() {
        User privateLucas = buildUser(lucasId, "lucas", false);
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(privateLucas));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(marinaId, lucasId, FollowStatus.ACCEPTED)).thenReturn(false);

        assertThatThrownBy(() -> userListService.getUserLists(marinaId, lucasId, 1, 10, null, null, null))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("This user profile is private");

        verify(userListRepository, never()).findByUserId(any(), any());
        verify(userListRepository, never()).findByUserIdAndVisibilityIn(any(), any(), any());
    }

    @Test
    @DisplayName("[getUserLists] Should Use Default Page - When Page Number Is Null")
    void shouldUseDefaultPageWhenPageNumberIsNull() {
        stubEmptyOwnListsPage();

        userListService.getUserLists(lucasId, lucasId, null, 10, null, null, null);

        verify(userListRepository).findByUserId(eq(lucasId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageNumber()).isEqualTo(PageRequestFactory.DEFAULT_PAGE);
    }

    @Test
    @DisplayName("[getUserLists] Should Use Default Page - When Page Number Is Zero")
    void shouldUseDefaultPageWhenPageNumberIsZero() {
        stubEmptyOwnListsPage();

        userListService.getUserLists(lucasId, lucasId, 0, 10, null, null, null);

        verify(userListRepository).findByUserId(eq(lucasId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageNumber()).isEqualTo(PageRequestFactory.DEFAULT_PAGE);
    }

    @Test
    @DisplayName("[getUserLists] Should Use Page Number Minus One - When Page Number Is Positive")
    void shouldUsePageNumberMinusOneWhenPageNumberIsPositive() {
        stubEmptyOwnListsPage();

        userListService.getUserLists(lucasId, lucasId, 3, 10, null, null, null);

        verify(userListRepository).findByUserId(eq(lucasId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageNumber()).isEqualTo(2);
    }

    @Test
    @DisplayName("[getUserLists] Should Throw BadRequestException - When Page Number Is Negative")
    void shouldThrowBadRequestExceptionWhenPageNumberIsNegative() {
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));

        assertThatThrownBy(() -> userListService.getUserLists(lucasId, lucasId, -1, 10, null, null, null))
                .isInstanceOf(BadRequestException.class);

        verify(userListRepository, never()).findByUserId(any(), any());
    }

    @Test
    @DisplayName("[getUserLists] Should Use Default Page Size - When Page Size Is Null")
    void shouldUseDefaultPageSizeWhenPageSizeIsNull() {
        stubEmptyOwnListsPage();

        userListService.getUserLists(lucasId, lucasId, 1, null, null, null, null);

        verify(userListRepository).findByUserId(eq(lucasId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageSize()).isEqualTo(10);
    }

    @Test
    @DisplayName("[getUserLists] Should Clamp Page Size To Max Limit - When Page Size Exceeds Limit")
    void shouldClampPageSizeToMaxLimitWhenPageSizeExceedsLimit() {
        stubEmptyOwnListsPage();

        userListService.getUserLists(lucasId, lucasId, 1, 11, null, null, null);

        verify(userListRepository).findByUserId(eq(lucasId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageSize()).isEqualTo(10);
    }

    @Test
    @DisplayName("[getUserLists] Should Use Provided Page Size - When Page Size Is Valid")
    void shouldUseProvidedPageSizeWhenPageSizeIsValid() {
        stubEmptyOwnListsPage();

        userListService.getUserLists(lucasId, lucasId, 1, 10, null, null, null);

        verify(userListRepository).findByUserId(eq(lucasId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageSize()).isEqualTo(10);
    }

    @Test
    @DisplayName("[getUserLists] Should Use Provided Page Size - When Page Size Is At Max Limit")
    void shouldUseProvidedPageSizeWhenPageSizeIsAtMaxLimit() {
        stubEmptyOwnListsPage();

        userListService.getUserLists(lucasId, lucasId, 1, 10, null, null, null);

        verify(userListRepository).findByUserId(eq(lucasId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageSize()).isEqualTo(10);
    }

    @Test
    @DisplayName("[getUserLists] Should Throw BadRequestException - When Page Size Is Below Minimum")
    void shouldThrowBadRequestExceptionWhenPageSizeIsBelowMinimum() {
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));

        assertThatThrownBy(() -> userListService.getUserLists(lucasId, lucasId, 1, 9, null, null, null))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Page size must be greater than or equal to 10");

        verify(userListRepository, never()).findByUserId(any(), any());
    }

    @Test
    @DisplayName("[getUserLists] Should Throw BadRequestException - When Page Size Is Negative")
    void shouldThrowBadRequestExceptionWhenPageSizeIsNegative() {
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));

        assertThatThrownBy(() -> userListService.getUserLists(lucasId, lucasId, 1, -5, null, null, null))
                .isInstanceOf(BadRequestException.class);

        verify(userListRepository, never()).findByUserId(any(), any());
    }

    @Test
    @DisplayName("[getUserLists] Should Throw BadRequestException - When Page Size Is Zero")
    void shouldThrowBadRequestExceptionWhenPageSizeIsZero() {
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));

        assertThatThrownBy(() -> userListService.getUserLists(lucasId, lucasId, 1, 0, null, null, null))
                .isInstanceOf(BadRequestException.class);

        verify(userListRepository, never()).findByUserId(any(), any());
    }

    @Test
    @DisplayName("[getUserLists] Should Throw BadRequestException - When SortBy Is Invalid")
    void shouldThrowBadRequestExceptionWhenSortByIsInvalid() {
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));

        assertThatThrownBy(() -> userListService.getUserLists(lucasId, lucasId, 1, 10, "unknownField", null, null))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("sortBy must be one of: rank, updatedAt, name, likesCount, itemsCount, commentsCount");

        verifyNoInteractions(userListRepository);
    }

    @Test
    @DisplayName("[getUserLists] Should Throw BadRequestException - When SortDirection Is Invalid")
    void shouldThrowBadRequestExceptionWhenSortDirectionIsInvalid() {
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));

        assertThatThrownBy(() -> userListService.getUserLists(lucasId, lucasId, 1, 10, "rank", "DESC", null))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("sortDirection must be one of: asc, desc");

        verifyNoInteractions(userListRepository);
    }

    @Test
    @DisplayName("[getUserLists] Should Use The ItemsCount Native Query - When SortBy Is ItemsCount")
    void shouldUseTheItemsCountNativeQueryWhenSortByIsItemsCount() {
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        when(userListRepository.findByUserIdOrderByItemsCount(eq(lucasId), any(), eq("DESC"), any(PageRequest.class)))
                .thenReturn(Page.empty());

        userListService.getUserLists(lucasId, lucasId, 1, 11, "itemsCount", "desc", null);

        verify(userListRepository).findByUserIdOrderByItemsCount(eq(lucasId), any(), eq("DESC"), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageSize()).isEqualTo(10);
        verifyNoInteractions(userListMapper);
    }

    @Test
    @DisplayName("[getUserLists] Should Use The CommentsCount Native Query - When SortBy Is CommentsCount")
    void shouldUseTheCommentsCountNativeQueryWhenSortByIsCommentsCount() {
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        when(userListRepository.findByUserIdOrderByCommentsCount(eq(lucasId), any(), eq("ASC"), any(PageRequest.class)))
                .thenReturn(Page.empty());

        userListService.getUserLists(lucasId, lucasId, 1, 10, "commentsCount", null, null);

        verify(userListRepository).findByUserIdOrderByCommentsCount(eq(lucasId), any(), eq("ASC"), any(PageRequest.class));
    }

    // ---------- getDiscoverLists ----------

    @Test
    @DisplayName("[getDiscoverLists] Should Return Mapped Public Lists - When They Exist")
    void shouldReturnMappedPublicListsWhenTheyExist() {
        UserList list = buildList(marina, "Marina's public list", null, UserListVisibility.PUBLIC);
        UserListResponseDTO dto = buildResponseDto(list);
        stubResponseMapping(list, lucasId);
        when(userListRepository.findVisibleByVisibility(
                eq(lucasId), eq(UserListVisibility.PUBLIC), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(list)));
        when(userListMapper.userListToResponseDto(list, List.of(), 0L, 0.0, false, 0L, 0L, 0L, null, null))
                .thenReturn(dto);

        Page<UserListResponseDTO> result = userListService.getDiscoverLists(lucasId, 1, 10);

        assertThat(result.getContent()).containsExactly(dto);
        verify(userListRepository).findVisibleByVisibility(
                eq(lucasId), eq(UserListVisibility.PUBLIC), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageNumber()).isZero();
        assertThat(pageRequestCaptor.getValue().getPageSize()).isEqualTo(10);
    }

    @Test
    @DisplayName("[getDiscoverLists] Should Use Page Size Ten - When Page Size Is Missing Or Larger Than Ten")
    void shouldUsePageSizeTenWhenPageSizeIsMissingOrLargerThanTen() {
        UserList list = buildList(marina, "Marina's public list", null, UserListVisibility.PUBLIC);
        stubResponseMapping(list, lucasId);
        when(userListRepository.findVisibleByVisibility(
                eq(lucasId), eq(UserListVisibility.PUBLIC), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(list)));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(),
                anyLong(), anyLong(), anyLong(), any(), any()))
                .thenReturn(buildResponseDto(list));

        userListService.getDiscoverLists(lucasId, 1, null);
        userListService.getDiscoverLists(lucasId, 1, 11);

        verify(userListRepository, times(2)).findVisibleByVisibility(
                eq(lucasId), eq(UserListVisibility.PUBLIC), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getAllValues()).extracting(PageRequest::getPageSize)
                .containsExactly(10, 10);
    }

    @Test
    @DisplayName("[getDiscoverLists] Should Reject Small Page Size - When Page Size Is Less Than Ten")
    void shouldRejectSmallPageSizeWhenPageSizeIsLessThanTen() {
        assertThatThrownBy(() -> userListService.getDiscoverLists(lucasId, 1, 9))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Page size must be greater than or equal to 10");

        verifyNoInteractions(userListRepository);
    }

    // ---------- getLikedLists ----------

    @Test
    @DisplayName("[getLikedLists] Should Return Mapped Page - When User Has Liked Lists")
    void shouldReturnMappedPageWhenUserHasLikedLists() {
        UserList list = buildList(marina, "Marina's list", null, UserListVisibility.PUBLIC);
        UserListResponseDTO dto = buildResponseDto(list);
        when(likeRepository.findLikedListsByUserId(eq(lucasId), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(list)));
        when(userListItemService.getPreviewItemsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.countNestedListsByListIds(List.of(list.getId()))).thenReturn(Map.of());
        when(userListItemService.getWatchedPercentagesByListIds(List.of(list.getId()), lucasId)).thenReturn(Map.of());
        when(userListMapper.userListToResponseDto(list, List.of(), 0L, 0.0, false, 0L, 0L, 0L, null, null)).thenReturn(dto);

        Page<UserListResponseDTO> result = userListService.getLikedLists(lucasId, 1, 10);

        assertThat(result.getContent()).containsExactly(dto);
        verifyNoInteractions(userRepository);
    }

    @Test
    @DisplayName("[getLikedLists] Should Return Empty Page - When User Has Not Liked Any List")
    void shouldReturnEmptyPageWhenUserHasNotLikedAnyList() {
        when(likeRepository.findLikedListsByUserId(eq(lucasId), any(PageRequest.class))).thenReturn(Page.empty());

        Page<UserListResponseDTO> result = userListService.getLikedLists(lucasId, 1, 10);

        assertThat(result.getContent()).isEmpty();
    }

    @Test
    @DisplayName("[getLikedLists] Should Use Default Page - When Page Number Is Null")
    void shouldUseDefaultPageWhenPageNumberIsNullForLikedLists() {
        when(likeRepository.findLikedListsByUserId(eq(lucasId), any(PageRequest.class))).thenReturn(Page.empty());

        userListService.getLikedLists(lucasId, null, 10);

        verify(likeRepository).findLikedListsByUserId(eq(lucasId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageNumber()).isZero();
    }

    @Test
    @DisplayName("[getLikedLists] Should Use Page Number Minus One - When Page Number Is Positive")
    void shouldUsePageNumberMinusOneWhenPageNumberIsPositiveForLikedLists() {
        when(likeRepository.findLikedListsByUserId(eq(lucasId), any(PageRequest.class))).thenReturn(Page.empty());

        userListService.getLikedLists(lucasId, 3, 10);

        verify(likeRepository).findLikedListsByUserId(eq(lucasId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageNumber()).isEqualTo(2);
    }

    @Test
    @DisplayName("[getLikedLists] Should Throw BadRequestException - When Page Number Is Negative")
    void shouldThrowBadRequestExceptionWhenPageNumberIsNegativeForLikedLists() {
        assertThatThrownBy(() -> userListService.getLikedLists(lucasId, -1, 10))
                .isInstanceOf(BadRequestException.class);

        verifyNoInteractions(likeRepository);
    }

    @Test
    @DisplayName("[getLikedLists] Should Use Default Page Size - When Page Size Is Null")
    void shouldUseDefaultPageSizeWhenPageSizeIsNullForLikedLists() {
        when(likeRepository.findLikedListsByUserId(eq(lucasId), any(PageRequest.class))).thenReturn(Page.empty());

        userListService.getLikedLists(lucasId, 1, null);

        verify(likeRepository).findLikedListsByUserId(eq(lucasId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageSize()).isEqualTo(PageRequestFactory.DEFAULT_PAGE_SIZE);
    }

    @Test
    @DisplayName("[getLikedLists] Should Clamp Page Size To Max Limit - When Page Size Exceeds Limit")
    void shouldClampPageSizeToMaxLimitWhenPageSizeExceedsLimitForLikedLists() {
        when(likeRepository.findLikedListsByUserId(eq(lucasId), any(PageRequest.class))).thenReturn(Page.empty());

        userListService.getLikedLists(lucasId, 1, 1001);

        verify(likeRepository).findLikedListsByUserId(eq(lucasId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageSize()).isEqualTo(PageRequestFactory.MAX_PAGE_SIZE);
    }

    @Test
    @DisplayName("[getLikedLists] Should Throw BadRequestException - When Page Size Is Negative")
    void shouldThrowBadRequestExceptionWhenPageSizeIsNegativeForLikedLists() {
        assertThatThrownBy(() -> userListService.getLikedLists(lucasId, 1, -5))
                .isInstanceOf(BadRequestException.class);

        verifyNoInteractions(likeRepository);
    }

    @Test
    @DisplayName("[getLikedLists] Should Throw BadRequestException - When Page Size Is Zero")
    void shouldThrowBadRequestExceptionWhenPageSizeIsZeroForLikedLists() {
        assertThatThrownBy(() -> userListService.getLikedLists(lucasId, 1, 0))
                .isInstanceOf(BadRequestException.class);

        verifyNoInteractions(likeRepository);
    }

    // ---------- getUserListById ----------

    @Test
    @DisplayName("[getUserListById] Should Return Detailed List With Items - When Viewer Is The Owner")
    void shouldReturnDetailedListWithItemsWhenViewerIsTheOwner() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PRIVATE);
        List<UserListItemResponseDTO> items = List.of(buildItemResponseDto(buildContentRef("100", ContentType.MOVIE)));
        UserListDetailedResponseDTO dto = buildDetailedResponseDto(list, items);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(items, 0.0));
        when(userListItemService.getItemScope(list.getId())).thenReturn(UserListItemScope.MOVIE_OR_SERIES);
        when(userListMapper.userListToDetailedResponseDto(eq(list), eq(items), eq(0.0), eq(false), eq(1L), eq(0L), eq(0L),
                eq(UserListItemScope.MOVIE_OR_SERIES), anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean())).thenReturn(dto);

        UserListDetailedResponseDTO result = userListService.getUserListById(lucasId, list.getId(), null, null, null, null, null, null);

        assertThat(result).isEqualTo(dto);
    }

    @Test
    @DisplayName("[getUserListById] Should Preserve Inaccessible Nested List Placeholder Rows - When Reading The Raw Route")
    void shouldPreserveInaccessibleNestedListPlaceholderRowsWhenReadingTheRawRoute() {
        UserList list = buildList(lucas, "Mixed", null, UserListVisibility.PUBLIC);
        UserListItemResponseDTO inaccessiblePlaceholder = new UserListItemResponseDTO(
                UUID.randomUUID(), null, null, 1, null, LocalDateTime.now(), LocalDateTime.now(), null, null);
        UserListItemResponseDTO movie = buildItemResponseDtoWithContent(ContentType.MOVIE, null, null, 2);
        List<UserListItemResponseDTO> allItems = List.of(inaccessiblePlaceholder, movie);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(allItems, 0.0));
        when(userListItemService.getItemScope(list.getId())).thenReturn(UserListItemScope.LIST);
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), eq(2L),
                anyLong(), anyLong(), eq(UserListItemScope.LIST), anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(list, invocation.getArgument(1)));

        userListService.getUserListById(lucasId, list.getId(), null, null, null, null, null, null);

        ArgumentCaptor<List<UserListItemResponseDTO>> itemsCaptor = ArgumentCaptor.forClass(List.class);
        verify(userListMapper).userListToDetailedResponseDto(
                eq(list), itemsCaptor.capture(), anyDouble(), anyBoolean(), eq(2L), anyLong(), anyLong(),
                eq(UserListItemScope.LIST), anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean());
        assertThat(itemsCaptor.getValue()).containsExactlyElementsOf(allItems);
    }

    @Test
    @DisplayName("[getUserListById] Should Keep Full-List Watched Percentage - When Items Are Filtered")
    void shouldKeepFullListWatchedPercentageWhenItemsAreFiltered() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        ContentStateDTO watched = new ContentStateDTO(WatchStatus.WATCHED, null, null, null, null);
        ContentStateDTO unwatched = new ContentStateDTO(WatchStatus.UNWATCHED, null, null, null, null);
        UserListItemResponseDTO watchedMovieBase = buildItemResponseDto(buildContentRef("100", ContentType.MOVIE));
        UserListItemResponseDTO watchedMovie = new UserListItemResponseDTO(
                watchedMovieBase.id(), watchedMovieBase.content(), null, 1, null, null, null, null, watched);
        UserListItemResponseDTO unwatchedSeriesBase = buildItemResponseDto(buildContentRef("200", ContentType.SERIES));
        UserListItemResponseDTO unwatchedSeries = new UserListItemResponseDTO(
                unwatchedSeriesBase.id(), unwatchedSeriesBase.content(), null, 2, null, null, null, null, unwatched);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(List.of(watchedMovie, unwatchedSeries), 50.0));
        when(userListItemService.getItemScope(list.getId())).thenReturn(UserListItemScope.MOVIE_OR_SERIES);
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(list, invocation.getArgument(1)));

        userListService.getUserListById(lucasId, list.getId(), ContentType.MOVIE, null, null, null, null, null);

        ArgumentCaptor<Double> watchedPercentageCaptor = ArgumentCaptor.forClass(Double.class);
        verify(userListMapper).userListToDetailedResponseDto(eq(list), anyList(), watchedPercentageCaptor.capture(), anyBoolean(),
                eq(2L), anyLong(), anyLong(), any(), anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean());
        assertThat(watchedPercentageCaptor.getValue()).isEqualTo(50.0);
    }

    @Test
    @DisplayName("[getUserListById] Should Filter Items By Type")
    void shouldFilterItemsByType() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        UserListItemResponseDTO movieItem = buildItemResponseDtoWithContent(ContentType.MOVIE, null, null, 1);
        UserListItemResponseDTO seriesItem = buildItemResponseDtoWithContent(ContentType.SERIES, null, null, 2);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(List.of(movieItem, seriesItem), 0.0));
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), eq(2L), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(list, invocation.getArgument(1)));

        UserListDetailedResponseDTO result = userListService.getUserListById(lucasId, list.getId(), ContentType.MOVIE, null, null, null, null, null);

        assertThat(result.items()).containsExactly(movieItem);
    }

    @Test
    @DisplayName("[getUserListById] Should Filter Items By Genre")
    void shouldFilterItemsByGenre() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        UserListItemResponseDTO dramaItem = buildItemResponseDtoWithContent(ContentType.MOVIE, null, List.of("Drama"), 1);
        UserListItemResponseDTO comedyItem = buildItemResponseDtoWithContent(ContentType.MOVIE, null, List.of("Comedy"), 2);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(List.of(dramaItem, comedyItem), 0.0));
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), eq(2L), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(list, invocation.getArgument(1)));

        UserListDetailedResponseDTO result = userListService.getUserListById(lucasId, list.getId(), null, "Drama", null, null, null, null);

        assertThat(result.items()).containsExactly(dramaItem);
    }

    @Test
    @DisplayName("[getUserListById] Should Clamp Episode List Page Size To 24 And Return Second Page")
    void shouldClampEpisodeListPageSizeTo24AndReturnSecondPage() {
        UserList list = buildList(lucas, "Episodes", null, UserListVisibility.PUBLIC);
        List<UserListItemResponseDTO> allItems = IntStream.rangeClosed(1, 30)
                .mapToObj(position -> buildItemResponseDtoWithContent(ContentType.EPISODE, null, List.of("Drama"), position))
                .toList();
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(allItems, 0.0));
        when(userListItemService.getItemScope(list.getId())).thenReturn(UserListItemScope.EPISODE);

        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(),
                anyLong(), anyLong(), anyLong(), any(), anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(call -> buildDetailedResponseDto(list, call.getArgument(1)));

        userListService.getUserListById(lucasId, list.getId(), null, null, null, null, 2, 99);

        ArgumentCaptor<List<UserListItemResponseDTO>> itemsCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<Long> itemsCountCaptor = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<Integer> itemsPageCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> itemsSizeCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Long> itemsTotalElementsCaptor = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<Integer> itemsTotalPagesCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Boolean> itemsHasNextCaptor = ArgumentCaptor.forClass(Boolean.class);
        verify(userListMapper).userListToDetailedResponseDto(
                eq(list), itemsCaptor.capture(), anyDouble(), anyBoolean(), itemsCountCaptor.capture(),
                anyLong(), anyLong(), eq(UserListItemScope.EPISODE), itemsPageCaptor.capture(),
                itemsSizeCaptor.capture(), itemsTotalElementsCaptor.capture(), itemsTotalPagesCaptor.capture(),
                itemsHasNextCaptor.capture());

        assertThat(itemsCaptor.getValue()).containsExactlyElementsOf(allItems.subList(24, 30));
        assertThat(itemsPageCaptor.getValue()).isEqualTo(2);
        assertThat(itemsSizeCaptor.getValue()).isEqualTo(24);
        assertThat(itemsTotalElementsCaptor.getValue()).isEqualTo(30L);
        assertThat(itemsTotalPagesCaptor.getValue()).isEqualTo(2);
        assertThat(itemsHasNextCaptor.getValue()).isFalse();
        assertThat(itemsCountCaptor.getValue()).isEqualTo(30L);
    }

    @Test
    @DisplayName("[getUserListById] Should Clamp Non-Episode List Page Size To 30")
    void shouldClampNonEpisodeListPageSizeTo30() {
        UserList list = buildList(lucas, "Movies", null, UserListVisibility.PUBLIC);
        List<UserListItemResponseDTO> allItems = IntStream.rangeClosed(1, 31)
                .mapToObj(position -> buildItemResponseDtoWithContent(ContentType.MOVIE, null, List.of("Drama"), position))
                .toList();
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(allItems, 0.0));
        when(userListItemService.getItemScope(list.getId())).thenReturn(UserListItemScope.MOVIE_OR_SERIES);

        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(),
                anyLong(), anyLong(), anyLong(), any(), anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(call -> buildDetailedResponseDto(list, call.getArgument(1)));

        userListService.getUserListById(lucasId, list.getId(), null, null, null, null, 1, 99);

        ArgumentCaptor<List<UserListItemResponseDTO>> itemsCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<Long> itemsCountCaptor = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<Integer> itemsPageCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> itemsSizeCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Long> itemsTotalElementsCaptor = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<Integer> itemsTotalPagesCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Boolean> itemsHasNextCaptor = ArgumentCaptor.forClass(Boolean.class);
        verify(userListMapper).userListToDetailedResponseDto(
                eq(list), itemsCaptor.capture(), anyDouble(), anyBoolean(), itemsCountCaptor.capture(),
                anyLong(), anyLong(), eq(UserListItemScope.MOVIE_OR_SERIES), itemsPageCaptor.capture(),
                itemsSizeCaptor.capture(), itemsTotalElementsCaptor.capture(), itemsTotalPagesCaptor.capture(),
                itemsHasNextCaptor.capture());

        assertThat(itemsCaptor.getValue()).containsExactlyElementsOf(allItems.subList(0, 30));
        assertThat(itemsPageCaptor.getValue()).isEqualTo(1);
        assertThat(itemsSizeCaptor.getValue()).isEqualTo(30);
        assertThat(itemsTotalElementsCaptor.getValue()).isEqualTo(31L);
        assertThat(itemsTotalPagesCaptor.getValue()).isEqualTo(2);
        assertThat(itemsHasNextCaptor.getValue()).isTrue();
        assertThat(itemsCountCaptor.getValue()).isEqualTo(31L);
    }

    @Test
    @DisplayName("[getUserListById] Should Return An Empty Page With Unchanged Metadata - When Requested Page Is Beyond The End")
    void shouldReturnAnEmptyPageWithUnchangedMetadataWhenRequestedPageIsBeyondTheEnd() {
        UserList list = buildList(lucas, "Movies", null, UserListVisibility.PUBLIC);
        List<UserListItemResponseDTO> allItems = IntStream.rangeClosed(1, 31)
                .mapToObj(position -> buildItemResponseDtoWithContent(ContentType.MOVIE, null, List.of("Drama"), position))
                .toList();
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(allItems, 0.0));
        when(userListItemService.getItemScope(list.getId())).thenReturn(UserListItemScope.MOVIE_OR_SERIES);

        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(),
                anyLong(), anyLong(), anyLong(), any(), anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(call -> buildDetailedResponseDto(list, call.getArgument(1)));

        userListService.getUserListById(lucasId, list.getId(), null, null, null, null, 3, 99);

        ArgumentCaptor<List<UserListItemResponseDTO>> itemsCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<Integer> itemsPageCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> itemsSizeCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Long> itemsTotalElementsCaptor = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<Integer> itemsTotalPagesCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Boolean> itemsHasNextCaptor = ArgumentCaptor.forClass(Boolean.class);
        verify(userListMapper).userListToDetailedResponseDto(
                eq(list), itemsCaptor.capture(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(),
                eq(UserListItemScope.MOVIE_OR_SERIES), itemsPageCaptor.capture(), itemsSizeCaptor.capture(),
                itemsTotalElementsCaptor.capture(), itemsTotalPagesCaptor.capture(), itemsHasNextCaptor.capture());

        assertThat(itemsCaptor.getValue()).isEmpty();
        assertThat(itemsPageCaptor.getValue()).isEqualTo(3);
        assertThat(itemsSizeCaptor.getValue()).isEqualTo(30);
        assertThat(itemsTotalElementsCaptor.getValue()).isEqualTo(31L);
        assertThat(itemsTotalPagesCaptor.getValue()).isEqualTo(2);
        assertThat(itemsHasNextCaptor.getValue()).isFalse();
    }

    @Test
    @DisplayName("[getUserListById] Should Reject A Zero Page Number")
    void shouldRejectAZeroPageNumber() {
        UserList list = buildList(lucas, "Movies", null, UserListVisibility.PUBLIC);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));

        assertThatThrownBy(() -> userListService.getUserListById(
                lucasId, list.getId(), null, null, null, null, 0, null))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Page number must be greater than 0");

        verify(userListMapper, never()).userListToDetailedResponseDto(
                any(), anyList(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean());
    }

    @Test
    @DisplayName("[getUserListById] Should Apply Type And Genre Before Pagination")
    void shouldApplyTypeAndGenreBeforePagination() {
        UserList list = buildList(lucas, "Mixed", null, UserListVisibility.PUBLIC);
        List<UserListItemResponseDTO> nonMatchingItems = List.of(
                buildItemResponseDtoWithContent(ContentType.MOVIE, null, List.of("Drama"), 1),
                buildItemResponseDtoWithContent(ContentType.EPISODE, null, List.of("Comedy"), 2),
                buildItemResponseDtoWithContent(ContentType.MOVIE, null, List.of("Drama"), 3),
                buildItemResponseDtoWithContent(ContentType.EPISODE, null, List.of("Comedy"), 4));
        List<UserListItemResponseDTO> matchingItems = IntStream.rangeClosed(5, 30)
                .mapToObj(position -> buildItemResponseDtoWithContent(ContentType.EPISODE, null, List.of("Drama"), position))
                .toList();
        List<UserListItemResponseDTO> allItems = new ArrayList<>(nonMatchingItems);
        allItems.addAll(matchingItems);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(allItems, 0.0));
        when(userListItemService.getItemScope(list.getId())).thenReturn(UserListItemScope.MIXED);

        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(),
                anyLong(), anyLong(), anyLong(), any(), anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(call -> buildDetailedResponseDto(list, call.getArgument(1)));

        userListService.getUserListById(lucasId, list.getId(), ContentType.EPISODE, "Drama", null, null, 2, 24);

        ArgumentCaptor<List<UserListItemResponseDTO>> itemsCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<Long> itemsCountCaptor = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<Integer> itemsPageCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> itemsSizeCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Long> itemsTotalElementsCaptor = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<Integer> itemsTotalPagesCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Boolean> itemsHasNextCaptor = ArgumentCaptor.forClass(Boolean.class);
        verify(userListMapper).userListToDetailedResponseDto(
                eq(list), itemsCaptor.capture(), anyDouble(), anyBoolean(), itemsCountCaptor.capture(),
                anyLong(), anyLong(), eq(UserListItemScope.MIXED), itemsPageCaptor.capture(),
                itemsSizeCaptor.capture(), itemsTotalElementsCaptor.capture(), itemsTotalPagesCaptor.capture(),
                itemsHasNextCaptor.capture());

        assertThat(itemsCaptor.getValue()).containsExactlyElementsOf(matchingItems.subList(24, 26));
        assertThat(itemsPageCaptor.getValue()).isEqualTo(2);
        assertThat(itemsSizeCaptor.getValue()).isEqualTo(24);
        assertThat(itemsTotalElementsCaptor.getValue()).isEqualTo(26L);
        assertThat(itemsTotalPagesCaptor.getValue()).isEqualTo(2);
        assertThat(itemsHasNextCaptor.getValue()).isFalse();
        assertThat(itemsCountCaptor.getValue()).isEqualTo(30L);
    }

    @Test
    @DisplayName("[getUserListById] Should Sort Items By Duration Descending")
    void shouldSortItemsByDurationDescending() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        UserListItemResponseDTO shortItem = buildItemResponseDtoWithContent(ContentType.MOVIE, 90, null, 1);
        UserListItemResponseDTO longItem = buildItemResponseDtoWithContent(ContentType.MOVIE, 180, null, 2);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(List.of(shortItem, longItem), 0.0));
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), eq(2L), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(list, invocation.getArgument(1)));

        UserListDetailedResponseDTO result = userListService.getUserListById(lucasId, list.getId(), null, null, "duration", "desc", null, null);

        assertThat(result.items()).containsExactly(longItem, shortItem);
    }

    @Test
    @DisplayName("[getUserListById] Should Sort Series By Persisted Average Runtime - When Total Runtime Is Larger")
    void shouldSortSeriesByPersistedAverageRuntimeWhenTotalRuntimeIsLarger() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        UserListItemResponseDTO seriesItem = buildItemResponseDtoWithContent(ContentType.SERIES, 48, null, 1);
        UserListItemResponseDTO movieItem = buildItemResponseDtoWithContent(ContentType.MOVIE, 120, null, 2);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(List.of(seriesItem, movieItem), 0.0));
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), eq(2L), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(list, invocation.getArgument(1)));

        UserListDetailedResponseDTO result = userListService.getUserListById(
                lucasId, list.getId(), null, null, "duration", "asc", null, null);

        assertThat(result.items()).containsExactly(seriesItem, movieItem);
    }

    @Test
    @DisplayName("[getUserListById] Should Treat Null Series Average As Zero - When Sorting By Duration")
    void shouldTreatNullSeriesAverageAsZeroWhenSortingByDuration() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        UserListItemResponseDTO seriesWithoutAverage = buildItemResponseDtoWithContent(ContentType.SERIES, null, null, 1);
        UserListItemResponseDTO shortMovie = buildItemResponseDtoWithContent(ContentType.MOVIE, 1, null, 2);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(List.of(shortMovie, seriesWithoutAverage), 0.0));
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), eq(2L), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(list, invocation.getArgument(1)));

        UserListDetailedResponseDTO result = userListService.getUserListById(
                lucasId, list.getId(), null, null, "duration", "asc", null, null);

        assertThat(result.items()).containsExactly(seriesWithoutAverage, shortMovie);
    }

    @Test
    @DisplayName("[getUserListById] Should Throw BadRequestException - When Item SortBy Is Invalid")
    void shouldThrowBadRequestExceptionWhenItemSortByIsInvalid() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));

        assertThatThrownBy(() -> userListService.getUserListById(lucasId, list.getId(), null, null, "unknownField", null, null, null))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("sortBy must be one of: position, dateAdded, duration, episodeAvgRating, globalEpisodeAvgRating, contentAvgRating");

        verifyNoInteractions(userListItemService);
    }

    @Test
    @DisplayName("[getUserListById] Should Throw BadRequestException - When Item SortDirection Is Invalid")
    void shouldThrowBadRequestExceptionWhenItemSortDirectionIsInvalid() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));

        assertThatThrownBy(() -> userListService.getUserListById(lucasId, list.getId(), null, null, "duration", "DESC", null, null))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("sortDirection must be one of: asc, desc");

        verifyNoInteractions(userListItemService);
    }

    @Test
    @DisplayName("[getUserListById] Should Return Owner, Public Episode, And Direct Content Averages")
    void shouldReturnOwnerPublicEpisodeAndDirectContentAverages() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        UserListItemResponseDTO series = buildRatingItem(ContentType.SERIES, "100", null, null, null, 1);
        UserListItemResponseDTO season = buildRatingItem(ContentType.SEASON, null, "100", 1, null, 2);
        UserListItemResponseDTO episode = buildRatingItem(ContentType.EPISODE, null, "100", 1, 2, 3);
        UserListItemResponseDTO movie = buildRatingItem(ContentType.MOVIE, "500", null, null, null, 4);
        UserListItemResponseDTO nested = buildNestedListItem(5);
        List<UserListItemResponseDTO> items = List.of(series, season, episode, movie, nested);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(items, 0.0));
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), eq(5L), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(list, invocation.getArgument(1)));
        when(diaryEntryRepository.findScoredEpisodeEntriesByUserIdAndSeriesTmdbIdIn(lucasId, Set.of("100")))
                .thenReturn(List.of(
                        buildEpisodeEntry("100", 1, 1, 4),
                        buildEpisodeEntry("100", 1, 2, 6)));
        doReturn(List.of(
                buildPublicEpisodeRatingAggregate("100", 1, 1, 8L, 1L),
                buildPublicEpisodeRatingAggregate("100", 1, 2, 10L, 1L)))
                .when(diaryEntryRepository).findPublicEpisodeRatingAggregatesBySeriesTmdbIdIn(Set.of("100"));
        doReturn(List.of(
                buildContentStats(episode.content().id(), 8.5),
                buildContentStats(movie.content().id(), 9.0)))
                .when(diaryEntryRepository).findContentStatsByContentIdIn(Set.of(
                        episode.content().id(), movie.content().id()));
        doReturn(List.of(
                buildPublicRatingStats(series.content().id(), 7.0),
                buildPublicRatingStats(season.content().id(), 6.5)))
                .when(contentRatingRepository).findPublicStatsByContentIdIn(Set.of(
                        series.content().id(), season.content().id()));

        UserListDetailedResponseDTO result = userListService.getUserListById(
                lucasId, list.getId(), null, null, null, null, null, null);

        assertThat(result.items()).containsExactly(
                series.withRatingAverages(5.0, 9.0, 7.0),
                season.withRatingAverages(5.0, 9.0, 6.5),
                episode.withRatingAverages(6.0, 10.0, 8.5),
                movie.withRatingAverages(null, null, 9.0),
                nested.withRatingAverages(null, null, null));
    }

    @Test
    @DisplayName("[getUserListById] Should Weight Public Series And Season Averages By Rating Counts")
    void shouldWeightPublicSeriesAndSeasonAveragesByRatingCounts() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        UserListItemResponseDTO series = buildRatingItem(ContentType.SERIES, "100", null, null, null, 1);
        UserListItemResponseDTO season = buildRatingItem(ContentType.SEASON, null, "100", 1, null, 2);
        UserListItemResponseDTO firstEpisode = buildRatingItem(ContentType.EPISODE, null, "100", 1, 1, 3);
        UserListItemResponseDTO secondEpisode = buildRatingItem(ContentType.EPISODE, null, "100", 1, 2, 4);
        UserListItemResponseDTO unratedSeason = buildRatingItem(ContentType.SEASON, null, "100", 2, null, 5);
        List<UserListItemResponseDTO> items = List.of(series, season, firstEpisode, secondEpisode, unratedSeason);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(items, 0.0));
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), eq(5L), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(list, invocation.getArgument(1)));
        doReturn(List.of(
                buildPublicEpisodeRatingAggregate("100", 1, 1, 14L, 2L),
                buildPublicEpisodeRatingAggregate("100", 1, 2, 10L, 1L)))
                .when(diaryEntryRepository).findPublicEpisodeRatingAggregatesBySeriesTmdbIdIn(Set.of("100"));

        UserListDetailedResponseDTO result = userListService.getUserListById(
                lucasId, list.getId(), null, null, null, null, null, null);

        assertThat(result.items()).containsExactly(
                series.withRatingAverages(null, 8.0, null),
                season.withRatingAverages(null, 8.0, null),
                firstEpisode.withRatingAverages(null, 7.0, null),
                secondEpisode.withRatingAverages(null, 10.0, null),
                unratedSeason.withRatingAverages(null, null, null));
    }

    @Test
    @DisplayName("[getUserListById] Should Sort By Public Episode Average In Both Directions With Nulls Last")
    void shouldSortByPublicEpisodeAverageInBothDirectionsWithNullsLast() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        UserListItemResponseDTO lowPublic = buildRatingItem(ContentType.SERIES, "100", null, null, null, 1);
        UserListItemResponseDTO highPublic = buildRatingItem(ContentType.SERIES, "200", null, null, null, 2);
        UserListItemResponseDTO unratedMovie = buildRatingItem(ContentType.MOVIE, "300", null, null, null, 3);
        List<UserListItemResponseDTO> items = List.of(unratedMovie, highPublic, lowPublic);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(items, 0.0));
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), eq(3L), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(list, invocation.getArgument(1)));
        when(diaryEntryRepository.findScoredEpisodeEntriesByUserIdAndSeriesTmdbIdIn(lucasId, Set.of("100", "200")))
                .thenReturn(List.of(
                        buildEpisodeEntry("100", 1, 1, 10),
                        buildEpisodeEntry("200", 1, 1, 1)));
        doReturn(List.of(
                buildPublicEpisodeRatingAggregate("100", 1, 1, 2L, 1L),
                buildPublicEpisodeRatingAggregate("200", 1, 1, 8L, 1L)))
                .when(diaryEntryRepository).findPublicEpisodeRatingAggregatesBySeriesTmdbIdIn(Set.of("100", "200"));

        UserListDetailedResponseDTO ascending = userListService.getUserListById(
                lucasId, list.getId(), null, null, "globalEpisodeAvgRating", "asc", null, null);
        UserListDetailedResponseDTO descending = userListService.getUserListById(
                lucasId, list.getId(), null, null, "globalEpisodeAvgRating", "desc", null, null);

        assertThat(ascending.items()).extracting(UserListItemResponseDTO::id)
                .containsExactly(lowPublic.id(), highPublic.id(), unratedMovie.id());
        assertThat(descending.items()).extracting(UserListItemResponseDTO::id)
                .containsExactly(highPublic.id(), lowPublic.id(), unratedMovie.id());
        assertThat(ascending.items().getFirst().episodeAverageRating()).isEqualTo(10.0);
        assertThat(ascending.items().getFirst().globalEpisodeAverageRating()).isEqualTo(2.0);
    }

    @Test
    @DisplayName("[getUserListById] Should Sort By Direct Content Average In Both Directions With Nulls Last")
    void shouldSortByDirectContentAverageInBothDirectionsWithNullsLast() {
        UserList list = buildList(lucas, "Movies", null, UserListVisibility.PUBLIC);
        UserListItemResponseDTO lowRated = buildRatingItem(ContentType.MOVIE, "100", null, null, null, 1);
        UserListItemResponseDTO highRated = buildRatingItem(ContentType.MOVIE, "200", null, null, null, 2);
        UserListItemResponseDTO unrated = buildRatingItem(ContentType.MOVIE, "300", null, null, null, 3);
        List<UserListItemResponseDTO> items = List.of(unrated, highRated, lowRated);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(items, 0.0));
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), eq(3L), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(list, invocation.getArgument(1)));
        doReturn(List.of(
                buildContentStats(lowRated.content().id(), 3.0),
                buildContentStats(highRated.content().id(), 9.0)))
                .when(diaryEntryRepository).findContentStatsByContentIdIn(Set.of(
                        lowRated.content().id(), highRated.content().id(), unrated.content().id()));

        UserListDetailedResponseDTO ascending = userListService.getUserListById(
                lucasId, list.getId(), null, null, "contentAvgRating", "asc", null, null);
        UserListDetailedResponseDTO descending = userListService.getUserListById(
                lucasId, list.getId(), null, null, "contentAvgRating", "desc", null, null);

        assertThat(ascending.items()).extracting(UserListItemResponseDTO::id)
                .containsExactly(lowRated.id(), highRated.id(), unrated.id());
        assertThat(descending.items()).extracting(UserListItemResponseDTO::id)
                .containsExactly(highRated.id(), lowRated.id(), unrated.id());
        verify(diaryEntryRepository, never()).findScoredEpisodeEntriesByUserIdAndSeriesTmdbIdIn(any(), any());
        verify(diaryEntryRepository, never()).findPublicEpisodeRatingAggregatesBySeriesTmdbIdIn(any());
    }

    @Test
    @DisplayName("[getUserListById] Should Reject Private Owner Average Sort Before Loading Item State")
    void shouldRejectPrivateOwnerAverageSortBeforeLoadingItemState() {
        User privateOwner = buildUser(lucasId, "lucas", false);
        UserList list = buildList(privateOwner, "Public list", null, UserListVisibility.PUBLIC);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(marinaId, lucasId, FollowStatus.ACCEPTED))
                .thenReturn(false);

        assertThatThrownBy(() -> userListService.getUserListById(
                marinaId, list.getId(), null, null, "episodeAvgRating", "desc", null, null))
                .isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(userListItemService, userListMapper, diaryEntryRepository);
    }

    @Test
    @DisplayName("[getUserListById] Should Redact Private Owner Average And Keep Public Aggregates")
    void shouldRedactPrivateOwnerAverageAndKeepPublicAggregates() {
        User privateOwner = buildUser(lucasId, "lucas", false);
        UserList list = buildList(privateOwner, "Public list", null, UserListVisibility.PUBLIC);
        UserListItemResponseDTO series = buildRatingItem(ContentType.SERIES, "100", null, null, null, 1);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(marinaId, lucasId, FollowStatus.ACCEPTED))
                .thenReturn(false);
        when(userListItemService.getItemsWithState(marinaId, list.getId()))
                .thenReturn(new UserListItemsWithState(List.of(series), 0.0));
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), eq(1L), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(list, invocation.getArgument(1)));
        doReturn(List.of(buildPublicEpisodeRatingAggregate("100", 1, 1, 8L, 1L)))
                .when(diaryEntryRepository).findPublicEpisodeRatingAggregatesBySeriesTmdbIdIn(Set.of("100"));
        doReturn(List.of(buildPublicRatingStats(series.content().id(), 7.0)))
                .when(contentRatingRepository).findPublicStatsByContentIdIn(Set.of(series.content().id()));

        UserListDetailedResponseDTO result = userListService.getUserListById(
                marinaId, list.getId(), null, null, null, null, null, null);

        assertThat(result.items()).containsExactly(series.withRatingAverages(null, 8.0, 7.0));
        verify(diaryEntryRepository, never())
                .findScoredEpisodeEntriesByUserIdAndSeriesTmdbIdIn(any(), any());
    }

    @Test
    @DisplayName("[getUserListById] Should Allow Owner And Accepted Follower To See And Sort By Owner Averages")
    void shouldAllowOwnerAndAcceptedFollowerToSeeAndSortByOwnerAverages() {
        User privateOwner = buildUser(lucasId, "lucas", false);
        UserList list = buildList(privateOwner, "Public list", null, UserListVisibility.PUBLIC);
        UserListItemResponseDTO lowRated = buildRatingItem(ContentType.SERIES, "100", null, null, null, 1);
        UserListItemResponseDTO highRated = buildRatingItem(ContentType.SERIES, "200", null, null, null, 2);
        List<UserListItemResponseDTO> items = List.of(lowRated, highRated);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(marinaId, lucasId, FollowStatus.ACCEPTED))
                .thenReturn(true);
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(items, 0.0));
        when(userListItemService.getItemsWithState(marinaId, list.getId()))
                .thenReturn(new UserListItemsWithState(items, 0.0));
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), eq(2L), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(list, invocation.getArgument(1)));
        when(diaryEntryRepository.findScoredEpisodeEntriesByUserIdAndSeriesTmdbIdIn(lucasId, Set.of("100", "200")))
                .thenReturn(List.of(
                        buildEpisodeEntry("100", 1, 1, 3),
                        buildEpisodeEntry("200", 1, 1, 9)));

        UserListDetailedResponseDTO ownerResult = userListService.getUserListById(
                lucasId, list.getId(), null, null, "episodeAvgRating", "desc", null, null);
        UserListDetailedResponseDTO followerResult = userListService.getUserListById(
                marinaId, list.getId(), null, null, "episodeAvgRating", "desc", null, null);

        assertThat(ownerResult.items()).extracting(UserListItemResponseDTO::id)
                .containsExactly(highRated.id(), lowRated.id());
        assertThat(followerResult.items()).extracting(UserListItemResponseDTO::id)
                .containsExactly(highRated.id(), lowRated.id());
        assertThat(ownerResult.items()).extracting(UserListItemResponseDTO::episodeAverageRating)
                .containsExactly(9.0, 3.0);
        assertThat(followerResult.items()).extracting(UserListItemResponseDTO::episodeAverageRating)
                .containsExactly(9.0, 3.0);
    }

    private DiaryEntryRepository.PublicEpisodeRatingAggregate buildPublicEpisodeRatingAggregate(
            String seriesTmdbId, int seasonNumber, int episodeNumber, long scoreSum, long scoreCount) {
        DiaryEntryRepository.PublicEpisodeRatingAggregate aggregate =
                mock(DiaryEntryRepository.PublicEpisodeRatingAggregate.class);
        when(aggregate.getSeriesTmdbId()).thenReturn(seriesTmdbId);
        when(aggregate.getSeasonNumber()).thenReturn(seasonNumber);
        when(aggregate.getEpisodeNumber()).thenReturn(episodeNumber);
        when(aggregate.getScoreSum()).thenReturn(scoreSum);
        when(aggregate.getScoreCount()).thenReturn(scoreCount);
        return aggregate;
    }

    private DiaryEntry buildEpisodeEntry(String seriesTmdbId, int seasonNumber, int episodeNumber, int score) {
        LocalDateTime now = LocalDateTime.now();
        Content content = Content.builder()
                .id(UUID.randomUUID())
                .type(ContentType.EPISODE)
                .seriesTmdbId(seriesTmdbId)
                .seasonNumber(seasonNumber)
                .episodeNumber(episodeNumber)
                .createdAt(now)
                .updatedAt(now)
                .build();
        return DiaryEntry.builder()
                .id(UUID.randomUUID())
                .user(lucas)
                .content(content)
                .score(score)
                .watchNumber(1)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    private UserListItemResponseDTO buildItemResponseDtoWithContent(ContentType type, Integer runtimeMinutes, List<String> genres, int position) {
        LocalDateTime now = LocalDateTime.now();
        String seriesId = type == ContentType.SEASON || type == ContentType.EPISODE ? "series-" + position : null;
        if (seriesId != null) {
            genresBySeriesId.put(seriesId, genres);
        }
        ContentRefDTO content = new ContentRefDTO(UUID.randomUUID(),
                type == ContentType.MOVIE || type == ContentType.SERIES ? "100" : null,
                type, seriesId, type == ContentType.SEASON || type == ContentType.EPISODE ? 1 : null,
                type == ContentType.EPISODE ? 1 : null, null, null, now, now, runtimeMinutes,
                type == ContentType.SEASON || type == ContentType.EPISODE ? null : genres);
        return new UserListItemResponseDTO(UUID.randomUUID(), content, null, position, null, now, now);
    }

    @Test
    @DisplayName("[getUserListById] Should Populate Watched Percentage - Using The Viewer's Own Watch History, Not The Owner's")
    void shouldPopulateWatchedPercentageUsingTheViewersOwnWatchHistoryNotTheOwnersOnGetById() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        List<UserListItemResponseDTO> items = List.of(buildItemResponseDto(buildContentRef("100", ContentType.MOVIE)));
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(marinaId, list.getId()))
                .thenReturn(new UserListItemsWithState(items, 50.0));
        when(userListItemService.getItemScope(list.getId())).thenReturn(UserListItemScope.MOVIE_OR_SERIES);
        when(userListMapper.userListToDetailedResponseDto(eq(list), eq(items), eq(50.0), eq(false), eq(1L), eq(0L), eq(0L),
                eq(UserListItemScope.MOVIE_OR_SERIES), anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean())).thenReturn(buildDetailedResponseDto(list, items));

        userListService.getUserListById(marinaId, list.getId(), null, null, null, null, null, null);

        verify(userListItemService).getItemsWithState(marinaId, list.getId());
        verify(userListItemService, never()).getWatchedPercentage(any(), any());
    }

    @Test
    @DisplayName("[getUserListById] Should Return Detailed List - When List Is Public And Viewer Is A Different User")
    void shouldReturnDetailedListWhenListIsPublicAndViewerIsADifferentUser() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(marinaId, list.getId()))
                .thenReturn(new UserListItemsWithState(List.of(), 0.0));
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean())).thenReturn(buildDetailedResponseDto(list, List.of()));

        UserListDetailedResponseDTO result = userListService.getUserListById(marinaId, list.getId(), null, null, null, null, null, null);

        assertThat(result).isNotNull();
        verifyNoInteractions(followerRepository);
    }

    @Test
    @DisplayName("[getUserListById] Should Return Detailed List - When List Is Followers-Only And Viewer Follows The Owner")
    void shouldReturnDetailedListWhenListIsFollowersOnlyAndViewerFollowsTheOwner() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.FOLLOWERS);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(marinaId, lucasId, FollowStatus.ACCEPTED)).thenReturn(true);
        when(userListItemService.getItemsWithState(marinaId, list.getId()))
                .thenReturn(new UserListItemsWithState(List.of(), 0.0));
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean())).thenReturn(buildDetailedResponseDto(list, List.of()));

        UserListDetailedResponseDTO result = userListService.getUserListById(marinaId, list.getId(), null, null, null, null, null, null);

        assertThat(result).isNotNull();
    }

    @Test
    @DisplayName("[getUserListById] Should Throw ForbiddenException - When List Is Followers-Only And Viewer Does Not Follow The Owner")
    void shouldThrowForbiddenExceptionWhenListIsFollowersOnlyAndViewerDoesNotFollowTheOwner() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.FOLLOWERS);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(marinaId, lucasId, FollowStatus.ACCEPTED)).thenReturn(false);

        assertThatThrownBy(() -> userListService.getUserListById(marinaId, list.getId(), null, null, null, null, null, null))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("This list is private");

        verifyNoInteractions(userListItemService);
    }

    @Test
    @DisplayName("[getUserListById] Should Throw ForbiddenException - When List Is Private And Viewer Is A Different User")
    void shouldThrowForbiddenExceptionWhenListIsPrivateAndViewerIsADifferentUser() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PRIVATE);
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));

        assertThatThrownBy(() -> userListService.getUserListById(marinaId, list.getId(), null, null, null, null, null, null))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("This list is private");

        verifyNoInteractions(userListItemService);
    }

    @Test
    @DisplayName("[getUserListById] Should Throw NotFoundException - When List Does Not Exist")
    void shouldThrowNotFoundExceptionWhenListDoesNotExistOnGetById() {
        UUID missingId = UUID.randomUUID();
        when(userListRepository.findByIdWithUser(missingId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userListService.getUserListById(lucasId, missingId, null, null, null, null, null, null))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("List not found");
    }

    @Test
    @DisplayName("[getUserListById] Should Pass The Resolved ItemScope To The Mapper - When List Has Content Items")
    void shouldPassTheResolvedItemScopeToTheMapperWhenListHasContentItems() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        UserListItemResponseDTO movieItem = buildItemResponseDto(buildContentRef("550", ContentType.MOVIE));
        when(userListRepository.findByIdWithUser(list.getId())).thenReturn(Optional.of(list));
        when(userListItemService.getItemsWithState(lucasId, list.getId()))
                .thenReturn(new UserListItemsWithState(List.of(movieItem), 0.0));
        when(userListItemService.getItemScope(list.getId())).thenReturn(UserListItemScope.MOVIE_OR_SERIES);
        when(userListMapper.userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(),
                eq(UserListItemScope.MOVIE_OR_SERIES), anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenReturn(buildDetailedResponseDto(list, List.of(movieItem)));

        userListService.getUserListById(lucasId, list.getId(), null, null, null, null, null, null);

        verify(userListMapper).userListToDetailedResponseDto(eq(list), anyList(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(),
                eq(UserListItemScope.MOVIE_OR_SERIES), anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean());
    }

    @Test
    void shouldReadOnlyScreenFieldsWithoutSocialOrListMetadataQueries() {
        UserList list = buildList(lucas, "Movies", null, UserListVisibility.PUBLIC);
        Content movie = buildContent(ContentType.MOVIE, "100", null, null, null);
        movie.setRuntimeMinutes(120);
        var item = buildContentItem(list, movie, 1);
        when(userListRepository.findById(list.getId())).thenReturn(Optional.of(list));
        when(userListItemRepository.findByUserListIdWithContentAndChildListOrderByPositionAsc(list.getId()))
                .thenReturn(List.of(item));
        when(diaryEntryRepository.findWatchedDirectContentIds(marinaId, Set.of(movie.getId())))
                .thenReturn(Set.of(movie.getId()));

        var response = userListService.getUserListProgressScreen(marinaId, list.getId());

        assertThat(response.watchedItems()).isEqualTo(1);
        assertThat(response.watchedPercentage()).isEqualTo(100);
        assertThat(response.movieProgress().watchedRuntimeMinutes()).isEqualTo(120);
        assertThat(response.items()).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(item.getId());
            assertThat(row.content().id()).isEqualTo(movie.getId());
            assertThat(row.seriesProgress()).isNull();
        });
        org.mockito.Mockito.verifyNoInteractions(commentRepository, likeService, userListItemService,
                userContentPosterService, seriesProgressReader, contentMapper);
    }
    // ---------- getUserListProgress ----------

    @Test
    void shouldExcludeBlockedAuthorsFromListProgressCommentCount() {
        UserList list = buildList(lucas, "Movies", null, UserListVisibility.PUBLIC);
        when(userListRepository.findById(list.getId())).thenReturn(Optional.of(list));
        org.mockito.Mockito.lenient().when(commentRepository.countVisibleListComments(marinaId, List.of(list.getId())))
                .thenReturn(List.of(new CommentRepository.ListCommentCount() {
                    public UUID getListId() { return list.getId(); }
                    public long getCount() { return 1L; }
                }));

        UserListProgressResponseDTO result = userListService.getUserListProgress(marinaId, list.getId());

        assertThat(result.commentsCount()).isEqualTo(1L);
        verify(commentRepository, never()).countByListId(any());
    }

    @Test
    @DisplayName("[getUserListProgress] Should Return Aggregated Movie Progress Without Item State - When The List Contains Movie Items")
    void shouldReturnAggregatedMovieProgressWithoutItemStateWhenTheListContainsMovieItems() {
        UserList list = buildList(lucas, "Movies", null, UserListVisibility.PUBLIC);
        Content firstMovie = buildContent(ContentType.MOVIE, "100", null, null, null);
        firstMovie.setRuntimeMinutes(120);
        Content secondMovie = buildContent(ContentType.MOVIE, "200", null, null, null);
        secondMovie.setRuntimeMinutes(90);
        Content thirdMovie = buildContent(ContentType.MOVIE, "300", null, null, null);
        thirdMovie.setRuntimeMinutes(120);
        List<UserListItem> items = List.of(
                buildContentItem(list, firstMovie, 1),
                buildContentItem(list, secondMovie, 2),
                buildContentItem(list, thirdMovie, 3));
        Set<UUID> contentIds = Set.of(firstMovie.getId(), secondMovie.getId(), thirdMovie.getId());

        when(userListRepository.findById(list.getId())).thenReturn(Optional.of(list));
        when(userListItemRepository.findByUserListIdWithContentAndChildListOrderByPositionAsc(list.getId()))
                .thenReturn(items);
        when(diaryEntryRepository.findWatchedDirectContentIds(marinaId, contentIds))
                .thenReturn(Set.of(firstMovie.getId(), secondMovie.getId()));
        when(userListItemService.getItemScope(list.getId())).thenReturn(UserListItemScope.MOVIE_OR_SERIES);

        UserListProgressResponseDTO result = userListService.getUserListProgress(marinaId, list.getId());

        assertThat(result.totalItems()).isEqualTo(3);
        assertThat(result.watchedItems()).isEqualTo(2);
        assertThat(result.watchedPercentage()).isEqualTo(200.0 / 3.0 * 1.0);
        assertThat(result.movieProgress().totalItems()).isEqualTo(3);
        assertThat(result.movieProgress().watchedItems()).isEqualTo(2);
        assertThat(result.movieProgress().remainingItems()).isEqualTo(1);
        assertThat(result.movieProgress().totalRuntimeMinutes()).isEqualTo(330);
        assertThat(result.movieProgress().watchedRuntimeMinutes()).isEqualTo(210);
        assertThat(result.movieProgress().remainingRuntimeMinutes()).isEqualTo(120);
        assertThat(result.seriesProgressAggregate().totalSeriesCount()).isZero();
        assertThat(result.seriesProgressAggregate().watchedEpisodeCount()).isZero();
        assertThat(result.seriesProgressAggregate().remainingRuntimeMinutes()).isZero();
        assertThat(result.items()).extracting(UserListProgressItemDTO::seriesProgress)
                .containsOnlyNulls();
        assertThat(result.items()).extracting(UserListProgressItemDTO::seasonProgress)
                .containsOnlyNulls();
        verifyNoInteractions(seriesProgressReader);
        verify(diaryEntryRepository).findWatchedDirectContentIds(marinaId, contentIds);
    }

    @Test
    @DisplayName("[getUserListProgress] Should Return Every Series With Viewer Progress - When The List Contains Series Items")
    void shouldReturnEverySeriesWithViewerProgressWhenTheListContainsSeriesItems() {
        UserList list = buildList(lucas, "Series", null, UserListVisibility.PUBLIC);
        Content firstSeries = buildContent(ContentType.SERIES, "1396", null, null, null);
        Content secondSeries = buildContent(ContentType.SERIES, "94605", null, null, null);
        List<UserListItem> items = List.of(
                buildContentItem(list, firstSeries, 1),
                buildContentItem(list, secondSeries, 2));
        SeriesInProgressResponseDTO zeroProgress = new SeriesInProgressResponseDTO(
                "1396", null, null, null, 2L, 10, 20.0, List.of(), null, null,
                80L, 10, 500, null, 8L, 420L);
        SeriesInProgressResponseDTO completedProgress = new SeriesInProgressResponseDTO(
                "94605", 2, 5, LocalDateTime.now().toLocalDate(), 10L, 10, 100.0, List.of(),
                2, 5, 400L, 10, 500, null, 0L, 0L);

        when(userListRepository.findById(list.getId())).thenReturn(Optional.of(list));
        when(userListItemRepository.findByUserListIdWithContentAndChildListOrderByPositionAsc(list.getId()))
                .thenReturn(items);
        when(seriesProgressReader.readForSeriesIds(marinaId, List.of("1396", "94605")))
                .thenReturn(new SeriesProgressReadResult(
                        Map.of("1396", zeroProgress, "94605", completedProgress), null));
        when(userListItemService.getItemScope(list.getId())).thenReturn(UserListItemScope.MOVIE_OR_SERIES);

        UserListProgressResponseDTO result = userListService.getUserListProgress(marinaId, list.getId());

        assertThat(result.items()).extracting(UserListProgressItemDTO::seriesProgress)
                .containsExactly(zeroProgress, completedProgress);
        assertThat(result.watchedItems()).isEqualTo(1);
        assertThat(result.seriesProgressAggregate().totalSeriesCount()).isEqualTo(2);
        assertThat(result.seriesProgressAggregate().watchedEpisodeCount()).isEqualTo(12);
        assertThat(result.seriesProgressAggregate().totalReleasedEpisodeCount()).isEqualTo(20);
        assertThat(result.seriesProgressAggregate().remainingEpisodeCount()).isEqualTo(8);
        assertThat(result.seriesProgressAggregate().remainingRuntimeMinutes()).isEqualTo(420);
        verify(seriesProgressReader).readForSeriesIds(marinaId, List.of("1396", "94605"));
        verifyNoInteractions(diaryEntryRepository);
    }

    @Test
    @DisplayName("[getUserListProgress] Should Preserve Null Aggregate Runtime And Series Counts - When One Series Runtime Is Unknown")
    void shouldPreserveNullAggregateRuntimeAndSeriesCountsWhenOneSeriesRuntimeIsUnknown() {
        UserList list = buildList(lucas, "Series", null, UserListVisibility.PUBLIC);
        Content knownSeries = buildContent(ContentType.SERIES, "1396", null, null, null);
        Content unknownSeries = buildContent(ContentType.SERIES, "94605", null, null, null);
        List<UserListItem> items = List.of(
                buildContentItem(list, knownSeries, 1),
                buildContentItem(list, unknownSeries, 2));
        SeriesInProgressResponseDTO knownProgress = new SeriesInProgressResponseDTO(
                "1396", 2, 5, LocalDateTime.now().toLocalDate(), 2L, 10, 20.0, List.of(),
                2, 5, 80L, 10, 500, null, 8L, 420L);
        SeriesInProgressResponseDTO unknownProgress = new SeriesInProgressResponseDTO(
                "94605", 1, 2, LocalDateTime.now().toLocalDate(), 3L, 6, 50.0, List.of(),
                1, 2, null, 6, 240, null, 3L, null);

        when(userListRepository.findById(list.getId())).thenReturn(Optional.of(list));
        when(userListItemRepository.findByUserListIdWithContentAndChildListOrderByPositionAsc(list.getId()))
                .thenReturn(items);
        when(seriesProgressReader.readForSeriesIds(marinaId, List.of("1396", "94605")))
                .thenReturn(new SeriesProgressReadResult(
                        Map.of("1396", knownProgress, "94605", unknownProgress), null));
        when(userListItemService.getItemScope(list.getId())).thenReturn(UserListItemScope.MOVIE_OR_SERIES);

        UserListProgressResponseDTO result = userListService.getUserListProgress(marinaId, list.getId());

        assertThat(result.watchedItems()).isZero();
        assertThat(result.seriesProgressAggregate().totalSeriesCount()).isEqualTo(2);
        assertThat(result.seriesProgressAggregate().watchedEpisodeCount()).isEqualTo(5);
        assertThat(result.seriesProgressAggregate().totalReleasedEpisodeCount()).isEqualTo(16);
        assertThat(result.seriesProgressAggregate().remainingEpisodeCount()).isEqualTo(11);
        assertThat(result.seriesProgressAggregate().remainingRuntimeMinutes()).isNull();
        verify(seriesProgressReader).readForSeriesIds(marinaId, List.of("1396", "94605"));
    }

    @Test
    void shouldPreserveCompletedSeasonAndSpecialEpisodeWithoutCountingTheParentTwice() {
        UserList list = buildList(lucas, "Hierarchy", null, UserListVisibility.PUBLIC);
        Content series = buildContent(ContentType.SERIES, "1396", null, null, null);
        Content season = buildContent(ContentType.SEASON, null, "1396", 1, null);
        Content special = buildContent(ContentType.EPISODE, null, "1396", 0, 1);
        SeasonProgressDTO completed = new SeasonProgressDTO(1, 3L, 3, 100.0);
        SeasonProgressDTO partial = new SeasonProgressDTO(2, 1L, 3, 100.0 / 3);
        SeriesInProgressResponseDTO progress = new SeriesInProgressResponseDTO(
                "1396", 2, 1, null, 4L, 6, 400.0 / 6, List.of(partial),
                2, 1, 80L, 6, 120, null, 2L, 40L)
                .withCompletedSeasonProgress(List.of(completed));

        when(userListRepository.findById(list.getId())).thenReturn(Optional.of(list));
        when(userListItemRepository.findByUserListIdWithContentAndChildListOrderByPositionAsc(list.getId()))
                .thenReturn(List.of(buildContentItem(list, season, 1),
                        buildContentItem(list, special, 2), buildContentItem(list, series, 3)));
        when(seriesProgressReader.readForSeriesIds(marinaId, List.of("1396")))
                .thenReturn(new SeriesProgressReadResult(Map.of("1396", progress), null));
        when(diaryEntryRepository.findWatchedDirectContentIds(marinaId, Set.of(special.getId())))
                .thenReturn(Set.of(special.getId()));
        when(userListItemService.getItemScope(list.getId())).thenReturn(UserListItemScope.MIXED);

        UserListProgressResponseDTO result = userListService.getUserListProgress(marinaId, list.getId());

        assertThat(result.items()).extracting(UserListProgressItemDTO::position).containsExactly(1, 2, 3);
        assertThat(result.items().get(0).seasonProgress()).isEqualTo(completed);
        assertThat(result.items().get(1).seriesProgress()).isNull();
        assertThat(result.items().get(1).seasonProgress()).isNull();
        assertThat(result.items().get(2).seriesProgress().completedSeasonProgress()).containsExactly(completed);
        assertThat(result.items().get(2).seriesProgress().seasonProgress()).containsExactly(partial);
        assertThat(result.watchedItems()).isEqualTo(2);
        assertThat(result.totalItems()).isEqualTo(3);
        assertThat(result.movieProgress().totalItems()).isZero();
        assertThat(result.seriesProgressAggregate().totalSeriesCount()).isEqualTo(1);
        assertThat(result.seriesProgressAggregate().totalReleasedEpisodeCount()).isEqualTo(6);
        assertThat(result.seriesProgressAggregate().watchedEpisodeCount()).isEqualTo(4);
        verify(seriesProgressReader).readForSeriesIds(marinaId, List.of("1396"));
    }

    @Test
    @DisplayName("[getUserListProgress] Should Reject A Nested-List List - When The List Contains Nested Items")
    void shouldRejectANestedListListWhenTheListContainsNestedItems() {
        UserList list = buildList(lucas, "Nested", null, UserListVisibility.PUBLIC);
        UserList childList = buildList(lucas, "Child", null, UserListVisibility.PUBLIC);
        UserListItem nestedItem = UserListItem.builder()
                .id(UUID.randomUUID())
                .userList(list)
                .childList(childList)
                .position(1)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        when(userListRepository.findById(list.getId())).thenReturn(Optional.of(list));
        when(userListItemRepository.findByUserListIdWithContentAndChildListOrderByPositionAsc(list.getId()))
                .thenReturn(List.of(nestedItem));

        assertThatThrownBy(() -> userListService.getUserListProgress(lucasId, list.getId()))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("List progress is only available for content lists");

        verifyNoInteractions(diaryEntryRepository, seriesProgressReader);
    }

    @Test
    @DisplayName("[getUserListProgress] Should Throw ForbiddenException - When List Is Private To Another User")
    void shouldThrowForbiddenExceptionWhenListIsPrivateToAnotherUser() {
        UserList list = buildList(lucas, "Private", null, UserListVisibility.PRIVATE);
        when(userListRepository.findById(list.getId())).thenReturn(Optional.of(list));

        assertThatThrownBy(() -> userListService.getUserListProgress(marinaId, list.getId()))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("This list is private");

        verifyNoInteractions(userListItemRepository, diaryEntryRepository, seriesProgressReader);
    }

    // ---------- createUserList ----------

    @Test
    @DisplayName("[createUserList] Should Save New List With Provided Fields")
    void shouldSaveNewListWithProvidedFields() {
        when(userListRepository.save(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        UserListResponseDTO result = userListService.createUserList(
                lucasId, new UserListCreationDTO("Best sci-fi of the 90s", "A curated list", UserListVisibility.PRIVATE));

        assertThat(result.name()).isEqualTo("Best sci-fi of the 90s");
        verify(userRepository).findByIdForListCreation(lucasId);
        verify(userRepository).findByIdForListCreation(lucasId);
        verify(userListRepository).save(listCaptor.capture());
        assertThat(listCaptor.getValue().getUser()).isEqualTo(lucas);
        assertThat(listCaptor.getValue().getName()).isEqualTo("Best sci-fi of the 90s");
        assertThat(listCaptor.getValue().getDescription()).isEqualTo("A curated list");
        assertThat(listCaptor.getValue().getVisibility()).isEqualTo(UserListVisibility.PRIVATE);
        assertThat(listCaptor.getValue().getCreatedAt()).isNotNull();
        assertThat(listCaptor.getValue().getUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("[createUserList] Should Assign Rank One Past The Current Ranked Lists Count")
    void shouldAssignRankOnePastTheCurrentRankedListsCountOnCreate() {
        when(userListRepository.countByUserIdAndRankIsNotNull(lucasId)).thenReturn(3L);
        when(userListRepository.save(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.createUserList(lucasId, new UserListCreationDTO("My list", null, null));

        verify(userListRepository).save(listCaptor.capture());
        assertThat(listCaptor.getValue().getRank()).isEqualTo(4);
    }

    @Test
    @DisplayName("[createUserList] Should Map With Empty Preview And Zero Nested Lists Count - Without Querying Items")
    void shouldMapWithEmptyPreviewAndZeroNestedListsCountWithoutQueryingItemsOnCreate() {
        when(userListRepository.save(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), eq(List.of()), eq(0L), eq(0.0), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any()))
                .thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.createUserList(lucasId, new UserListCreationDTO("My list", null, null));

        verify(userListMapper).userListToResponseDto(any(UserList.class), eq(List.of()), eq(0L), eq(0.0), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any());
        verifyNoInteractions(userListItemService);
    }

    @Test
    @DisplayName("[createUserList] Should Default Visibility To Public - When Omitted")
    void shouldDefaultVisibilityToPublicWhenOmitted() {
        when(userListRepository.save(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.createUserList(lucasId, new UserListCreationDTO("My list", null, null));

        verify(userListRepository).save(listCaptor.capture());
        assertThat(listCaptor.getValue().getVisibility()).isEqualTo(UserListVisibility.PUBLIC);
    }

    @Test
    @DisplayName("[createUserList] Should Persist A Null Description - When Omitted")
    void shouldPersistANullDescriptionWhenOmitted() {
        when(userListRepository.save(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.createUserList(lucasId, new UserListCreationDTO("My list", null, UserListVisibility.PUBLIC));

        verify(userListRepository).save(listCaptor.capture());
        assertThat(listCaptor.getValue().getDescription()).isNull();
    }

    // ---------- createUserListWithItems ----------

    @Test
    @DisplayName("[createUserListWithItems] Should Create List And Add All Items In Order")
    void shouldCreateListAndAddAllItemsInOrderWhenPayloadIsValid() {
        when(userListRepository.save(any(UserList.class))).thenAnswer(invocation -> {
            UserList list = invocation.getArgument(0);
            list.setId(UUID.randomUUID());
            return list;
        });

        ContentRefCreationDTO movieRef = buildContentRef("100", ContentType.MOVIE);
        ContentRefCreationDTO seriesRef = buildContentRef("200", ContentType.SERIES);
        UserListItemResponseDTO movieItem = buildItemResponseDto(movieRef);
        UserListItemResponseDTO seriesItem = buildItemResponseDto(seriesRef);
        List<ContentRefDTO> resolvedContentRefs = List.of(movieItem.content(), seriesItem.content());

        when(userListItemService.resolveBulkContentReferences(List.of(movieRef, seriesRef)))
                .thenReturn(resolvedContentRefs);
        when(userListItemService.addItemsWithState(eq(lucasId), any(UUID.class),
                any(UserListItemBulkCreationDTO.class), anyList()))
                .thenReturn(new UserListItemsWithState(List.of(movieItem, seriesItem), 0.0));
        when(userListItemService.getTotalRuntimeMinutes(any(UUID.class))).thenReturn(270L);
        when(userListMapper.userListToDetailedResponseDto(any(UserList.class), anyList(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(invocation.getArgument(0), invocation.getArgument(1)));

        UserListDetailedResponseDTO result = userListService.createUserListWithItems(
                lucasId, new UserListBulkCreationDTO("Best sci-fi of the 90s", "A curated list", UserListVisibility.PRIVATE, List.of(movieRef, seriesRef)));

        InOrder lockOrder = inOrder(userListItemService, userRepository, userListRepository);
        lockOrder.verify(userListItemService).resolveBulkContentReferences(List.of(movieRef, seriesRef));
        lockOrder.verify(userRepository).findByIdForListCreation(lucasId);
        lockOrder.verify(userListRepository).save(any(UserList.class));
        lockOrder.verify(userListItemService).addItemsWithState(
                eq(lucasId), any(UUID.class), any(UserListItemBulkCreationDTO.class), eq(resolvedContentRefs));
        assertThat(result.name()).isEqualTo("Best sci-fi of the 90s");
        assertThat(result.items()).containsExactly(movieItem, seriesItem);

        verify(userListRepository).save(listCaptor.capture());
        assertThat(listCaptor.getValue().getVisibility()).isEqualTo(UserListVisibility.PRIVATE);

        verify(userListItemService).addItemsWithState(
                eq(lucasId), any(UUID.class), itemsCaptor.capture(), eq(resolvedContentRefs));
        assertThat(itemsCaptor.getValue().items()).containsExactly(movieRef, seriesRef);
        verify(userListMapper).userListToDetailedResponseDto(any(UserList.class), anyList(), anyDouble(), anyBoolean(),
                eq(2L), eq(0L), eq(270L), any(), eq(1), eq(2), eq(2L), eq(1), eq(false));
    }

    @Test
    @DisplayName("[createUserListWithItems] Should Not Resolve State Again - When Batch Items Are Already Resolved")
    void shouldNotResolveStateAgainWhenBatchItemsAreAlreadyResolved() {
        UUID savedListId = UUID.randomUUID();
        when(userListRepository.save(any(UserList.class))).thenAnswer(invocation -> {
            UserList list = invocation.getArgument(0);
            list.setId(savedListId);
            return list;
        });
        ContentRefCreationDTO movieRef = buildContentRef("100", ContentType.MOVIE);
        ContentRefDTO resolvedRef = buildItemResponseDto(movieRef).content();
        when(userListItemService.resolveBulkContentReferences(List.of(movieRef))).thenReturn(List.of(resolvedRef));
        when(userListItemService.addItemsWithState(eq(lucasId), any(UUID.class),
                any(UserListItemBulkCreationDTO.class), anyList()))
                .thenReturn(new UserListItemsWithState(List.of(buildItemResponseDto(movieRef)), 100.0));
        when(userListMapper.userListToDetailedResponseDto(any(UserList.class), anyList(), eq(100.0), anyBoolean(), anyLong(), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(invocation.getArgument(0), invocation.getArgument(1)));

        userListService.createUserListWithItems(
                lucasId, new UserListBulkCreationDTO("My list", null, null, List.of(movieRef)));

        verify(userListItemService, never()).getWatchedPercentage(any(UUID.class), any(UUID.class));
        verify(userListMapper).userListToDetailedResponseDto(any(UserList.class), anyList(), eq(100.0), anyBoolean(), anyLong(), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean());
    }

    @Test
    @DisplayName("[createUserListWithItems] Should Default Visibility To Public - When Omitted")
    void shouldDefaultVisibilityToPublicWhenOmittedOnBulkCreate() {
        when(userListRepository.save(any(UserList.class))).thenAnswer(invocation -> {
            UserList list = invocation.getArgument(0);
            list.setId(UUID.randomUUID());
            return list;
        });
        ContentRefCreationDTO movieRef = buildContentRef("100", ContentType.MOVIE);
        ContentRefDTO resolvedRef = buildItemResponseDto(movieRef).content();
        when(userListItemService.resolveBulkContentReferences(List.of(movieRef))).thenReturn(List.of(resolvedRef));
        when(userListItemService.addItemsWithState(eq(lucasId), any(UUID.class),
                any(UserListItemBulkCreationDTO.class), anyList()))
                .thenReturn(new UserListItemsWithState(List.of(buildItemResponseDto(movieRef)), 0.0));
        when(userListMapper.userListToDetailedResponseDto(any(UserList.class), anyList(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(),
                anyInt(), anyInt(), anyLong(), anyInt(), anyBoolean()))
                .thenAnswer(invocation -> buildDetailedResponseDto(invocation.getArgument(0), invocation.getArgument(1)));

        userListService.createUserListWithItems(lucasId, new UserListBulkCreationDTO("My list", null, null, List.of(movieRef)));

        verify(userListRepository).save(listCaptor.capture());
        assertThat(listCaptor.getValue().getVisibility()).isEqualTo(UserListVisibility.PUBLIC);
    }

    @Test
    @DisplayName("[createUserListWithItems] Should Propagate Exception - When Adding Items Fails")
    void shouldPropagateExceptionWhenAddingItemsFails() {
        when(userListRepository.save(any(UserList.class))).thenAnswer(invocation -> {
            UserList list = invocation.getArgument(0);
            list.setId(UUID.randomUUID());
            return list;
        });
        ContentRefCreationDTO movieRef = buildContentRef("100", ContentType.MOVIE);
        ContentRefCreationDTO duplicateRef = buildContentRef("100", ContentType.MOVIE);
        ContentRefDTO resolvedRef = buildItemResponseDto(movieRef).content();
        when(userListItemService.resolveBulkContentReferences(List.of(movieRef, duplicateRef)))
                .thenReturn(List.of(resolvedRef, resolvedRef));
        when(userListItemService.addItemsWithState(eq(lucasId), any(UUID.class),
                any(UserListItemBulkCreationDTO.class), anyList()))
                .thenThrow(new ConflictException("This content is already in the list"));

        assertThatThrownBy(() -> userListService.createUserListWithItems(
                lucasId, new UserListBulkCreationDTO("My list", null, UserListVisibility.PUBLIC, List.of(movieRef, duplicateRef))))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This content is already in the list");

        verifyNoInteractions(userListMapper);
    }

    // ---------- updateUserList ----------

    @Test
    @DisplayName("[updateUserList] Should Update Name, Description And Visibility - When All Provided")
    void shouldUpdateNameDescriptionAndVisibilityWhenAllProvided() {
        UserList existing = buildList(lucas, "Old name", "Old description", UserListVisibility.PUBLIC);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        UserListResponseDTO result = userListService.updateUserList(
                lucasId, existing.getId(), new UserListPatchDTO("New name", "New description", UserListVisibility.PRIVATE));

        assertThat(result.name()).isEqualTo("New name");
        assertThat(existing.getName()).isEqualTo("New name");
        assertThat(existing.getDescription()).isEqualTo("New description");
        assertThat(existing.getVisibility()).isEqualTo(UserListVisibility.PRIVATE);
    }

    @Test
    @DisplayName("[updateUserList] Should Populate Preview Items And Nested Lists Count - From The List's Actual Items")
    void shouldPopulatePreviewItemsAndNestedListsCountFromTheListsActualItemsOnUpdate() {
        UserList existing = buildList(lucas, "Old name", "Old description", UserListVisibility.PUBLIC);
        List<ContentRefDTO> previewItems = List.of(
                new ContentRefDTO(UUID.randomUUID(), "550", ContentType.MOVIE, null, null, null, null, null, null, null));
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListItemService.getPreviewItems(existing.getId())).thenReturn(previewItems);
        when(userListItemService.countNestedLists(existing.getId())).thenReturn(1L);
        when(userListMapper.userListToResponseDto(existing, previewItems, 1L, 0.0, false, 0L, 0L, 0L, null, null)).thenReturn(buildResponseDto(existing));

        userListService.updateUserList(lucasId, existing.getId(), new UserListPatchDTO(null, null, null));

        verify(userListMapper).userListToResponseDto(existing, previewItems, 1L, 0.0, false, 0L, 0L, 0L, null, null);
    }

    @Test
    @DisplayName("[updateUserList] Should Query And Pass The Real ItemScope To The Mapper - When List Has Content Items")
    void shouldQueryAndPassTheRealItemScopeToTheMapperOnUpdate() {
        UserList existing = buildList(lucas, "Old name", "Old description", UserListVisibility.PUBLIC);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListItemService.getItemScopeByListIds(List.of(existing.getId()), Map.of(existing.getId(), 0L)))
                .thenReturn(Map.of(existing.getId(), UserListItemScope.MOVIE_OR_SERIES));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(),
                eq(UserListItemScope.MOVIE_OR_SERIES), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.updateUserList(lucasId, existing.getId(), new UserListPatchDTO(null, null, null));

        verify(userListMapper).userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(),
                eq(UserListItemScope.MOVIE_OR_SERIES), any());
    }

    @Test
    @DisplayName("[updateUserList] Should Not Change Any Field - When All Patch Fields Are Null")
    void shouldNotChangeAnyFieldWhenAllPatchFieldsAreNullOnUpdate() {
        UserList existing = buildList(lucas, "Old name", "Old description", UserListVisibility.PUBLIC);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.updateUserList(lucasId, existing.getId(), new UserListPatchDTO(null, null, null));

        assertThat(existing.getName()).isEqualTo("Old name");
        assertThat(existing.getDescription()).isEqualTo("Old description");
        assertThat(existing.getVisibility()).isEqualTo(UserListVisibility.PUBLIC);
    }

    @Test
    @DisplayName("[updateUserList] Should Change Name - When A Different Value Is Provided")
    void shouldChangeNameWhenDifferentValueProvidedOnUpdate() {
        UserList existing = buildList(lucas, "Old name", "Description", UserListVisibility.PUBLIC);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.updateUserList(lucasId, existing.getId(), new UserListPatchDTO("  New name  ", null, null));

        assertThat(existing.getName()).isEqualTo("New name");
    }

    @Test
    @DisplayName("[updateUserList] Should Keep Same Name - When Same Value Is Provided")
    void shouldKeepSameNameWhenSameValueProvidedOnUpdate() {
        UserList existing = buildList(lucas, "Old name", "Description", UserListVisibility.PUBLIC);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.updateUserList(lucasId, existing.getId(), new UserListPatchDTO("Old name", null, null));

        assertThat(existing.getName()).isEqualTo("Old name");
    }

    @Test
    @DisplayName("[updateUserList] Should Change Description - When A Different Value Is Provided")
    void shouldChangeDescriptionWhenDifferentValueProvidedOnUpdate() {
        UserList existing = buildList(lucas, "Old name", "Old description", UserListVisibility.PUBLIC);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.updateUserList(lucasId, existing.getId(), new UserListPatchDTO(null, "New description", null));

        assertThat(existing.getDescription()).isEqualTo("New description");
    }

    @Test
    @DisplayName("[updateUserList] Should Keep Same Description - When Same Value Is Provided")
    void shouldKeepSameDescriptionWhenSameValueProvidedOnUpdate() {
        UserList existing = buildList(lucas, "Old name", "Old description", UserListVisibility.PUBLIC);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.updateUserList(lucasId, existing.getId(), new UserListPatchDTO(null, "Old description", null));

        assertThat(existing.getDescription()).isEqualTo("Old description");
    }

    @Test
    @DisplayName("[updateUserList] Should Change Visibility - When A Different Value Is Provided")
    void shouldChangeVisibilityWhenDifferentValueProvidedOnUpdate() {
        UserList existing = buildList(lucas, "Old name", "Old description", UserListVisibility.PUBLIC);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.updateUserList(lucasId, existing.getId(), new UserListPatchDTO(null, null, UserListVisibility.PRIVATE));

        assertThat(existing.getVisibility()).isEqualTo(UserListVisibility.PRIVATE);
    }

    @Test
    @DisplayName("[updateUserList] Should Keep Same Visibility - When Same Value Is Provided")
    void shouldKeepSameVisibilityWhenSameValueProvidedOnUpdate() {
        UserList existing = buildList(lucas, "Old name", "Old description", UserListVisibility.PUBLIC);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.updateUserList(lucasId, existing.getId(), new UserListPatchDTO(null, null, UserListVisibility.PUBLIC));

        assertThat(existing.getVisibility()).isEqualTo(UserListVisibility.PUBLIC);
    }

    @Test
    @DisplayName("[updateUserList] Should Throw BadRequestException - When Name Is Blank")
    void shouldThrowBadRequestExceptionWhenNameIsBlankOnUpdate() {
        UserList existing = buildList(lucas, "Old name", null, UserListVisibility.PUBLIC);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> userListService.updateUserList(
                lucasId, existing.getId(), new UserListPatchDTO("   ", null, null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Name must not be blank");

        verify(userListRepository, never()).save(any());
    }

    @Test
    @DisplayName("[updateUserList] Should Throw NotFoundException - When List Does Not Exist")
    void shouldThrowNotFoundExceptionWhenListDoesNotExistOnUpdate() {
        UUID missingId = UUID.randomUUID();
        when(userListRepository.findById(missingId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userListService.updateUserList(
                lucasId, missingId, new UserListPatchDTO("Name", null, null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("List not found");

        verify(userListRepository, never()).save(any());
    }

    @Test
    @DisplayName("[updateUserList] Should Throw NotFoundException - When List Belongs To A Different User")
    void shouldThrowNotFoundExceptionWhenListBelongsToADifferentUserOnUpdate() {
        UserList marinasList = buildList(marina, "Marina's list", null, UserListVisibility.PUBLIC);
        when(userListRepository.findById(marinasList.getId())).thenReturn(Optional.of(marinasList));

        assertThatThrownBy(() -> userListService.updateUserList(
                lucasId, marinasList.getId(), new UserListPatchDTO("Name", null, null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("List not found");

        verify(userListRepository, never()).save(any());
    }

    @Test
    @DisplayName("[updateUserList] Should Move Rank Forward - When Reordering To An Earlier Position")
    void shouldMoveRankForwardWhenReorderingToAnEarlierPosition() {
        UserList existing = buildList(lucas, "Old name", null, UserListVisibility.PUBLIC);
        existing.setRank(5);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.countByUserIdAndRankIsNotNull(lucasId)).thenReturn(5L);
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.updateUserList(lucasId, existing.getId(), new UserListPatchDTO(null, null, null, 2));

        assertThat(existing.getRank()).isEqualTo(2);
        verify(userListRepository).parkRanksInRange(lucasId, 2, 4, UserListServiceImpl.RANK_PARK_OFFSET);
        verify(userListRepository).settleParkedRanks(lucasId, UserListServiceImpl.RANK_PARK_OFFSET, 1);
    }

    @Test
    @DisplayName("[updateUserList] Should Move Rank Backward - When Reordering To A Later Position")
    void shouldMoveRankBackwardWhenReorderingToALaterPosition() {
        UserList existing = buildList(lucas, "Old name", null, UserListVisibility.PUBLIC);
        existing.setRank(1);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.countByUserIdAndRankIsNotNull(lucasId)).thenReturn(5L);
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.updateUserList(lucasId, existing.getId(), new UserListPatchDTO(null, null, null, 4));

        assertThat(existing.getRank()).isEqualTo(4);
        verify(userListRepository).parkRanksInRange(lucasId, 2, 4, UserListServiceImpl.RANK_PARK_OFFSET);
        verify(userListRepository).settleParkedRanks(lucasId, UserListServiceImpl.RANK_PARK_OFFSET, -1);
    }

    @Test
    @DisplayName("[updateUserList] Should Adopt A Null-Rank List Into The Ranked Sequence Before Moving")
    void shouldAdoptANullRankListIntoTheRankedSequenceBeforeMoving() {
        UserList existing = buildList(lucas, "Old name", null, UserListVisibility.PUBLIC);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.countByUserIdAndRankIsNotNull(lucasId)).thenReturn(3L, 4L);
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.updateUserList(lucasId, existing.getId(), new UserListPatchDTO(null, null, null, 1));

        assertThat(existing.getRank()).isEqualTo(1);
        verify(userListRepository).parkRanksInRange(lucasId, 1, 3, UserListServiceImpl.RANK_PARK_OFFSET);
    }

    @Test
    @DisplayName("[updateUserList] Should Be A No-Op - When Requested Rank Equals The Current Rank")
    void shouldBeANoOpWhenRequestedRankEqualsTheCurrentRank() {
        UserList existing = buildList(lucas, "Old name", null, UserListVisibility.PUBLIC);
        existing.setRank(2);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.countByUserIdAndRankIsNotNull(lucasId)).thenReturn(5L);
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any())).thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.updateUserList(lucasId, existing.getId(), new UserListPatchDTO(null, null, null, 2));

        assertThat(existing.getRank()).isEqualTo(2);
        verify(userListRepository, never()).parkRanksInRange(any(), anyInt(), anyInt(), anyInt());
        verify(userListRepository, never()).settleParkedRanks(any(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("[updateUserList] Should Throw BadRequestException - When Rank Is Greater Than The Number Of Ranked Lists")
    void shouldThrowBadRequestExceptionWhenRankIsGreaterThanTheNumberOfRankedLists() {
        UserList existing = buildList(lucas, "Old name", null, UserListVisibility.PUBLIC);
        existing.setRank(1);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.countByUserIdAndRankIsNotNull(lucasId)).thenReturn(2L);

        assertThatThrownBy(() -> userListService.updateUserList(
                lucasId, existing.getId(), new UserListPatchDTO(null, null, null, 5)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("rank cannot be greater than 2, the last rank among your lists");

        verify(userListRepository, never()).parkRanksInRange(any(), anyInt(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("[updateUserList] Should Throw ConflictException - When SaveAndFlush Fails Due To A Concurrent Update")
    void shouldThrowConflictExceptionWhenSaveAndFlushFailsDueToAConcurrentUpdate() {
        UserList existing = buildList(lucas, "Old name", null, UserListVisibility.PUBLIC);
        existing.setRank(1);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.countByUserIdAndRankIsNotNull(lucasId)).thenReturn(3L);
        when(userListRepository.saveAndFlush(any(UserList.class)))
                .thenThrow(new DataIntegrityViolationException("constraint violated"));

        assertThatThrownBy(() -> userListService.updateUserList(
                lucasId, existing.getId(), new UserListPatchDTO(null, null, null, 2)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("List could not be reordered due to a concurrent update");
    }

    @Test
    @DisplayName("[updateUserList] Should Lock The Owner Before Reading The List - When Changing Rank")
    void shouldLockOwnerBeforeReadingListWhenChangingRank() {
        UserList existing = buildList(lucas, "List", null, UserListVisibility.PUBLIC);
        existing.setRank(1);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.countByUserIdAndRankIsNotNull(lucasId)).thenReturn(2L);
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any()))
                .thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.updateUserList(lucasId, existing.getId(), new UserListPatchDTO(null, null, null, 2));

        InOrder inOrder = inOrder(userRepository, userListRepository);
        inOrder.verify(userRepository).findByIdForListCreation(lucasId);
        inOrder.verify(userListRepository).findById(existing.getId());
    }

    @Test
    @DisplayName("[updateUserList] Should Lock The Owner Before Reading The List - When Changing Metadata")
    void shouldLockOwnerBeforeReadingListWhenChangingMetadata() {
        UserList existing = buildList(lucas, "Old name", null, UserListVisibility.PUBLIC);
        when(userListRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(userListRepository.saveAndFlush(any(UserList.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userListMapper.userListToResponseDto(any(UserList.class), any(), anyLong(), anyDouble(), anyBoolean(), anyLong(), anyLong(), anyLong(), any(), any()))
                .thenAnswer(invocation -> buildResponseDto(invocation.getArgument(0)));

        userListService.updateUserList(lucasId, existing.getId(), new UserListPatchDTO("New name", null, null));

        InOrder inOrder = inOrder(userRepository, userListRepository);
        inOrder.verify(userRepository).findByIdForListCreation(lucasId);
        inOrder.verify(userListRepository).findById(existing.getId());
    }

    // ---------- deleteUserList ----------

    @Test
    @DisplayName("[deleteUserList] Should Delete The List - When Owned By The User")
    void shouldDeleteTheListWhenOwnedByTheUser() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        when(userListRepository.findById(list.getId())).thenReturn(Optional.of(list));

        userListService.deleteUserList(lucasId, list.getId());

        verify(importLedger).markDeletedByTarget(lucasId, "USER_LIST", list.getId());
        verify(userListRepository).delete(list);
    }

    @Test
    @DisplayName("[deleteUserList] Should Lock The Owner And Compact Later Ranks In Order")
    void shouldLockOwnerAndCompactLaterRanksInOrderWhenDeleting() {
        UserList deletedList = buildList(lucas, "Deleted", null, UserListVisibility.PUBLIC);
        deletedList.setRank(2);
        when(userListRepository.findByIdForUpdate(deletedList.getId())).thenReturn(Optional.of(deletedList));
        UserListItem ownedItem = UserListItem.builder().id(UUID.randomUUID()).userList(deletedList).build();
        when(userListItemRepository.findByUserListIdForUpdateOrderByPositionAsc(deletedList.getId()))
                .thenReturn(List.of(ownedItem));
        UserList laterList = buildList(lucas, "Later", null, UserListVisibility.PUBLIC);
        laterList.setRank(3);
        UserList lastList = buildList(lucas, "Last", null, UserListVisibility.PUBLIC);
        lastList.setRank(7);
        when(userListRepository.findById(deletedList.getId())).thenReturn(Optional.of(deletedList));
        when(userListRepository.findByUserIdAndRankGreaterThanOrderByRankAscIdAsc(lucasId, 2))
                .thenReturn(List.of(laterList, lastList));

        userListService.deleteUserList(lucasId, deletedList.getId());

        assertThat(laterList.getRank()).isEqualTo(2);
        assertThat(lastList.getRank()).isEqualTo(3);
        InOrder inOrder = inOrder(advisoryLock, userRepository, userListRepository, userListItemRepository, userListItemService);
        inOrder.verify(advisoryLock).lock(UserListStructureLock.IDENTITY);
        inOrder.verify(userListRepository).findById(deletedList.getId());
        inOrder.verify(userRepository).findByIdForListCreation(lucasId);
        inOrder.verify(userListRepository).findByIdForUpdate(deletedList.getId());
        inOrder.verify(userListItemRepository).findByUserListIdForUpdateOrderByPositionAsc(deletedList.getId());
        inOrder.verify(userListItemService).removeItemsReferencingChildLists(List.of(deletedList.getId()));
        inOrder.verify(userListItemRepository).deleteAllByIdInBatch(List.of(ownedItem.getId()));
        inOrder.verify(userListRepository).delete(deletedList);
        inOrder.verify(userListRepository).flush();
        inOrder.verify(userListRepository).findByUserIdAndRankGreaterThanOrderByRankAscIdAsc(lucasId, 2);
        inOrder.verify(userListRepository).saveAndFlush(laterList);
        inOrder.verify(userListRepository).saveAndFlush(lastList);
    }

    @Test
    @DisplayName("[deleteUserList] Should Use The Rank Refreshed After The Owner Lock")
    void shouldUseTheRankRefreshedAfterTheOwnerLockWhenDeleting() {
        UserList deletedList = buildList(lucas, "Deleted", null, UserListVisibility.PUBLIC);
        deletedList.setRank(2);
        when(userListRepository.findById(deletedList.getId())).thenReturn(Optional.of(deletedList));
        when(userListRepository.findByIdForUpdate(deletedList.getId())).thenReturn(Optional.of(deletedList));
        doAnswer(invocation -> {
            ((UserList) invocation.getArgument(0)).setRank(4);
            return null;
        }).when(entityManager).refresh(deletedList);

        userListService.deleteUserList(lucasId, deletedList.getId());

        verify(userListRepository).findByUserIdAndRankGreaterThanOrderByRankAscIdAsc(lucasId, 4);
        InOrder inOrder = inOrder(userRepository, userListRepository, entityManager);
        inOrder.verify(userRepository).findByIdForListCreation(lucasId);
        inOrder.verify(userListRepository).findByIdForUpdate(deletedList.getId());
        inOrder.verify(entityManager).refresh(deletedList);
    }

    @Test
    @DisplayName("[deleteUserList] Should Remove Items Referencing This List As A Nested Child - Before Deleting It")
    void shouldRemoveItemsReferencingThisListAsANestedChildBeforeDeletingIt() {
        UserList list = buildList(lucas, "My list", null, UserListVisibility.PUBLIC);
        when(userListRepository.findById(list.getId())).thenReturn(Optional.of(list));

        userListService.deleteUserList(lucasId, list.getId());

        InOrder inOrder = inOrder(userListItemService, userListRepository);
        inOrder.verify(userListItemService).removeItemsReferencingChildLists(List.of(list.getId()));
        inOrder.verify(userListRepository).delete(list);
    }

    @Test
    @DisplayName("[deleteUserList] Should Throw NotFoundException - When List Does Not Exist")
    void shouldThrowNotFoundExceptionWhenListDoesNotExistOnDelete() {
        UUID missingId = UUID.randomUUID();
        when(userListRepository.findById(missingId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userListService.deleteUserList(lucasId, missingId))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("List not found");

        verify(userListRepository, never()).delete(any());
        verifyNoInteractions(userListItemService);
    }

    @Test
    @DisplayName("[deleteUserList] Should Throw NotFoundException - When List Belongs To A Different User")
    void shouldThrowNotFoundExceptionWhenListBelongsToADifferentUserOnDelete() {
        UserList marinasList = buildList(marina, "Marina's list", null, UserListVisibility.PUBLIC);
        when(userListRepository.findById(marinasList.getId())).thenReturn(Optional.of(marinasList));

        assertThatThrownBy(() -> userListService.deleteUserList(lucasId, marinasList.getId()))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("List not found");

        verify(userListRepository, never()).delete(any());
        verifyNoInteractions(userListItemService);
    }

    // ---------- helpers ----------

    private void stubEmptyOwnListsPage() {
        when(userRepository.findById(lucasId)).thenReturn(Optional.of(lucas));
        when(userListRepository.findByUserId(eq(lucasId), any(PageRequest.class))).thenReturn(Page.empty());
    }

    private void stubResponseMapping(UserList list, UUID viewerId) {
        List<UUID> listIds = List.of(list.getId());
        when(userListItemService.getPreviewItemsByListIds(listIds)).thenReturn(Map.of());
        when(userListItemService.countNestedListsByListIds(listIds)).thenReturn(Map.of());
        when(userListItemService.getWatchedPercentagesByListIds(listIds, viewerId)).thenReturn(Map.of());
        when(likeService.getLikedListIds(viewerId, listIds)).thenReturn(Set.of());
        when(userListItemService.getItemsCountByListIds(listIds)).thenReturn(Map.of());
        when(userListItemService.getTotalRuntimeMinutesByListIds(listIds)).thenReturn(Map.of());
        when(commentRepository.countVisibleListComments(viewerId, listIds)).thenReturn(List.of());
        when(userListItemService.getItemScopeByListIds(listIds, Map.of())).thenReturn(Map.of());
    }

    private User buildUser(UUID id, String username, boolean isProfilePublic) {
        return User.builder()
                .id(id)
                .username(username)
                .email(username + "@email.com")
                .password("hashed_password")
                .isProfilePublic(isProfilePublic)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
    }

    private UserList buildList(User user, String name, String description, UserListVisibility visibility) {
        LocalDateTime now = LocalDateTime.now();
        return UserList.builder()
                .id(UUID.randomUUID())
                .user(user)
                .name(name)
                .description(description)
                .visibility(visibility)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    private UserListResponseDTO buildResponseDto(UserList list) {
        return new UserListResponseDTO(
                list.getId(), list.getName(), list.getDescription(),
                list.getVisibility(), 0.0, list.getCreatedAt(), list.getUpdatedAt(), List.of(), 0L, 0, false, 0L, 0L, 0L, list.getRank(), null, null);
    }

    private UserListDetailedResponseDTO buildDetailedResponseDto(UserList list, List<UserListItemResponseDTO> items) {
        return new UserListDetailedResponseDTO(
                list.getId(), list.getName(), list.getDescription(),
                list.getVisibility(), 0.0, list.getCreatedAt(), list.getUpdatedAt(), items,
                1, 20, items.size(), items.isEmpty() ? 0 : 1, false,
                0, false, 0L, 0L, 0L, list.getRank(), null);
    }

    private ContentRefCreationDTO buildContentRef(String tmdbId, ContentType type) {
        return new ContentRefCreationDTO(tmdbId, type, null, null, null, null, null);
    }

    private UserListItemResponseDTO buildItemResponseDto(ContentRefCreationDTO content) {
        LocalDateTime now = LocalDateTime.now();
        ContentRefDTO contentRefDTO = new ContentRefDTO(
                UUID.randomUUID(), content.tmdbId(), content.type(), content.seriesTmdbId(),
                content.seasonNumber(), content.episodeNumber(), null, null, now, now);
        return new UserListItemResponseDTO(UUID.randomUUID(), contentRefDTO, null, 1, null, now, now);
    }

    private Content buildContent(
            ContentType type, String tmdbId, String seriesTmdbId, Integer seasonNumber, Integer episodeNumber) {
        return Content.builder()
                .id(UUID.randomUUID())
                .type(type)
                .tmdbId(tmdbId)
                .seriesTmdbId(seriesTmdbId)
                .seasonNumber(seasonNumber)
                .episodeNumber(episodeNumber)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
    }

    private UserListItemResponseDTO buildRatingItem(ContentType type, String tmdbId, String seriesTmdbId,
            Integer seasonNumber, Integer episodeNumber, int position) {
        LocalDateTime now = LocalDateTime.now();
        ContentRefDTO content = new ContentRefDTO(
                UUID.randomUUID(), tmdbId, type, seriesTmdbId, seasonNumber, episodeNumber,
                null, null, now, now);
        return new UserListItemResponseDTO(UUID.randomUUID(), content, null, position, null, now, now);
    }

    private UserListItemResponseDTO buildNestedListItem(int position) {
        LocalDateTime now = LocalDateTime.now();
        UserListPreviewDTO childList = new UserListPreviewDTO(
                UUID.randomUUID(), null, "Nested", UserListVisibility.PUBLIC);
        return new UserListItemResponseDTO(UUID.randomUUID(), null, childList, position, null, now, now);
    }

    private DiaryEntryRepository.ContentStats buildContentStats(UUID contentId, double averageScore) {
        DiaryEntryRepository.ContentStats stats = mock(DiaryEntryRepository.ContentStats.class);
        when(stats.getContentId()).thenReturn(contentId);
        when(stats.getAverageScore()).thenReturn(averageScore);
        return stats;
    }

    private ContentRatingRepository.PublicRatingStats buildPublicRatingStats(UUID contentId, double averageScore) {
        ContentRatingRepository.PublicRatingStats stats = mock(ContentRatingRepository.PublicRatingStats.class);
        when(stats.getContentId()).thenReturn(contentId);
        when(stats.getAverageScore()).thenReturn(averageScore);
        return stats;
    }

    private UserListItem buildContentItem(UserList list, Content content, int position) {
        LocalDateTime now = LocalDateTime.now();
        return UserListItem.builder()
                .id(UUID.randomUUID())
                .userList(list)
                .content(content)
                .position(position)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }
}
