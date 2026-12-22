package com.watchwise.watchwise_api.userlist.controller;

import com.watchwise.watchwise_api.common.http.PreferHeaderParser;
import com.watchwise.watchwise_api.common.dto.PageResponseDTO;
import com.watchwise.watchwise_api.common.dto.PageWithBackdropResponseDTO;
import com.watchwise.watchwise_api.common.idempotency.IdempotentPublication;
import com.watchwise.watchwise_api.common.idempotency.UserActionOperation;
import com.watchwise.watchwise_api.content.dto.WatchStatus;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.userlist.dto.UserListBulkCreationDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListCreationDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListDetailedResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListDetailViewResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListItemPageMode;
import com.watchwise.watchwise_api.userlist.dto.UserListItemPageRequest;
import com.watchwise.watchwise_api.userlist.dto.UserListPatchDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListProgressResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListProgressScreenDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListPickerOptionDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListCardDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListViewItemType;
import com.watchwise.watchwise_api.userlist.dto.UserListViewQueryMode;
import com.watchwise.watchwise_api.userlist.dto.UserListViewRequest;
import com.watchwise.watchwise_api.userlist.dto.UserListViewSource;
import com.watchwise.watchwise_api.userlist.dto.UserListOrderPageDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListOrderPatchDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListOrderRevisionDTO;
import com.watchwise.watchwise_api.userlist.service.UserListService;
import com.watchwise.watchwise_api.userlist.service.UserListDetailViewService;
import com.watchwise.watchwise_api.userlist.service.UserListOrderService;
import com.watchwise.watchwise_api.userlist.service.UserListViewService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;
import java.util.List;

@RestController
@RequiredArgsConstructor
public class UserListController {

    private final UserListService userListService;
    private final UserListViewService userListViewService;
    private final UserListDetailViewService userListDetailViewService;
    private final UserListOrderService userListOrderService;
    private final IdempotentPublication publication;

    @GetMapping("/users/me/lists/order")
    public ResponseEntity<UserListOrderPageDTO> getMyListOrder(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer size) {
        return ResponseEntity.ok(userListOrderService.getOwnedListOrder(getCurrentUserId(), cursor, size));
    }

    @PatchMapping("/users/me/lists/order")
    public ResponseEntity<UserListOrderRevisionDTO> reorderMyLists(
            @Valid @RequestBody UserListOrderPatchDTO patch) {
        return ResponseEntity.ok(userListOrderService.reorderOwnedLists(getCurrentUserId(), patch));
    }

    @GetMapping("/users/me/lists/view")
    public ResponseEntity<PageWithBackdropResponseDTO<UserListCardDTO>> getMyListView(
            @RequestParam(required = false) UserListViewSource source,
            @RequestParam(required = false) UserListViewItemType itemType,
            @RequestParam(required = false) String genre,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortDirection,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        Page<UserListCardDTO> view = userListViewService.getView(new UserListViewRequest(
                getCurrentUserId(), null, UserListViewQueryMode.MY,
                source, null, itemType, genre, sortBy, sortDirection, page, size));
        return ResponseEntity.ok(PageWithBackdropResponseDTO.of(view, firstPreviewBackdrop(view)));
    }

    @GetMapping("/users/{userId}/lists/view")
    public ResponseEntity<PageResponseDTO<UserListCardDTO>> getUserListView(
            @PathVariable UUID userId,
            @RequestParam(required = false) UserListViewItemType itemType,
            @RequestParam(required = false) String genre,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortDirection,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        return getListView(new UserListViewRequest(getCurrentUserId(), userId, UserListViewQueryMode.USER,
                null, null, itemType, genre, sortBy, sortDirection, page, size));
    }

