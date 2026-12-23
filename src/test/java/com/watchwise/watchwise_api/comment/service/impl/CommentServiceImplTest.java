package com.watchwise.watchwise_api.comment.service.impl;

import com.watchwise.watchwise_api.comment.dto.CommentCreationDTO;
import com.watchwise.watchwise_api.comment.dto.CommentResponseDTO;
import com.watchwise.watchwise_api.comment.dto.CommentUpdateDTO;
import com.watchwise.watchwise_api.comment.entity.Comment;
import com.watchwise.watchwise_api.comment.mapper.CommentMapper;
import com.watchwise.watchwise_api.comment.repository.CommentRepository;
import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.exception.ForbiddenException;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.common.pagination.PageRequestFactory;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.diaryentry.entity.DiaryEntry;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryRepository;
import com.watchwise.watchwise_api.dropped.entity.DroppedEntry;
import com.watchwise.watchwise_api.dropped.repository.DroppedEntryRepository;
import com.watchwise.watchwise_api.follower.entity.FollowStatus;
import com.watchwise.watchwise_api.follower.repository.FollowerRepository;
import com.watchwise.watchwise_api.like.service.LikeService;
import com.watchwise.watchwise_api.notification.entity.NotificationTargetType;
import com.watchwise.watchwise_api.notification.service.SocialNotificationService;
import com.watchwise.watchwise_api.pick.entity.Pick;
import com.watchwise.watchwise_api.pick.entity.PickVisibility;
import com.watchwise.watchwise_api.pick.repository.PickRepository;
import com.watchwise.watchwise_api.pickstemplate.entity.PickOrigin;
import com.watchwise.watchwise_api.pickstemplate.entity.PicksTemplate;
import com.watchwise.watchwise_api.pickstemplate.repository.PicksTemplateRepository;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.userblock.service.UserBlockAccessService;
import com.watchwise.watchwise_api.userlist.entity.UserList;
import com.watchwise.watchwise_api.userlist.entity.UserListVisibility;
import com.watchwise.watchwise_api.userlist.repository.UserListRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CommentServiceImplTest {

    @Mock
    private com.watchwise.watchwise_api.follower.service.ViewerFollowStatusReader viewerFollowStatusReader;

    @Mock
    private CommentRepository commentRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ContentRepository contentRepository;

    @Mock
    private UserListRepository userListRepository;

    @Mock
    private DiaryEntryRepository diaryEntryRepository;

    @Mock
    private DroppedEntryRepository droppedEntryRepository;

    @Mock
    private PickRepository pickRepository;

    @Mock
    private PicksTemplateRepository picksTemplateRepository;

    @Mock
    private FollowerRepository followerRepository;

    @Mock
    private CommentMapper commentMapper;

    @Mock
    private LikeService likeService;

    @Mock
    private SocialNotificationService socialNotificationService;

    @Mock
    private UserBlockAccessService userBlockAccessService;

    @Spy
    private PageRequestFactory pageRequestFactory = new PageRequestFactory();

    @InjectMocks
    private CommentServiceImpl commentService;

    @Captor
    private ArgumentCaptor<Comment> commentCaptor;

    @Captor
    private ArgumentCaptor<PageRequest> pageRequestCaptor;

    private UUID lucasId;
    private UUID marinaId;
    private User lucas;
    private User marina;
    private UUID contentId;
    private Content fightClub;
    private UUID listId;
    private UserList scifi;
    private UUID diaryEntryId;
    private DiaryEntry diaryEntry;
    private UUID pickId;
    private Pick pick;
    private UUID templateId;
    private PicksTemplate template;
    private CommentResponseDTO responseDto;

    @BeforeEach
    void setUp() {
        lucasId = UUID.randomUUID();
        marinaId = UUID.randomUUID();

        lucas = User.builder()
                .id(lucasId)
                .username("lucas")
                .email("lucas@email.com")
                .password("hashed_password")
                .isProfilePublic(true)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        marina = User.builder()
                .id(marinaId)
                .username("marina")
                .email("marina@email.com")
                .password("hashed_password")
                .isProfilePublic(true)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        contentId = UUID.randomUUID();
        fightClub = Content.builder()
                .id(contentId)
                .tmdbId("550")
                .type(ContentType.MOVIE)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        listId = UUID.randomUUID();
        scifi = UserList.builder()
                .id(listId)
                .user(marina)
                .name("Best sci-fi of the 90s")
                .visibility(UserListVisibility.PUBLIC)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        diaryEntryId = UUID.randomUUID();
        diaryEntry = DiaryEntry.builder()
                .id(diaryEntryId)
                .user(marina)
                .content(fightClub)
                .watchNumber(1)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        templateId = UUID.randomUUID();
        template = PicksTemplate.builder()
                .id(templateId)
                .creator(marina)
                .origin(PickOrigin.COMMUNITY)
                .name("Awards")
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        pickId = UUID.randomUUID();
        pick = Pick.builder()
                .id(pickId)
                .picksTemplate(template)
                .user(marina)
                .visibility(PickVisibility.PUBLIC)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        responseDto = new CommentResponseDTO(
                UUID.randomUUID(), null, contentId, null, null, null, "Great movie!", false,
                LocalDateTime.now(), LocalDateTime.now(), 0, false);

        lenient().when(likeService.getLikedCommentIds(any(), any())).thenReturn(Set.of());
    }

    private Comment buildContentComment(Content content) {
        return Comment.builder()
                .id(UUID.randomUUID())
                .user(lucas)
                .content(content)
                .text("Existing comment")
                .containsSpoiler(false)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
    }

    private Comment buildListComment(UserList list) {
        return Comment.builder()
                .id(UUID.randomUUID())
                .user(lucas)
                .list(list)
                .text("Existing comment")
                .containsSpoiler(false)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
    }

    private Comment buildDiaryEntryComment(DiaryEntry entry) {
        return Comment.builder()
                .id(UUID.randomUUID())
                .user(lucas)
                .diaryEntry(entry)
                .text("Existing comment")
                .containsSpoiler(false)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
    }

    // ---------- getCommentsForContent ----------

    @Test
    @DisplayName("[getCommentsForContent] Should Return Page Of CommentResponseDTO - When Content Exists")
    void shouldReturnPageOfCommentResponseDtoWhenContentExists() {
        Comment comment = buildContentComment(fightClub);
        when(contentRepository.existsById(contentId)).thenReturn(true);
        when(commentRepository.findVisibleByContentId(any(UUID.class), eq(contentId), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(comment)));
        when(commentMapper.commentToResponseDto(comment, false)).thenReturn(responseDto);

        Page<CommentResponseDTO> result = commentService.getCommentsForContent(lucasId, contentId, 1, 10);

        assertThat(result.getContent()).containsExactly(responseDto);
    }

    @Test
    @DisplayName("[getCommentsForContent] Should Return Empty Page - When Content Has No Comments")
    void shouldReturnEmptyPageWhenContentHasNoComments() {
        when(contentRepository.existsById(contentId)).thenReturn(true);
        when(commentRepository.findVisibleByContentId(any(UUID.class), eq(contentId), any(PageRequest.class)))
                .thenReturn(Page.empty());

        Page<CommentResponseDTO> result = commentService.getCommentsForContent(lucasId, contentId, 1, 10);

        assertThat(result.getContent()).isEmpty();
        verify(commentMapper, never()).commentToResponseDto(any(), anyBoolean());
    }

    @Test
    @DisplayName("[getCommentsForContent] Should Throw NotFoundException - When Content Does Not Exist")
    void shouldThrowNotFoundExceptionWhenContentDoesNotExistForListing() {
        when(contentRepository.existsById(contentId)).thenReturn(false);

        assertThatThrownBy(() -> commentService.getCommentsForContent(lucasId, contentId, 1, 10))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Content not found");

        verifyNoInteractions(commentRepository);
    }

    @Test
    @DisplayName("[getCommentsForContent] Should Use Default Page - When Page Number Is Null")
    void shouldUseDefaultPageWhenPageNumberIsNull() {
        stubContentCommentsEmptyPage();

        commentService.getCommentsForContent(lucasId, contentId, null, 10);

        verify(commentRepository).findVisibleByContentId(any(UUID.class), eq(contentId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageNumber()).isEqualTo(PageRequestFactory.DEFAULT_PAGE);
    }

    @Test
    @DisplayName("[getCommentsForContent] Should Use Default Page - When Page Number Is Zero")
    void shouldUseDefaultPageWhenPageNumberIsZero() {
        stubContentCommentsEmptyPage();

        commentService.getCommentsForContent(lucasId, contentId, 0, 10);

        verify(commentRepository).findVisibleByContentId(any(UUID.class), eq(contentId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageNumber()).isEqualTo(PageRequestFactory.DEFAULT_PAGE);
    }

    @Test
    @DisplayName("[getCommentsForContent] Should Use Page Number Minus One - When Page Number Is Positive")
    void shouldUsePageNumberMinusOneWhenPageNumberIsPositive() {
        stubContentCommentsEmptyPage();

        commentService.getCommentsForContent(lucasId, contentId, 3, 10);

        verify(commentRepository).findVisibleByContentId(any(UUID.class), eq(contentId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageNumber()).isEqualTo(2);
    }

    @Test
    @DisplayName("[getCommentsForContent] Should Throw BadRequestException - When Page Number Is Negative")
    void shouldThrowBadRequestExceptionWhenPageNumberIsNegative() {
        when(contentRepository.existsById(contentId)).thenReturn(true);

        assertThatThrownBy(() -> commentService.getCommentsForContent(lucasId, contentId, -1, 10))
                .isInstanceOf(BadRequestException.class);

        verify(commentRepository, never()).findVisibleByContentId(any(UUID.class), any(), any());
    }

    @Test
    @DisplayName("[getCommentsForContent] Should Use Default Page Size - When Page Size Is Null")
    void shouldUseDefaultPageSizeWhenPageSizeIsNull() {
        stubContentCommentsEmptyPage();

        commentService.getCommentsForContent(lucasId, contentId, 1, null);

        verify(commentRepository).findVisibleByContentId(any(UUID.class), eq(contentId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageSize()).isEqualTo(PageRequestFactory.DEFAULT_PAGE_SIZE);
    }

    @Test
    @DisplayName("[getCommentsForContent] Should Clamp Page Size To Max Limit - When Page Size Exceeds Limit")
    void shouldClampPageSizeToMaxLimitWhenPageSizeExceedsLimit() {
        stubContentCommentsEmptyPage();

        commentService.getCommentsForContent(lucasId, contentId, 1, 1001);

        verify(commentRepository).findVisibleByContentId(any(UUID.class), eq(contentId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageSize()).isEqualTo(PageRequestFactory.MAX_PAGE_SIZE);
    }

    @Test
    @DisplayName("[getCommentsForContent] Should Use Provided Page Size - When Page Size Is Valid")
    void shouldUseProvidedPageSizeWhenPageSizeIsValid() {
        stubContentCommentsEmptyPage();

        commentService.getCommentsForContent(lucasId, contentId, 1, 25);

        verify(commentRepository).findVisibleByContentId(any(UUID.class), eq(contentId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageSize()).isEqualTo(25);
    }

    @Test
    @DisplayName("[getCommentsForContent] Should Use Provided Page Size - When Page Size Is At Max Limit")
    void shouldUseProvidedPageSizeWhenPageSizeIsAtMaxLimit() {
        stubContentCommentsEmptyPage();

        commentService.getCommentsForContent(lucasId, contentId, 1, 1000);

        verify(commentRepository).findVisibleByContentId(any(UUID.class), eq(contentId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageSize()).isEqualTo(1000);
    }

    @Test
    @DisplayName("[getCommentsForContent] Should Throw BadRequestException - When Page Size Is Negative")
    void shouldThrowBadRequestExceptionWhenPageSizeIsNegative() {
        when(contentRepository.existsById(contentId)).thenReturn(true);

        assertThatThrownBy(() -> commentService.getCommentsForContent(lucasId, contentId, 1, -5))
                .isInstanceOf(BadRequestException.class);

        verify(commentRepository, never()).findVisibleByContentId(any(UUID.class), any(), any());
    }

    @Test
    @DisplayName("[getCommentsForContent] Should Throw BadRequestException - When Page Size Is Zero")
    void shouldThrowBadRequestExceptionWhenPageSizeIsZero() {
        when(contentRepository.existsById(contentId)).thenReturn(true);

        assertThatThrownBy(() -> commentService.getCommentsForContent(lucasId, contentId, 1, 0))
                .isInstanceOf(BadRequestException.class);

        verify(commentRepository, never()).findVisibleByContentId(any(UUID.class), any(), any());
    }

    private void stubContentCommentsEmptyPage() {
        when(contentRepository.existsById(contentId)).thenReturn(true);
        when(commentRepository.findVisibleByContentId(any(UUID.class), any(), any(PageRequest.class))).thenReturn(Page.empty());
    }

    // ---------- getCommentsForList ----------

    @Test
    @DisplayName("[getCommentsForList] Should Return Page - When List Is Public")
    void shouldReturnPageWhenListIsPublic() {
        Comment comment = buildListComment(scifi);
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        when(commentRepository.findVisibleByListId(any(UUID.class), eq(listId), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(comment)));
        when(commentMapper.commentToResponseDto(comment, false)).thenReturn(responseDto);

        Page<CommentResponseDTO> result = commentService.getCommentsForList(lucasId, listId, 1, 10);

        assertThat(result.getContent()).containsExactly(responseDto);
    }

    @Test
    @DisplayName("[getCommentsForList] Should Return Empty Page - When List Has No Comments")
    void shouldReturnEmptyPageWhenListHasNoComments() {
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        when(commentRepository.findVisibleByListId(any(UUID.class), eq(listId), any(PageRequest.class))).thenReturn(Page.empty());

        Page<CommentResponseDTO> result = commentService.getCommentsForList(lucasId, listId, 1, 10);

        assertThat(result.getContent()).isEmpty();
        verify(commentMapper, never()).commentToResponseDto(any(), anyBoolean());
    }

    @Test
    @DisplayName("[getCommentsForList] Should Throw NotFoundException - When List Does Not Exist")
    void shouldThrowNotFoundExceptionWhenListDoesNotExistForListing() {
        when(userListRepository.findById(listId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> commentService.getCommentsForList(lucasId, listId, 1, 10))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("List not found");

        verifyNoInteractions(commentRepository);
    }

    @Test
    @DisplayName("[getCommentsForList] Should Return Page - When List Is Private And Viewer Is The Owner")
    void shouldReturnPageWhenListIsPrivateAndViewerIsTheOwner() {
        scifi.setVisibility(UserListVisibility.PRIVATE);
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        when(commentRepository.findVisibleByListId(any(UUID.class), eq(listId), any(PageRequest.class))).thenReturn(Page.empty());

        assertThat(commentService.getCommentsForList(marinaId, listId, 1, 10).getContent()).isEmpty();
    }

    @Test
    @DisplayName("[getCommentsForList] Should Return Page - When List Is Followers-Only And Viewer Follows The Owner")
    void shouldReturnPageWhenListIsFollowersOnlyAndViewerFollowsTheOwner() {
        scifi.setVisibility(UserListVisibility.FOLLOWERS);
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(lucasId, marinaId, FollowStatus.ACCEPTED))
                .thenReturn(true);
        when(commentRepository.findVisibleByListId(any(UUID.class), eq(listId), any(PageRequest.class))).thenReturn(Page.empty());

        assertThat(commentService.getCommentsForList(lucasId, listId, 1, 10).getContent()).isEmpty();
    }

    @Test
    @DisplayName("[getCommentsForList] Should Throw ForbiddenException - When List Is Followers-Only And Viewer Does Not Follow The Owner")
    void shouldThrowForbiddenExceptionWhenListIsFollowersOnlyAndViewerDoesNotFollowTheOwner() {
        scifi.setVisibility(UserListVisibility.FOLLOWERS);
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(lucasId, marinaId, FollowStatus.ACCEPTED))
                .thenReturn(false);

        assertThatThrownBy(() -> commentService.getCommentsForList(lucasId, listId, 1, 10))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("This list is private");

        verifyNoInteractions(commentRepository);
    }

    @Test
    @DisplayName("[getCommentsForList] Should Throw ForbiddenException - When List Is Private And Viewer Is Not The Owner")
    void shouldThrowForbiddenExceptionWhenListIsPrivateAndViewerIsNotTheOwner() {
        scifi.setVisibility(UserListVisibility.PRIVATE);
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));

        assertThatThrownBy(() -> commentService.getCommentsForList(lucasId, listId, 1, 10))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("This list is private");

        verifyNoInteractions(commentRepository);
    }

    @Test
    @DisplayName("[getCommentsForList] Should Return Empty Page - When List Is A List Of Lists")
    void shouldReturnEmptyPageWhenListIsAListOfLists() {
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        when(commentRepository.findVisibleByListId(any(UUID.class), eq(listId), any(PageRequest.class))).thenReturn(Page.empty());

        assertThat(commentService.getCommentsForList(lucasId, listId, 1, 10).getContent()).isEmpty();
    }

    @Test
    @DisplayName("[getCommentsForList] Should Default Page And Size - When Both Are Null")
    void shouldDefaultPageAndSizeWhenBothAreNullForList() {
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        when(commentRepository.findVisibleByListId(any(UUID.class), any(), any(PageRequest.class))).thenReturn(Page.empty());

        commentService.getCommentsForList(lucasId, listId, null, null);

        verify(commentRepository).findVisibleByListId(any(UUID.class), eq(listId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageNumber()).isEqualTo(PageRequestFactory.DEFAULT_PAGE);
        assertThat(pageRequestCaptor.getValue().getPageSize()).isEqualTo(PageRequestFactory.DEFAULT_PAGE_SIZE);
    }

    // ---------- getCommentsForDiaryEntry ----------

    @Test
    @DisplayName("[getCommentsForDiaryEntry] Should Return Page - When Owner Profile Is Public")
    void shouldReturnPageWhenOwnerProfileIsPublic() {
        Comment comment = buildDiaryEntryComment(diaryEntry);
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.of(diaryEntry));
        when(commentRepository.findVisibleByDiaryEntryId(any(UUID.class), eq(diaryEntryId), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(comment)));
        when(commentMapper.commentToResponseDto(comment, false)).thenReturn(responseDto);

        Page<CommentResponseDTO> result = commentService.getCommentsForDiaryEntry(lucasId, diaryEntryId, 1, 10);

        assertThat(result.getContent()).containsExactly(responseDto);
    }

    @Test
    @DisplayName("[getCommentsForDiaryEntry] Should Return Empty Page - When Diary Entry Has No Comments")
    void shouldReturnEmptyPageWhenDiaryEntryHasNoComments() {
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.of(diaryEntry));
        when(commentRepository.findVisibleByDiaryEntryId(any(UUID.class), eq(diaryEntryId), any(PageRequest.class)))
                .thenReturn(Page.empty());

        Page<CommentResponseDTO> result = commentService.getCommentsForDiaryEntry(lucasId, diaryEntryId, 1, 10);

        assertThat(result.getContent()).isEmpty();
        verify(commentMapper, never()).commentToResponseDto(any(), anyBoolean());
    }

    @Test
    @DisplayName("[getCommentsForDiaryEntry] Should Throw NotFoundException - When Diary Entry Does Not Exist")
    void shouldThrowNotFoundExceptionWhenDiaryEntryDoesNotExistForListing() {
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> commentService.getCommentsForDiaryEntry(lucasId, diaryEntryId, 1, 10))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Diary entry not found");

        verifyNoInteractions(commentRepository);
    }

    @Test
    @DisplayName("[getCommentsForDiaryEntry] Should Return Page - When Owner Profile Is Private And Viewer Is The Owner")
    void shouldReturnPageWhenOwnerProfileIsPrivateAndViewerIsTheOwner() {
        marina.setIsProfilePublic(false);
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.of(diaryEntry));
        when(commentRepository.findVisibleByDiaryEntryId(any(UUID.class), eq(diaryEntryId), any(PageRequest.class)))
                .thenReturn(Page.empty());

        assertThat(commentService.getCommentsForDiaryEntry(marinaId, diaryEntryId, 1, 10).getContent()).isEmpty();
        verifyNoInteractions(followerRepository);
    }

    @Test
    @DisplayName("[getCommentsForDiaryEntry] Should Return Page - When Owner Profile Is Private And Viewer Follows The Owner")
    void shouldReturnPageWhenOwnerProfileIsPrivateAndViewerFollowsTheOwner() {
        marina.setIsProfilePublic(false);
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.of(diaryEntry));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(lucasId, marinaId, FollowStatus.ACCEPTED))
                .thenReturn(true);
        when(commentRepository.findVisibleByDiaryEntryId(any(UUID.class), eq(diaryEntryId), any(PageRequest.class)))
                .thenReturn(Page.empty());

        assertThat(commentService.getCommentsForDiaryEntry(lucasId, diaryEntryId, 1, 10).getContent()).isEmpty();
    }

    @Test
    @DisplayName("[getCommentsForDiaryEntry] Should Throw ForbiddenException - When Owner Profile Is Private And Viewer Does Not Follow The Owner")
    void shouldThrowForbiddenExceptionWhenOwnerProfileIsPrivateAndViewerDoesNotFollowTheOwner() {
        marina.setIsProfilePublic(false);
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.of(diaryEntry));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(lucasId, marinaId, FollowStatus.ACCEPTED))
                .thenReturn(false);

        assertThatThrownBy(() -> commentService.getCommentsForDiaryEntry(lucasId, diaryEntryId, 1, 10))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("This diary entry is private");

        verifyNoInteractions(commentRepository);
    }

    @Test
    @DisplayName("[getCommentsForDiaryEntry] Should Default Page And Size - When Both Are Null")
    void shouldDefaultPageAndSizeWhenBothAreNullForDiaryEntry() {
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.of(diaryEntry));
        when(commentRepository.findVisibleByDiaryEntryId(any(UUID.class), any(), any(PageRequest.class))).thenReturn(Page.empty());

        commentService.getCommentsForDiaryEntry(lucasId, diaryEntryId, null, null);

        verify(commentRepository).findVisibleByDiaryEntryId(any(UUID.class), eq(diaryEntryId), pageRequestCaptor.capture());
        assertThat(pageRequestCaptor.getValue().getPageNumber()).isEqualTo(PageRequestFactory.DEFAULT_PAGE);
        assertThat(pageRequestCaptor.getValue().getPageSize()).isEqualTo(PageRequestFactory.DEFAULT_PAGE_SIZE);
    }

    // ---------- createCommentOnContent ----------

    @Test
    @DisplayName("[createCommentOnContent] Should Save Comment Targeting Content - When Content Exists")
    void shouldSaveCommentTargetingContentWhenContentExists() {
        when(contentRepository.findById(contentId)).thenReturn(Optional.of(fightClub));
        when(userRepository.getReferenceById(lucasId)).thenReturn(lucas);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        CommentResponseDTO result = commentService.createCommentOnContent(
                lucasId, contentId, new CommentCreationDTO("Great movie!", null, null));

        assertThat(result).isEqualTo(responseDto);
        verify(commentRepository).save(commentCaptor.capture());
        Comment saved = commentCaptor.getValue();
        assertThat(saved.getContent()).isEqualTo(fightClub);
        assertThat(saved.getList()).isNull();
        assertThat(saved.getDiaryEntry()).isNull();
        assertThat(saved.getParentComment()).isNull();
        assertThat(saved.getUser()).isEqualTo(lucas);
        assertThat(saved.getText()).isEqualTo("Great movie!");
        assertThat(saved.getContainsSpoiler()).isFalse();
        verifyNoInteractions(socialNotificationService);
    }

    @Test
    @DisplayName("[createCommentOnContent] Should Persist ContainsSpoiler True - When Explicitly Provided")
    void shouldPersistContainsSpoilerTrueWhenExplicitlyProvidedOnContent() {
        when(contentRepository.findById(contentId)).thenReturn(Optional.of(fightClub));
        when(userRepository.getReferenceById(lucasId)).thenReturn(lucas);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        commentService.createCommentOnContent(lucasId, contentId, new CommentCreationDTO("Ending spoiler", null, true));

        verify(commentRepository).save(commentCaptor.capture());
        assertThat(commentCaptor.getValue().getContainsSpoiler()).isTrue();
    }

    @Test
    @DisplayName("[createCommentOnContent] Should Throw NotFoundException - When Content Does Not Exist")
    void shouldThrowNotFoundExceptionWhenContentDoesNotExistOnCreate() {
        when(contentRepository.findById(contentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> commentService.createCommentOnContent(
                lucasId, contentId, new CommentCreationDTO("text", null, null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Content not found");

        verify(commentRepository, never()).save(any());
    }

    @Test
    @DisplayName("[createCommentOnContent] Should Save Reply - When Parent Comment Targets The Same Content")
    void shouldSaveReplyWhenParentCommentTargetsTheSameContent() {
        Comment parent = buildContentComment(fightClub);
        when(contentRepository.findById(contentId)).thenReturn(Optional.of(fightClub));
        when(commentRepository.findById(parent.getId())).thenReturn(Optional.of(parent));
        when(userRepository.getReferenceById(lucasId)).thenReturn(lucas);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        commentService.createCommentOnContent(lucasId, contentId, new CommentCreationDTO("Totally agree", parent.getId(), null));

        verify(commentRepository).save(commentCaptor.capture());
        assertThat(commentCaptor.getValue().getParentComment()).isEqualTo(parent);
    }

    @Test
    @DisplayName("[createCommentOnContent] Should Throw NotFoundException - When Parent Comment Does Not Exist")
    void shouldThrowNotFoundExceptionWhenParentCommentDoesNotExistOnContent() {
        UUID missingParentId = UUID.randomUUID();
        when(contentRepository.findById(contentId)).thenReturn(Optional.of(fightClub));
        when(commentRepository.findById(missingParentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> commentService.createCommentOnContent(
                lucasId, contentId, new CommentCreationDTO("Reply", missingParentId, null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Parent comment not found");

        verify(commentRepository, never()).save(any());
    }

    @Test
    @DisplayName("[createCommentOnContent] Should Throw BadRequestException - When Parent Comment Targets A Different Content")
    void shouldThrowBadRequestExceptionWhenParentCommentTargetsADifferentContent() {
        Content pulpFiction = Content.builder()
                .id(UUID.randomUUID())
                .tmdbId("680")
                .type(ContentType.MOVIE)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        Comment parentOnOtherContent = buildContentComment(pulpFiction);
        when(contentRepository.findById(contentId)).thenReturn(Optional.of(fightClub));
        when(commentRepository.findById(parentOnOtherContent.getId())).thenReturn(Optional.of(parentOnOtherContent));

        assertThatThrownBy(() -> commentService.createCommentOnContent(
                lucasId, contentId, new CommentCreationDTO("Reply", parentOnOtherContent.getId(), null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Parent comment must target the same content");

        verify(commentRepository, never()).save(any());
    }

    // ---------- createCommentOnList ----------

    @Test
    @DisplayName("[createCommentOnList] Should Save Comment Targeting List - When List Is Public")
    void shouldSaveCommentTargetingListWhenListIsPublic() {
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        when(userRepository.getReferenceById(lucasId)).thenReturn(lucas);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        CommentResponseDTO result = commentService.createCommentOnList(
                lucasId, listId, new CommentCreationDTO("Nice picks", null, null));

        assertThat(result).isEqualTo(responseDto);
        InOrder notificationOrder = inOrder(commentRepository, socialNotificationService);
        notificationOrder.verify(commentRepository).save(commentCaptor.capture());
        Comment saved = commentCaptor.getValue();
        assertThat(saved.getList()).isEqualTo(scifi);
        assertThat(saved.getContent()).isNull();
        assertThat(saved.getDiaryEntry()).isNull();
        assertThat(saved.getUser()).isEqualTo(lucas);
        notificationOrder.verify(socialNotificationService).notifyCommentReceived(
                lucasId, marinaId, NotificationTargetType.USER_LIST, listId);
    }

    @Test
    void shouldRejectCommentOnBlockedListOwner() {
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        doThrow(new ForbiddenException("Blocked interaction"))
                .when(userBlockAccessService).lockAndAssertInteractionAllowed(lucasId, List.of(marinaId));

        assertThatThrownBy(() -> commentService.createCommentOnList(
                lucasId, listId, new CommentCreationDTO("Nice picks", null, null)))
                .isInstanceOf(ForbiddenException.class);

        verify(commentRepository, never()).save(any());
        verifyNoInteractions(socialNotificationService);
    }

    @Test
    void shouldRejectReplyToBlockedCommentAuthor() {
        Comment parent = Comment.builder().id(UUID.randomUUID()).user(marina).content(fightClub).build();
        when(contentRepository.findById(contentId)).thenReturn(Optional.of(fightClub));
        when(commentRepository.findById(parent.getId())).thenReturn(Optional.of(parent));
        doThrow(new ForbiddenException("Blocked interaction"))
                .when(userBlockAccessService).lockAndAssertInteractionAllowed(lucasId, List.of(marinaId));

        assertThatThrownBy(() -> commentService.createCommentOnContent(
                lucasId, contentId, new CommentCreationDTO("Reply", parent.getId(), null)))
                .isInstanceOf(ForbiddenException.class);

        verify(commentRepository, never()).save(any());
    }

    @Test
    void shouldRejectCommentOnBlockedDiaryEntryOwner() {
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.of(diaryEntry));
        doThrow(new ForbiddenException("Blocked interaction"))
                .when(userBlockAccessService).lockAndAssertInteractionAllowed(lucasId, List.of(marinaId));

        assertThatThrownBy(() -> commentService.createCommentOnDiaryEntry(
                lucasId, diaryEntryId, new CommentCreationDTO("Comment", null, null)))
                .isInstanceOf(ForbiddenException.class);

        verify(commentRepository, never()).save(any());
        verifyNoInteractions(socialNotificationService);
    }

    @Test
    void shouldRejectCommentOnBlockedDroppedEntryOwner() {
        UUID droppedId = UUID.randomUUID();
        DroppedEntry dropped = DroppedEntry.builder().id(droppedId).user(marina).content(fightClub).build();
        when(droppedEntryRepository.findByIdWithUserAndContent(droppedId)).thenReturn(Optional.of(dropped));
        doThrow(new ForbiddenException("Blocked interaction"))
                .when(userBlockAccessService).lockAndAssertInteractionAllowed(lucasId, List.of(marinaId));

        assertThatThrownBy(() -> commentService.createCommentOnDroppedEntry(
                lucasId, droppedId, new CommentCreationDTO("Comment", null, null)))
                .isInstanceOf(ForbiddenException.class);

        verify(commentRepository, never()).save(any());
        verifyNoInteractions(socialNotificationService);
    }

    @Test
    void shouldRejectCommentOnBlockedPickOwner() {
        when(pickRepository.findByIdWithUserAndTemplateAndCreator(pickId)).thenReturn(Optional.of(pick));
        doThrow(new ForbiddenException("Blocked interaction"))
                .when(userBlockAccessService).lockAndAssertInteractionAllowed(lucasId, List.of(marinaId));

        assertThatThrownBy(() -> commentService.createCommentOnPick(
                lucasId, pickId, new CommentCreationDTO("Comment", null, null)))
                .isInstanceOf(ForbiddenException.class);

        verify(commentRepository, never()).save(any());
        verifyNoInteractions(socialNotificationService);
    }

    @Test
    void shouldRejectCommentOnBlockedTemplateCreator() {
        when(picksTemplateRepository.findById(templateId)).thenReturn(Optional.of(template));
        doThrow(new ForbiddenException("Blocked interaction"))
                .when(userBlockAccessService).lockAndAssertInteractionAllowed(lucasId, List.of(marinaId));

        assertThatThrownBy(() -> commentService.createCommentOnPicksTemplate(
                lucasId, templateId, new CommentCreationDTO("Comment", null, null)))
                .isInstanceOf(ForbiddenException.class);

        verify(commentRepository, never()).save(any());
        verifyNoInteractions(socialNotificationService);
    }

    @Test
    @DisplayName("[createCommentOnList] Should Throw NotFoundException - When List Does Not Exist")
    void shouldThrowNotFoundExceptionWhenListDoesNotExistOnCreate() {
        when(userListRepository.findById(listId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> commentService.createCommentOnList(
                lucasId, listId, new CommentCreationDTO("Nice picks", null, null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("List not found");

        verify(commentRepository, never()).save(any());
    }

    @Test
    @DisplayName("[createCommentOnList] Should Save Comment - When List Is Private And Commenter Is The Owner")
    void shouldSaveCommentWhenListIsPrivateAndCommenterIsTheOwner() {
        scifi.setVisibility(UserListVisibility.PRIVATE);
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        when(userRepository.getReferenceById(marinaId)).thenReturn(marina);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        commentService.createCommentOnList(marinaId, listId, new CommentCreationDTO("My own list", null, null));

        verify(commentRepository).save(any(Comment.class));
        verifyNoInteractions(socialNotificationService);
    }

    @Test
    @DisplayName("[createCommentOnList] Should Save Comment - When List Is Followers-Only And Commenter Follows The Owner")
    void shouldSaveCommentWhenListIsFollowersOnlyAndCommenterFollowsTheOwner() {
        scifi.setVisibility(UserListVisibility.FOLLOWERS);
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(lucasId, marinaId, FollowStatus.ACCEPTED))
                .thenReturn(true);
        when(userRepository.getReferenceById(lucasId)).thenReturn(lucas);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        commentService.createCommentOnList(lucasId, listId, new CommentCreationDTO("Nice picks", null, null));

        verify(commentRepository).save(any(Comment.class));
    }

    @Test
    @DisplayName("[createCommentOnList] Should Throw ForbiddenException - When List Is Followers-Only And Commenter Does Not Follow The Owner")
    void shouldThrowForbiddenExceptionWhenListIsFollowersOnlyAndCommenterDoesNotFollowTheOwnerOnCreate() {
        scifi.setVisibility(UserListVisibility.FOLLOWERS);
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(lucasId, marinaId, FollowStatus.ACCEPTED))
                .thenReturn(false);

        assertThatThrownBy(() -> commentService.createCommentOnList(
                lucasId, listId, new CommentCreationDTO("Nice picks", null, null)))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("This list is private");

        verify(commentRepository, never()).save(any());
        verifyNoInteractions(socialNotificationService);
    }

    @Test
    @DisplayName("[createCommentOnList] Should Throw ForbiddenException - When List Is Private And Commenter Is Not The Owner")
    void shouldThrowForbiddenExceptionWhenListIsPrivateAndCommenterIsNotTheOwnerOnCreate() {
        scifi.setVisibility(UserListVisibility.PRIVATE);
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));

        assertThatThrownBy(() -> commentService.createCommentOnList(
                lucasId, listId, new CommentCreationDTO("Nice picks", null, null)))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("This list is private");

        verify(commentRepository, never()).save(any());
    }

    @Test
    @DisplayName("[createCommentOnList] Should Save Comment - When List Type Is Irrelevant")
    void shouldSaveCommentWhenListTypeIsIrrelevant() {
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        when(userRepository.getReferenceById(lucasId)).thenReturn(lucas);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        CommentResponseDTO result = commentService.createCommentOnList(
                lucasId, listId, new CommentCreationDTO("Nice picks", null, null));

        assertThat(result).isEqualTo(responseDto);
        verify(commentRepository).save(any(Comment.class));
    }

    @Test
    @DisplayName("[createCommentOnList] Should Save Reply - When Parent Comment Targets The Same List")
    void shouldSaveReplyWhenParentCommentTargetsTheSameList() {
        Comment parent = buildListComment(scifi);
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        when(commentRepository.findById(parent.getId())).thenReturn(Optional.of(parent));
        when(userRepository.getReferenceById(lucasId)).thenReturn(lucas);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        commentService.createCommentOnList(lucasId, listId, new CommentCreationDTO("Totally agree", parent.getId(), null));

        verify(commentRepository).save(commentCaptor.capture());
        assertThat(commentCaptor.getValue().getParentComment()).isEqualTo(parent);
    }

    @Test
    @DisplayName("[createCommentOnList] Should Throw NotFoundException - When Parent Comment Does Not Exist")
    void shouldThrowNotFoundExceptionWhenParentCommentDoesNotExistOnList() {
        UUID missingParentId = UUID.randomUUID();
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        when(commentRepository.findById(missingParentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> commentService.createCommentOnList(
                lucasId, listId, new CommentCreationDTO("Reply", missingParentId, null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Parent comment not found");

        verify(commentRepository, never()).save(any());
    }

    @Test
    @DisplayName("[createCommentOnList] Should Throw BadRequestException - When Parent Comment Targets A Different List")
    void shouldThrowBadRequestExceptionWhenParentCommentTargetsADifferentList() {
        UserList horror = UserList.builder()
                .id(UUID.randomUUID())
                .user(marina)
                .name("Underrated horror")
                .visibility(UserListVisibility.PUBLIC)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        Comment parentOnOtherList = buildListComment(horror);
        when(userListRepository.findById(listId)).thenReturn(Optional.of(scifi));
        when(commentRepository.findById(parentOnOtherList.getId())).thenReturn(Optional.of(parentOnOtherList));

        assertThatThrownBy(() -> commentService.createCommentOnList(
                lucasId, listId, new CommentCreationDTO("Reply", parentOnOtherList.getId(), null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Parent comment must target the same list");

        verify(commentRepository, never()).save(any());
        verifyNoInteractions(socialNotificationService);
    }

    // ---------- createCommentOnDiaryEntry ----------

    @Test
    @DisplayName("[createCommentOnDiaryEntry] Should Save Comment Targeting Diary Entry - When Owner Profile Is Public")
    void shouldSaveCommentTargetingDiaryEntryWhenOwnerProfileIsPublic() {
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.of(diaryEntry));
        when(userRepository.getReferenceById(lucasId)).thenReturn(lucas);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        CommentResponseDTO result = commentService.createCommentOnDiaryEntry(
                lucasId, diaryEntryId, new CommentCreationDTO("Agreed", null, null));

        assertThat(result).isEqualTo(responseDto);
        InOrder notificationOrder = inOrder(commentRepository, socialNotificationService);
        notificationOrder.verify(commentRepository).save(commentCaptor.capture());
        Comment saved = commentCaptor.getValue();
        assertThat(saved.getDiaryEntry()).isEqualTo(diaryEntry);
        assertThat(saved.getContent()).isNull();
        assertThat(saved.getList()).isNull();
        assertThat(saved.getUser()).isEqualTo(lucas);
        notificationOrder.verify(socialNotificationService).notifyCommentReceived(
                lucasId, marinaId, NotificationTargetType.DIARY_ENTRY, diaryEntryId);
    }

    @Test
    @DisplayName("[createCommentOnDroppedEntry] Should Save Comment Targeting Dropped Entry")
    void shouldSaveCommentTargetingDroppedEntry() {
        UUID droppedEntryId = UUID.randomUUID();
        DroppedEntry droppedEntry = DroppedEntry.builder()
                .id(droppedEntryId)
                .user(marina)
                .content(fightClub)
                .type(ContentType.MOVIE)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        when(droppedEntryRepository.findByIdWithUserAndContent(droppedEntryId)).thenReturn(Optional.of(droppedEntry));
        when(userRepository.getReferenceById(lucasId)).thenReturn(lucas);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        CommentResponseDTO result = commentService.createCommentOnDroppedEntry(
                lucasId, droppedEntryId, new CommentCreationDTO("Stopped halfway", null, null));

        assertThat(result).isEqualTo(responseDto);
        InOrder notificationOrder = inOrder(commentRepository, socialNotificationService);
        notificationOrder.verify(commentRepository).save(commentCaptor.capture());
        Comment saved = commentCaptor.getValue();
        assertThat(saved.getDroppedEntry()).isEqualTo(droppedEntry);
        assertThat(saved.getDiaryEntry()).isNull();
        assertThat(saved.getContent()).isNull();
        notificationOrder.verify(socialNotificationService).notifyCommentReceived(
                lucasId, marinaId, NotificationTargetType.DROPPED_ENTRY, droppedEntryId);
    }

    @Test
    @DisplayName("[createCommentOnPick] Should Save Comment Targeting Pick - When Pick Is Public")
    void shouldSaveCommentTargetingPickWhenPickIsPublic() {
        when(pickRepository.findByIdWithUserAndTemplateAndCreator(pickId)).thenReturn(Optional.of(pick));
        when(userRepository.getReferenceById(lucasId)).thenReturn(lucas);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        CommentResponseDTO result = commentService.createCommentOnPick(
                lucasId, pickId, new CommentCreationDTO("Great choice", null, null));

        assertThat(result).isEqualTo(responseDto);
        InOrder notificationOrder = inOrder(commentRepository, socialNotificationService);
        notificationOrder.verify(commentRepository).save(commentCaptor.capture());
        Comment saved = commentCaptor.getValue();
        assertThat(saved.getPick()).isEqualTo(pick);
        assertThat(saved.getContent()).isNull();
        assertThat(saved.getList()).isNull();
        assertThat(saved.getDiaryEntry()).isNull();
        assertThat(saved.getDroppedEntry()).isNull();
        assertThat(saved.getPicksTemplate()).isNull();
        notificationOrder.verify(socialNotificationService).notifyCommentReceived(
                lucasId, marinaId, NotificationTargetType.PICK, pickId);
    }

    @Test
    @DisplayName("[createCommentOnPick] Should Reject Interaction - When Template Creator Is Blocked")
    void shouldRejectCommentOnPickWhenTemplateCreatorIsBlocked() {
        User independentPickOwner = User.builder().id(UUID.randomUUID()).username("pick-owner")
                .name("Pick Owner").email("pick-owner@example.com").password("hash")
                .isProfilePublic(true).createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
        Pick pickOwnedByAnotherUser = Pick.builder().id(pickId).picksTemplate(template).user(independentPickOwner)
                .visibility(PickVisibility.PUBLIC).createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
        when(pickRepository.findByIdWithUserAndTemplateAndCreator(pickId))
                .thenReturn(Optional.of(pickOwnedByAnotherUser));
        doAnswer(invocation -> {
            Collection<UUID> counterparts = invocation.getArgument(1);
            if (counterparts.contains(marinaId)) {
                throw new ForbiddenException("This interaction is not allowed");
            }
            return null;
        }).when(userBlockAccessService).lockAndAssertInteractionAllowed(eq(lucasId), anyCollection());

        assertThatThrownBy(() -> commentService.createCommentOnPick(
                lucasId, pickId, new CommentCreationDTO("Comment on blocked template", null, null)))
                .isInstanceOf(ForbiddenException.class);

        verify(commentRepository, never()).save(any(Comment.class));
    }

    @Test
    @DisplayName("[createCommentOnPicksTemplate] Should Save Comment Targeting Template - When Creator Exists")
    void shouldSaveCommentTargetingTemplateWhenCreatorExists() {
        when(picksTemplateRepository.findById(templateId)).thenReturn(Optional.of(template));
        when(userRepository.getReferenceById(lucasId)).thenReturn(lucas);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        CommentResponseDTO result = commentService.createCommentOnPicksTemplate(
                lucasId, templateId, new CommentCreationDTO("Useful template", null, null));

        assertThat(result).isEqualTo(responseDto);
        InOrder notificationOrder = inOrder(commentRepository, socialNotificationService);
        notificationOrder.verify(commentRepository).save(commentCaptor.capture());
        Comment saved = commentCaptor.getValue();
        assertThat(saved.getPicksTemplate()).isEqualTo(template);
        assertThat(saved.getContent()).isNull();
        assertThat(saved.getList()).isNull();
        assertThat(saved.getDiaryEntry()).isNull();
        assertThat(saved.getDroppedEntry()).isNull();
        assertThat(saved.getPick()).isNull();
        notificationOrder.verify(socialNotificationService).notifyCommentReceived(
                lucasId, marinaId, NotificationTargetType.PICKS_TEMPLATE, templateId);
    }

    @Test
    @DisplayName("[createCommentOnPicksTemplate] Should Save Official Template Comment Without Notification - When Creator Is Null")
    void shouldSaveOfficialTemplateCommentWithoutNotificationWhenCreatorIsNull() {
        PicksTemplate officialTemplate = PicksTemplate.builder()
                .id(templateId)
                .creator(null)
                .origin(PickOrigin.OFFICIAL)
                .name("Official awards")
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        when(picksTemplateRepository.findById(templateId)).thenReturn(Optional.of(officialTemplate));
        when(userRepository.getReferenceById(lucasId)).thenReturn(lucas);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        commentService.createCommentOnPicksTemplate(
                lucasId, templateId, new CommentCreationDTO("Looks useful", null, null));

        verify(commentRepository).save(commentCaptor.capture());
        assertThat(commentCaptor.getValue().getPicksTemplate()).isEqualTo(officialTemplate);
        verifyNoInteractions(socialNotificationService);
    }

    @Test
    @DisplayName("[createCommentOnPicksTemplate] Should Notify Creator - When Official Template Has Creator")
    void shouldNotifyCreatorWhenOfficialTemplateHasCreator() {
        PicksTemplate officialTemplate = PicksTemplate.builder()
                .id(templateId)
                .creator(marina)
                .origin(PickOrigin.OFFICIAL)
                .name("Official awards")
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        when(picksTemplateRepository.findById(templateId)).thenReturn(Optional.of(officialTemplate));
        when(userRepository.getReferenceById(lucasId)).thenReturn(lucas);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        commentService.createCommentOnPicksTemplate(
                lucasId, templateId, new CommentCreationDTO("Looks useful", null, null));

        InOrder notificationOrder = inOrder(commentRepository, socialNotificationService);
        notificationOrder.verify(commentRepository).save(commentCaptor.capture());
        assertThat(commentCaptor.getValue().getPicksTemplate()).isEqualTo(officialTemplate);
        notificationOrder.verify(socialNotificationService).notifyCommentReceived(
                lucasId, marinaId, NotificationTargetType.PICKS_TEMPLATE, templateId);
    }

    @Test
    @DisplayName("[createCommentOnDiaryEntry] Should Throw NotFoundException - When Diary Entry Does Not Exist")
    void shouldThrowNotFoundExceptionWhenDiaryEntryDoesNotExistOnCreate() {
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> commentService.createCommentOnDiaryEntry(
                lucasId, diaryEntryId, new CommentCreationDTO("Agreed", null, null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Diary entry not found");

        verify(commentRepository, never()).save(any());
    }

    @Test
    @DisplayName("[createCommentOnDiaryEntry] Should Save Comment - When Owner Profile Is Private And Commenter Is The Owner")
    void shouldSaveCommentWhenOwnerProfileIsPrivateAndCommenterIsTheOwner() {
        marina.setIsProfilePublic(false);
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.of(diaryEntry));
        when(userRepository.getReferenceById(marinaId)).thenReturn(marina);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        commentService.createCommentOnDiaryEntry(marinaId, diaryEntryId, new CommentCreationDTO("My own entry", null, null));

        verify(commentRepository).save(any(Comment.class));
        verifyNoInteractions(socialNotificationService);
    }

    @Test
    @DisplayName("[createCommentOnDiaryEntry] Should Save Comment - When Owner Profile Is Private And Commenter Follows The Owner")
    void shouldSaveCommentWhenOwnerProfileIsPrivateAndCommenterFollowsTheOwner() {
        marina.setIsProfilePublic(false);
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.of(diaryEntry));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(lucasId, marinaId, FollowStatus.ACCEPTED))
                .thenReturn(true);
        when(userRepository.getReferenceById(lucasId)).thenReturn(lucas);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        commentService.createCommentOnDiaryEntry(lucasId, diaryEntryId, new CommentCreationDTO("Agreed", null, null));

        verify(commentRepository).save(any(Comment.class));
    }

    @Test
    @DisplayName("[createCommentOnDiaryEntry] Should Throw ForbiddenException - When Owner Profile Is Private And Commenter Does Not Follow The Owner")
    void shouldThrowForbiddenExceptionWhenOwnerProfileIsPrivateAndCommenterDoesNotFollowTheOwner() {
        marina.setIsProfilePublic(false);
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.of(diaryEntry));
        when(followerRepository.existsByFollowerIdAndFollowedIdAndStatus(lucasId, marinaId, FollowStatus.ACCEPTED))
                .thenReturn(false);

        assertThatThrownBy(() -> commentService.createCommentOnDiaryEntry(
                lucasId, diaryEntryId, new CommentCreationDTO("Agreed", null, null)))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("This diary entry is private");

        verify(commentRepository, never()).save(any());
        verifyNoInteractions(socialNotificationService);
    }

    @Test
    @DisplayName("[createCommentOnDiaryEntry] Should Save Reply - When Parent Comment Targets The Same Diary Entry")
    void shouldSaveReplyWhenParentCommentTargetsTheSameDiaryEntry() {
        Comment parent = buildDiaryEntryComment(diaryEntry);
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.of(diaryEntry));
        when(commentRepository.findById(parent.getId())).thenReturn(Optional.of(parent));
        when(userRepository.getReferenceById(lucasId)).thenReturn(lucas);
        when(commentRepository.save(any(Comment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(commentMapper.commentToResponseDto(any(Comment.class), eq(false))).thenReturn(responseDto);

        commentService.createCommentOnDiaryEntry(
                lucasId, diaryEntryId, new CommentCreationDTO("Totally agree", parent.getId(), null));

        InOrder notificationOrder = inOrder(commentRepository, socialNotificationService);
        notificationOrder.verify(commentRepository).save(commentCaptor.capture());
        assertThat(commentCaptor.getValue().getParentComment()).isEqualTo(parent);
        notificationOrder.verify(socialNotificationService).notifyCommentReceived(
                lucasId, marinaId, NotificationTargetType.DIARY_ENTRY, diaryEntryId);
    }

    @Test
    @DisplayName("[createCommentOnDiaryEntry] Should Throw NotFoundException - When Parent Comment Does Not Exist")
    void shouldThrowNotFoundExceptionWhenParentCommentDoesNotExistOnDiaryEntry() {
        UUID missingParentId = UUID.randomUUID();
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.of(diaryEntry));
        when(commentRepository.findById(missingParentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> commentService.createCommentOnDiaryEntry(
                lucasId, diaryEntryId, new CommentCreationDTO("Reply", missingParentId, null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Parent comment not found");

        verify(commentRepository, never()).save(any());
    }

    @Test
    @DisplayName("[createCommentOnDiaryEntry] Should Throw BadRequestException - When Parent Comment Targets A Different Diary Entry")
    void shouldThrowBadRequestExceptionWhenParentCommentTargetsADifferentDiaryEntry() {
        DiaryEntry otherEntry = DiaryEntry.builder()
                .id(UUID.randomUUID())
                .user(marina)
                .content(fightClub)
                .watchNumber(1)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        Comment parentOnOtherEntry = buildDiaryEntryComment(otherEntry);
        when(diaryEntryRepository.findByIdWithUser(diaryEntryId)).thenReturn(Optional.of(diaryEntry));
        when(commentRepository.findById(parentOnOtherEntry.getId())).thenReturn(Optional.of(parentOnOtherEntry));

        assertThatThrownBy(() -> commentService.createCommentOnDiaryEntry(
                lucasId, diaryEntryId, new CommentCreationDTO("Reply", parentOnOtherEntry.getId(), null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Parent comment must target the same diary entry");

        verify(commentRepository, never()).save(any());
        verifyNoInteractions(socialNotificationService);
    }

    // ---------- deleteComment ----------

    @Test
    @DisplayName("[deleteComment] Should Delete The Comment - When It Is Owned By The Requester")
    void shouldDeleteTheCommentWhenItIsOwnedByTheRequester() {
        Comment comment = buildContentComment(fightClub);
        when(commentRepository.findById(comment.getId())).thenReturn(Optional.of(comment));

        commentService.deleteComment(lucasId, comment.getId());

        verify(commentRepository).delete(comment);
    }

    @Test
    @DisplayName("[deleteComment] Should Throw NotFoundException - When The Comment Does Not Exist")
    void shouldThrowNotFoundExceptionWhenTheCommentDoesNotExist() {
        UUID commentId = UUID.randomUUID();
        when(commentRepository.findById(commentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> commentService.deleteComment(lucasId, commentId))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Comment not found");

        verify(commentRepository, never()).delete(any());
    }

    @Test
    @DisplayName("[deleteComment] Should Throw NotFoundException - When The Comment Belongs To Another User")
    void shouldThrowNotFoundExceptionWhenTheCommentBelongsToAnotherUser() {
        Comment comment = buildContentComment(fightClub);
        when(commentRepository.findById(comment.getId())).thenReturn(Optional.of(comment));

        assertThatThrownBy(() -> commentService.deleteComment(marinaId, comment.getId()))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Comment not found");

        verify(commentRepository, never()).delete(any());
    }

    @Test
    @DisplayName("[updateComment] Should Edit Only Mutable Fields And Preserve Like State - When Owned")
    void shouldEditOnlyMutableFieldsAndPreserveLikeStateWhenOwned() {
        Comment parent = buildContentComment(fightClub);
        LocalDateTime createdAt = LocalDateTime.now().minusDays(1);
        LocalDateTime previousUpdatedAt = LocalDateTime.now().minusHours(1);
        Comment comment = Comment.builder()
                .id(UUID.randomUUID())
                .user(lucas)
                .content(fightClub)
                .parentComment(parent)
                .text("Existing reply")
                .containsSpoiler(false)
                .createdAt(createdAt)
                .updatedAt(previousUpdatedAt)
                .likesCount(7)
                .build();
        UUID commentId = comment.getId();
        when(commentRepository.findById(commentId)).thenReturn(Optional.of(comment));
        when(commentRepository.save(comment)).thenReturn(comment);
        when(likeService.getLikedCommentIds(lucasId, List.of(commentId))).thenReturn(Set.of(commentId));
        when(commentMapper.commentToResponseDto(comment, true)).thenReturn(responseDto);

        CommentResponseDTO result = commentService.updateComment(
                lucasId, commentId, new CommentUpdateDTO("Edited comment", true));

        assertThat(result).isEqualTo(responseDto);
        assertThat(comment.getText()).isEqualTo("Edited comment");
        assertThat(comment.getContainsSpoiler()).isTrue();
        assertThat(comment.getLikesCount()).isEqualTo(7);
        assertThat(comment.getCreatedAt()).isEqualTo(createdAt);
        assertThat(comment.getUpdatedAt()).isAfter(previousUpdatedAt);
        assertThat(comment.getUser().getId()).isEqualTo(lucasId);
        assertThat(comment.getContent()).isEqualTo(fightClub);
        assertThat(comment.getParentComment()).isEqualTo(parent);
        verify(commentMapper).commentToResponseDto(comment, true);
        verifyNoInteractions(socialNotificationService);
    }

    @Test
    @DisplayName("[updateComment] Should Not Find Comment Owned By Another User - When Requester Is Not Author")
    void shouldNotFindCommentOwnedByAnotherUserWhenRequesterIsNotAuthor() {
        Comment comment = buildContentComment(fightClub);
        when(commentRepository.findById(comment.getId())).thenReturn(Optional.of(comment));

        assertThatThrownBy(() -> commentService.updateComment(
                marinaId, comment.getId(), new CommentUpdateDTO("Edited comment", null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Comment not found");

        verify(commentRepository, never()).save(any());
    }
}
