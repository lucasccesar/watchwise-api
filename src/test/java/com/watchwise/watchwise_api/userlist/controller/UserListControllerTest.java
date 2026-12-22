package com.watchwise.watchwise_api.userlist.controller;

import com.watchwise.watchwise_api.common.dto.PageResponseDTO;
import com.watchwise.watchwise_api.content.dto.ContentRefCreationDTO;
import com.watchwise.watchwise_api.content.dto.ContentRefDTO;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.userlist.dto.UserListBulkCreationDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListCreationDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListDetailedResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListItemResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListPatchDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListProgressResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListViewItemType;
import com.watchwise.watchwise_api.userlist.dto.UserListViewQueryMode;
import com.watchwise.watchwise_api.userlist.dto.UserListViewRequest;
import com.watchwise.watchwise_api.userlist.dto.UserListViewSource;
import com.watchwise.watchwise_api.userlist.service.UserListViewService;
import com.watchwise.watchwise_api.userlist.entity.UserListVisibility;
import com.watchwise.watchwise_api.userlist.service.UserListService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserListControllerTest {

    @Mock
    private UserListService userListService;

    @Mock
    private UserListViewService userListViewService;

    @InjectMocks
    private UserListController userListController;

    private UUID currentUserId;

    @BeforeEach
    void setUp() {
        currentUserId = UUID.randomUUID();

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(currentUserId, null, List.of())
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("[getUserLists] Should Return Ok With The Service Result Wrapped In A Page Envelope - When Called")
    void shouldReturnOkWithTheServiceResultWrappedInAPageEnvelopeWhenGettingUserLists() {
        UUID targetUserId = UUID.randomUUID();
        UserListResponseDTO dto = buildResponseDto();
        Page<UserListResponseDTO> page = new PageImpl<>(List.of(dto));
        when(userListService.getUserLists(currentUserId, targetUserId, 1, 10, null, null, null)).thenReturn(page);

        ResponseEntity<PageResponseDTO<UserListResponseDTO>> result = userListController.getUserLists(targetUserId, 1, 10, null, null, null);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody().content()).containsExactly(dto);
    }

    @Test
    @DisplayName("[getUserLists] Should Resolve The Current User Id From The Security Context - When Called")
    void shouldResolveTheCurrentUserIdFromTheSecurityContextWhenGettingUserLists() {
        UUID targetUserId = UUID.randomUUID();
        when(userListService.getUserLists(currentUserId, targetUserId, 1, 10, null, null, null)).thenReturn(Page.empty());

        userListController.getUserLists(targetUserId, 1, 10, null, null, null);

        verify(userListService).getUserLists(currentUserId, targetUserId, 1, 10, null, null, null);
    }

    @Test
    @DisplayName("[getUserLists] Should Pass ContentId Through To The Service - When Given")
    void shouldPassContentIdThroughToTheServiceWhenGiven() {
        UUID targetUserId = UUID.randomUUID();
        UUID contentId = UUID.randomUUID();
        when(userListService.getUserLists(currentUserId, targetUserId, 1, 10, null, null, contentId)).thenReturn(Page.empty());

        userListController.getUserLists(targetUserId, 1, 10, null, null, contentId);

        verify(userListService).getUserLists(currentUserId, targetUserId, 1, 10, null, null, contentId);
    }

    @Test
    @DisplayName("[getLikedLists] Should Return Ok With The Service Result Wrapped In A Page Envelope - When Called")
    void shouldReturnOkWithTheServiceResultWrappedInAPageEnvelopeWhenGettingLikedLists() {
        UserListResponseDTO dto = buildResponseDto();
        Page<UserListResponseDTO> page = new PageImpl<>(List.of(dto));
        when(userListService.getLikedLists(currentUserId, 1, 10)).thenReturn(page);

        ResponseEntity<PageResponseDTO<UserListResponseDTO>> result = userListController.getLikedLists(1, 10);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody().content()).containsExactly(dto);
    }

    @Test
    @DisplayName("[getLikedLists] Should Resolve The Current User Id From The Security Context - When Called")
    void shouldResolveTheCurrentUserIdFromTheSecurityContextWhenGettingLikedLists() {
        when(userListService.getLikedLists(currentUserId, 1, 10)).thenReturn(Page.empty());

        userListController.getLikedLists(1, 10);

        verify(userListService).getLikedLists(currentUserId, 1, 10);
    }

    @Test
    @DisplayName("[getDiscoverLists] Should Return Ok With The Service Result Wrapped In A Page Envelope - When Called")
    void shouldReturnOkWithTheServiceResultWrappedInAPageEnvelopeWhenGettingDiscoverLists() {
        UserListResponseDTO dto = buildResponseDto();
        Page<UserListResponseDTO> page = new PageImpl<>(List.of(dto));
        when(userListService.getDiscoverLists(currentUserId, 1, 10)).thenReturn(page);

        ResponseEntity<PageResponseDTO<UserListResponseDTO>> result = userListController.getDiscoverLists(1, 10);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody().content()).containsExactly(dto);
    }

    @Test
    @DisplayName("[getDiscoverLists] Should Pass The Exact Current User Id And Optional Parameters To The Service - When Called Without Parameters")
    void shouldPassTheExactCurrentUserIdAndOptionalParametersToTheServiceWhenGettingDiscoverListsWithoutParameters() {
        when(userListService.getDiscoverLists(currentUserId, null, null)).thenReturn(Page.empty());

        userListController.getDiscoverLists(null, null);

        verify(userListService).getDiscoverLists(currentUserId, null, null);
    }

    @Test
    @DisplayName("[getMyListView] Should Forward All Filters And The Authenticated Viewer - When Parameters Are Supplied")
    void myViewPassesAllParametersAndAuthenticatedViewer() {
        when(userListViewService.getView(any())).thenReturn(Page.empty());
        userListController.getMyListView(UserListViewSource.ALL, UserListViewItemType.SERIES,
                "Drama", "likesCount", "desc", 2, 25);

        ArgumentCaptor<UserListViewRequest> request = ArgumentCaptor.forClass(UserListViewRequest.class);
        verify(userListViewService).getView(request.capture());
        assertThat(request.getValue()).isEqualTo(new UserListViewRequest(currentUserId, null,
                UserListViewQueryMode.MY, UserListViewSource.ALL, null, UserListViewItemType.SERIES,
                "Drama", "likesCount", "desc", 2, 25));
    }

    @Test
    @DisplayName("[getMyListView] Should Leave Source Unset - When It Is Omitted")
    void myViewLeavesOmittedSourceNull() {
        when(userListViewService.getView(any())).thenReturn(Page.empty());
        userListController.getMyListView(null, null, null, null, null, null, null);

        ArgumentCaptor<UserListViewRequest> request = ArgumentCaptor.forClass(UserListViewRequest.class);
        verify(userListViewService).getView(request.capture());
        assertThat(request.getValue().viewerId()).isEqualTo(currentUserId);
        assertThat(request.getValue().mode()).isEqualTo(UserListViewQueryMode.MY);
        assertThat(request.getValue().source()).isNull();
    }

    @Test
    @DisplayName("[getUserListView] Should Use The Target As Owner And The Authenticated Viewer - When Reading A User")
    void userViewUsesTargetAsOwnerAndAuthenticatedViewer() {
        when(userListViewService.getView(any())).thenReturn(Page.empty());
        UUID ownerId = UUID.randomUUID();
        userListController.getUserListView(ownerId, UserListViewItemType.MOVIE, "Drama",
                "name", "asc", 3, 15);

        ArgumentCaptor<UserListViewRequest> request = ArgumentCaptor.forClass(UserListViewRequest.class);
        verify(userListViewService).getView(request.capture());
        assertThat(request.getValue()).isEqualTo(new UserListViewRequest(currentUserId, ownerId,
                UserListViewQueryMode.USER, null, null, UserListViewItemType.MOVIE,
                "Drama", "name", "asc", 3, 15));
    }

    @Test
    @DisplayName("[getDiscoverListView] Should Forward Query Filters Sort And Pagination - When Parameters Are Supplied")
    void discoverViewPassesQueryFiltersSortAndPagination() {
        when(userListViewService.getView(any())).thenReturn(Page.empty());
        userListController.getDiscoverListView("  space  ", UserListViewItemType.SERIES, "Drama",
                "commentsCount", "desc", 4, 20);

        ArgumentCaptor<UserListViewRequest> request = ArgumentCaptor.forClass(UserListViewRequest.class);
        verify(userListViewService).getView(request.capture());
        assertThat(request.getValue()).isEqualTo(new UserListViewRequest(currentUserId, null,
                UserListViewQueryMode.DISCOVER, null, "  space  ", UserListViewItemType.SERIES,
                "Drama", "commentsCount", "desc", 4, 20));
    }

    @Test
    @DisplayName("[getUserListById] Should Return Ok With The Service Result - When Called")
    void shouldReturnOkWithTheServiceResultWhenGettingUserListById() {
        UUID listId = UUID.randomUUID();
        UserListDetailedResponseDTO dto = buildDetailedResponseDto();
        when(userListService.getUserListById(currentUserId, listId, null, null, null, null, null, null)).thenReturn(dto);

        ResponseEntity<UserListDetailedResponseDTO> result = userListController.getUserListById(listId, null, null, null, null, null, null);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isEqualTo(dto);
    }

    @Test
    @DisplayName("[getUserListById] Should Resolve The Current User Id And Forward Page And Size - When Called")
    void shouldResolveTheCurrentUserIdAndForwardPageAndSizeWhenGettingUserListById() {
        UUID listId = UUID.randomUUID();
        when(userListService.getUserListById(currentUserId, listId, null, null, null, null, 2, 24)).thenReturn(buildDetailedResponseDto());

        userListController.getUserListById(listId, null, null, null, null, 2, 24);

        verify(userListService).getUserListById(currentUserId, listId, null, null, null, null, 2, 24);
    }

    @Test
    @DisplayName("[getUserListProgress] Should Return Ok With The Service Result - When Called")
    void shouldReturnOkWithTheServiceResultWhenGettingUserListProgress() {
        UUID listId = UUID.randomUUID();
        UserListProgressResponseDTO dto = buildProgressResponseDto();
        when(userListService.getUserListProgress(currentUserId, listId)).thenReturn(dto);

        ResponseEntity<UserListProgressResponseDTO> result = userListController.getUserListProgress(listId);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isEqualTo(dto);
    }

    @Test
    @DisplayName("[getUserListProgress] Should Resolve The Current User Id From The Security Context - When Called")
    void shouldResolveTheCurrentUserIdFromTheSecurityContextWhenGettingUserListProgress() {
        UUID listId = UUID.randomUUID();
        when(userListService.getUserListProgress(currentUserId, listId)).thenReturn(buildProgressResponseDto());

        userListController.getUserListProgress(listId);

        verify(userListService).getUserListProgress(currentUserId, listId);
    }

    @Test
    @DisplayName("[createUserList] Should Return Created With The Service Result - When Called")
    void shouldReturnCreatedWithTheServiceResultWhenCreatingUserList() {
        UserListCreationDTO creationDTO = new UserListCreationDTO("Best sci-fi of the 90s", null, UserListVisibility.PRIVATE);
        UserListResponseDTO dto = buildResponseDto();
        when(userListService.createUserList(currentUserId, creationDTO)).thenReturn(dto);

        ResponseEntity<UserListResponseDTO> result = userListController.createUserList(creationDTO, null);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.getBody()).isEqualTo(dto);
    }

    @Test
    @DisplayName("[createUserList] Should Resolve The Current User Id From The Security Context - When Called")
    void shouldResolveTheCurrentUserIdFromTheSecurityContextWhenCreatingUserList() {
        UserListCreationDTO creationDTO = new UserListCreationDTO("My list", null, null);
        when(userListService.createUserList(currentUserId, creationDTO)).thenReturn(buildResponseDto());

        userListController.createUserList(creationDTO, null);

        verify(userListService).createUserList(currentUserId, creationDTO);
    }

    @Test
    @DisplayName("[createUserListWithItems] Should Return Created With The Service Result - When Called")
    void shouldReturnCreatedWithTheServiceResultWhenCreatingUserListWithItems() {
        UserListBulkCreationDTO creationDTO = new UserListBulkCreationDTO(
                "Best sci-fi of the 90s", null, UserListVisibility.PRIVATE, List.of(buildContentRef()));
        UserListDetailedResponseDTO dto = buildDetailedResponseDto();
        when(userListService.createUserListWithItems(currentUserId, creationDTO)).thenReturn(dto);

        ResponseEntity<UserListDetailedResponseDTO> result = userListController.createUserListWithItems(creationDTO, null);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.getBody()).isEqualTo(dto);
    }

    @Test
    @DisplayName("[createUserListWithItems] Should Resolve The Current User Id From The Security Context - When Called")
    void shouldResolveTheCurrentUserIdFromTheSecurityContextWhenCreatingUserListWithItems() {
        UserListBulkCreationDTO creationDTO = new UserListBulkCreationDTO(
                "My list", null, null, List.of(buildContentRef()));
        when(userListService.createUserListWithItems(currentUserId, creationDTO)).thenReturn(buildDetailedResponseDto());

        userListController.createUserListWithItems(creationDTO, null);

        verify(userListService).createUserListWithItems(currentUserId, creationDTO);
    }

    @Test
    @DisplayName("[updateUserList] Should Return Ok With The Service Result - When Called")
    void shouldReturnOkWithTheServiceResultWhenUpdatingUserList() {
        UUID listId = UUID.randomUUID();
        UserListPatchDTO updateDTO = new UserListPatchDTO("New name", null, UserListVisibility.PRIVATE);
        UserListResponseDTO dto = buildResponseDto();
        when(userListService.updateUserList(currentUserId, listId, updateDTO)).thenReturn(dto);

        ResponseEntity<UserListResponseDTO> result = userListController.updateUserList(listId, updateDTO, null);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isEqualTo(dto);
    }

    @Test
    @DisplayName("[updateUserList] Should Resolve The Current User Id From The Security Context - When Called")
    void shouldResolveTheCurrentUserIdFromTheSecurityContextWhenUpdatingUserList() {
        UUID listId = UUID.randomUUID();
        UserListPatchDTO updateDTO = new UserListPatchDTO("New name", null, null);
        when(userListService.updateUserList(currentUserId, listId, updateDTO)).thenReturn(buildResponseDto());

        userListController.updateUserList(listId, updateDTO, null);

        verify(userListService).updateUserList(currentUserId, listId, updateDTO);
    }

    @Test
    @DisplayName("[updateUserList] Should Return NoContent And Apply Minimal Preference - When Prefer Contains Minimal")
    void shouldReturnNoContentAndApplyMinimalPreferenceWhenPreferContainsMinimal() {
        UUID listId = UUID.randomUUID();
        UserListPatchDTO updateDTO = new UserListPatchDTO("New name", null, null);

        ResponseEntity<UserListResponseDTO> result = userListController.updateUserList(
                listId, updateDTO, List.of("respond-async, return=minimal; handled=strict"));

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(result.getHeaders().getFirst("Preference-Applied")).isEqualTo("return=minimal");
        assertThat(result.getBody()).isNull();
        verify(userListService).updateUserListWithoutRepresentation(currentUserId, listId, updateDTO);
    }

    @Test
    @DisplayName("[deleteUserList] Should Return NoContent - When Called")
    void shouldReturnNoContentWhenDeletingUserList() {
        UUID listId = UUID.randomUUID();

        ResponseEntity<Void> result = userListController.deleteUserList(listId);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    @DisplayName("[deleteUserList] Should Resolve The Current User Id From The Security Context - When Called")
    void shouldResolveTheCurrentUserIdFromTheSecurityContextWhenDeletingUserList() {
        UUID listId = UUID.randomUUID();

        userListController.deleteUserList(listId);

        verify(userListService).deleteUserList(currentUserId, listId);
    }

    private UserListResponseDTO buildResponseDto() {
        LocalDateTime now = LocalDateTime.now();
        return new UserListResponseDTO(UUID.randomUUID(), "My list", null, UserListVisibility.PUBLIC, 0.0, now, now, List.of(), 0L, 0, false, 0L, 0L, 0L, 1, null, null);
    }

    private UserListDetailedResponseDTO buildDetailedResponseDto() {
        LocalDateTime now = LocalDateTime.now();
        UserListItemResponseDTO item = new UserListItemResponseDTO(
                UUID.randomUUID(),
                new ContentRefDTO(UUID.randomUUID(), "100", ContentType.MOVIE, null, null, null, null, null, now, now),
                null, 1, null, now, now);
        return new UserListDetailedResponseDTO(UUID.randomUUID(), "My list", null, UserListVisibility.PUBLIC, 0.0, now, now,
                List.of(item), 1, 20, 1L, 1, false, 0, false, 1L, 0L, 0L, 1, null);
    }

    private UserListProgressResponseDTO buildProgressResponseDto() {
        LocalDateTime now = LocalDateTime.now();
        return new UserListProgressResponseDTO(
                UUID.randomUUID(), "My list", null, UserListVisibility.PUBLIC, now, now,
                0, false, 1L, 0L, 0L, 1, null, 1L, 0L, 0.0, List.of(), null, null,
                1, 1, 1L, 1, false, null);
    }

    private ContentRefCreationDTO buildContentRef() {
        return new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null);
    }
}