    @GetMapping("/lists/discover/view")
    public ResponseEntity<PageResponseDTO<UserListCardDTO>> getDiscoverListView(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) UserListViewItemType itemType,
            @RequestParam(required = false) String genre,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortDirection,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        return getListView(new UserListViewRequest(getCurrentUserId(), null, UserListViewQueryMode.DISCOVER,
                null, q, itemType, genre, sortBy, sortDirection, page, size));
    }

    private ResponseEntity<PageResponseDTO<UserListCardDTO>> getListView(UserListViewRequest request) {
        return ResponseEntity.ok(PageResponseDTO.of(userListViewService.getView(request)));
    }

    private String firstPreviewBackdrop(Page<UserListCardDTO> view) {
        for (UserListCardDTO list : view.getContent()) {
            if (list != null && !list.previewCards().isEmpty()) {
                return list.previewCards().get(0).backdropPath();
            }
        }
        return null;
    }

    @GetMapping("/users/me/lists/content-picker")
    public ResponseEntity<PageResponseDTO<UserListPickerOptionDTO>> getOwnedListPicker(
            @RequestParam UUID contentId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ResponseEntity.ok(PageResponseDTO.of(
                userListService.getOwnedListPicker(getCurrentUserId(), contentId, page, size)));
    }

    @GetMapping("/users/{userId}/lists")
    public ResponseEntity<PageResponseDTO<UserListResponseDTO>> getUserLists(
            @PathVariable UUID userId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortDirection,
            @RequestParam(required = false) UUID contentId
    ) {
        Page<UserListResponseDTO> lists =
                userListService.getUserLists(getCurrentUserId(), userId, page, size, sortBy, sortDirection, contentId);
        return ResponseEntity.ok(PageResponseDTO.of(lists));
    }

    @GetMapping("/users/me/liked-lists")
    public ResponseEntity<PageResponseDTO<UserListResponseDTO>> getLikedLists(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        Page<UserListResponseDTO> lists = userListService.getLikedLists(getCurrentUserId(), page, size);
        return ResponseEntity.ok(PageResponseDTO.of(lists));
    }

    @GetMapping("/lists/discover")
    public ResponseEntity<PageResponseDTO<UserListResponseDTO>> getDiscoverLists(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        Page<UserListResponseDTO> lists = userListService.getDiscoverLists(getCurrentUserId(), page, size);
        return ResponseEntity.ok(PageResponseDTO.of(lists));
    }

    @PostMapping("/users/me/lists")
    public ResponseEntity<UserListResponseDTO> createUserList(
            @Valid @RequestBody UserListCreationDTO userListCreationDTO,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        UUID actor = getCurrentUserId();
        UserListResponseDTO created = key == null ? userListService.createUserList(actor, userListCreationDTO)
                : publication.publish(actor, UserActionOperation.USER_LIST_PUBLICATION, key, userListCreationDTO,
                UserListResponseDTO.class, () -> userListService.createUserList(actor, userListCreationDTO),
                UserListResponseDTO::id);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping("/users/me/lists/bulk")
    public ResponseEntity<UserListDetailedResponseDTO> createUserListWithItems(
            @Valid @RequestBody UserListBulkCreationDTO userListBulkCreationDTO,
            @RequestHeader(name = "Idempotency-Key", required = false) String key
    ) {
        UUID actor = getCurrentUserId();
        UserListDetailedResponseDTO created = key == null ? userListService.createUserListWithItems(actor, userListBulkCreationDTO)
                : publication.publish(actor, UserActionOperation.USER_LIST_BULK_PUBLICATION, key, userListBulkCreationDTO,
                UserListDetailedResponseDTO.class, () -> userListService.createUserListWithItems(actor, userListBulkCreationDTO),
                UserListDetailedResponseDTO::id);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/lists/{listId}")
    public ResponseEntity<UserListDetailedResponseDTO> getUserListById(
            @PathVariable UUID listId,
            @RequestParam(required = false) ContentType type,
            @RequestParam(required = false) String genre,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortDirection,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        UserListDetailedResponseDTO list = userListService.getUserListById(
                getCurrentUserId(), listId, type, genre, sortBy, sortDirection, page, size);
        return ResponseEntity.ok(list);
    }

    @GetMapping("/lists/{listId}/view")
    public ResponseEntity<UserListDetailViewResponseDTO> getUserListDetailView(
            @PathVariable UUID listId,
            @RequestParam(required = false) ContentType type,
            @RequestParam(required = false) String genre,
            @RequestParam(required = false) WatchStatus watchStatus,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortDirection,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        UserListItemPageRequest request = new UserListItemPageRequest(
                getCurrentUserId(), listId, type, genre, sortBy, sortDirection, watchStatus, page, size,
                UserListItemPageMode.VISUAL);
        return ResponseEntity.ok(userListDetailViewService.getView(request));
    }

    @GetMapping("/lists/{listId}/progress")
    public ResponseEntity<UserListProgressResponseDTO> getUserListProgress(@PathVariable UUID listId) {
        UserListProgressResponseDTO progress = userListService.getUserListProgress(getCurrentUserId(), listId);
        return ResponseEntity.ok(progress);
    }

    @GetMapping(value = "/lists/{listId}/progress", params = "view=screen")
    public ResponseEntity<UserListProgressScreenDTO> getUserListProgressScreen(@PathVariable UUID listId) {
        return ResponseEntity.ok(userListService.getUserListProgressScreen(getCurrentUserId(), listId));
    }

    @PatchMapping("/lists/{listId}")
    public ResponseEntity<UserListResponseDTO> updateUserList(
            @PathVariable UUID listId,
            @Valid @RequestBody UserListPatchDTO userListPatchDTO,
            @RequestHeader(name = "Prefer", required = false) List<String> preferHeaders
    ) {
        if (PreferHeaderParser.prefersMinimalRepresentation(preferHeaders)) {
            userListService.updateUserListWithoutRepresentation(getCurrentUserId(), listId, userListPatchDTO);
            return ResponseEntity.noContent().header("Preference-Applied", "return=minimal").build();
        }
        UserListResponseDTO updated = userListService.updateUserList(getCurrentUserId(), listId, userListPatchDTO);
        return ResponseEntity.ok(updated);
    }

    @DeleteMapping("/lists/{listId}")
    public ResponseEntity<Void> deleteUserList(@PathVariable UUID listId) {
        userListService.deleteUserList(getCurrentUserId(), listId);
        return ResponseEntity.noContent().build();
    }

    private UUID getCurrentUserId() {
        return (UUID) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }
}
