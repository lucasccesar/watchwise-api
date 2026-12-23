package com.watchwise.watchwise_api.userlist.controller;

import com.watchwise.watchwise_api.userlist.dto.UserListItemBulkCreationDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListItemBulkDeleteDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListItemCreationDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListItemPatchDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListItemResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListOrderPageDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListOrderPatchDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListOrderRevisionDTO;
import com.watchwise.watchwise_api.userlist.service.UserListItemService;
import com.watchwise.watchwise_api.userlist.service.UserListOrderService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/lists")
@RequiredArgsConstructor
public class UserListItemController {

    private final UserListItemService userListItemService;
    private final UserListOrderService userListOrderService;

    @GetMapping("/{listId}/items/order")
    public ResponseEntity<UserListOrderPageDTO> getListItemOrder(
            @PathVariable UUID listId,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer size) {
        return ResponseEntity.ok(userListOrderService.getListItemOrder(getCurrentUserId(), listId, cursor, size));
    }

    @PatchMapping("/{listId}/items/order")
    public ResponseEntity<UserListOrderRevisionDTO> reorderListItems(
            @PathVariable UUID listId,
            @Valid @RequestBody UserListOrderPatchDTO patch) {
        return ResponseEntity.ok(userListOrderService.reorderListItems(getCurrentUserId(), listId, patch));
    }

    @PostMapping("/{listId}/items")
    public ResponseEntity<UserListItemResponseDTO> addItem(
            @PathVariable UUID listId,
            @Valid @RequestBody UserListItemCreationDTO userListItemCreationDTO
    ) {
        UserListItemResponseDTO created = userListItemService.addItem(getCurrentUserId(), listId, userListItemCreationDTO);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping("/{listId}/items/bulk")
    public ResponseEntity<List<UserListItemResponseDTO>> addItems(
            @PathVariable UUID listId,
            @Valid @RequestBody UserListItemBulkCreationDTO userListItemBulkCreationDTO
    ) {
        List<UserListItemResponseDTO> created = userListItemService.addItems(getCurrentUserId(), listId, userListItemBulkCreationDTO);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PatchMapping("/{listId}/items/{itemId}")
    public ResponseEntity<UserListItemResponseDTO> updateItem(
            @PathVariable UUID listId,
            @PathVariable UUID itemId,
            @Valid @RequestBody UserListItemPatchDTO userListItemPatchDTO
    ) {
        UserListItemResponseDTO updated = userListItemService.updateItem(getCurrentUserId(), listId, itemId, userListItemPatchDTO);
        return ResponseEntity.ok(updated);
    }

    @DeleteMapping("/{listId}/items/{itemId}")
    public ResponseEntity<Void> removeItem(@PathVariable UUID listId, @PathVariable UUID itemId) {
        userListItemService.removeItem(getCurrentUserId(), listId, itemId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{listId}/items/by-content/{contentId}")
    public ResponseEntity<Void> removeByContent(@PathVariable UUID listId, @PathVariable UUID contentId) {
        userListItemService.removeByContent(getCurrentUserId(), listId, contentId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{listId}/items/bulk")
    public ResponseEntity<Void> removeItems(
            @PathVariable UUID listId, @Valid @RequestBody UserListItemBulkDeleteDTO request) {
        userListItemService.removeItems(getCurrentUserId(), listId, request.itemIds());
        return ResponseEntity.noContent().build();
    }

    private UUID getCurrentUserId() {
        return (UUID) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }
}
