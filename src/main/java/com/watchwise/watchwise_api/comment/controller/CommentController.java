package com.watchwise.watchwise_api.comment.controller;

import com.watchwise.watchwise_api.comment.dto.CommentCreationDTO;
import com.watchwise.watchwise_api.comment.dto.CommentResponseDTO;
import com.watchwise.watchwise_api.comment.dto.CommentUpdateDTO;
import com.watchwise.watchwise_api.comment.service.CommentService;
import com.watchwise.watchwise_api.common.dto.PageResponseDTO;
import com.watchwise.watchwise_api.common.idempotency.IdempotentPublication;
import com.watchwise.watchwise_api.common.idempotency.UserActionOperation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;
import java.util.List;
import java.util.function.Supplier;

@RestController
@RequiredArgsConstructor
public class CommentController {

    private final CommentService commentService;
    private final IdempotentPublication publication;

    @GetMapping("/contents/{contentId}/comments")
    public ResponseEntity<PageResponseDTO<CommentResponseDTO>> getCommentsForContent(
            @PathVariable UUID contentId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        Page<CommentResponseDTO> comments = commentService.getCommentsForContent(getCurrentUserId(), contentId, page, size);
        return ResponseEntity.ok(PageResponseDTO.of(comments));
    }

    @PostMapping("/contents/{contentId}/comments")
    public ResponseEntity<CommentResponseDTO> createCommentOnContent(
            @PathVariable UUID contentId, @Valid @RequestBody CommentCreationDTO request,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        UUID actor = getCurrentUserId();
        return publishComment(actor, "CONTENT", contentId, request, key,
                () -> commentService.createCommentOnContent(actor, contentId, request));
    }

    public ResponseEntity<CommentResponseDTO> createCommentOnContent(UUID contentId, CommentCreationDTO request) {
        return createCommentOnContent(contentId, request, null);
    }

    @GetMapping("/lists/{listId}/comments")
    public ResponseEntity<PageResponseDTO<CommentResponseDTO>> getCommentsForList(
            @PathVariable UUID listId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        Page<CommentResponseDTO> comments = commentService.getCommentsForList(getCurrentUserId(), listId, page, size);
        return ResponseEntity.ok(PageResponseDTO.of(comments));
    }

    @PostMapping("/lists/{listId}/comments")
    public ResponseEntity<CommentResponseDTO> createCommentOnList(
            @PathVariable UUID listId, @Valid @RequestBody CommentCreationDTO request,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        UUID actor = getCurrentUserId();
        return publishComment(actor, "LIST", listId, request, key,
                () -> commentService.createCommentOnList(actor, listId, request));
    }

    public ResponseEntity<CommentResponseDTO> createCommentOnList(UUID listId, CommentCreationDTO request) {
        return createCommentOnList(listId, request, null);
    }

    @GetMapping("/diary/{diaryEntryId}/comments")
    public ResponseEntity<PageResponseDTO<CommentResponseDTO>> getCommentsForDiaryEntry(
            @PathVariable UUID diaryEntryId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        Page<CommentResponseDTO> comments = commentService.getCommentsForDiaryEntry(getCurrentUserId(), diaryEntryId, page, size);
        return ResponseEntity.ok(PageResponseDTO.of(comments));
    }

    @PostMapping("/diary/{diaryEntryId}/comments")
    public ResponseEntity<CommentResponseDTO> createCommentOnDiaryEntry(
            @PathVariable UUID diaryEntryId, @Valid @RequestBody CommentCreationDTO request,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        UUID actor = getCurrentUserId();
        return publishComment(actor, "DIARY", diaryEntryId, request, key,
                () -> commentService.createCommentOnDiaryEntry(actor, diaryEntryId, request));
    }

    public ResponseEntity<CommentResponseDTO> createCommentOnDiaryEntry(UUID diaryEntryId, CommentCreationDTO request) {
        return createCommentOnDiaryEntry(diaryEntryId, request, null);
    }

    @GetMapping("/dropped/{droppedEntryId}/comments")
    public ResponseEntity<PageResponseDTO<CommentResponseDTO>> getCommentsForDroppedEntry(
            @PathVariable UUID droppedEntryId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        Page<CommentResponseDTO> comments = commentService.getCommentsForDroppedEntry(
                getCurrentUserId(), droppedEntryId, page, size);
        return ResponseEntity.ok(PageResponseDTO.of(comments));
    }

    @PostMapping("/dropped/{droppedEntryId}/comments")
    public ResponseEntity<CommentResponseDTO> createCommentOnDroppedEntry(
            @PathVariable UUID droppedEntryId,
            @Valid @RequestBody CommentCreationDTO commentCreationDTO
    ) {
        CommentResponseDTO created = commentService.createCommentOnDroppedEntry(
                getCurrentUserId(), droppedEntryId, commentCreationDTO);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/picks/{pickId}/comments")
    public ResponseEntity<PageResponseDTO<CommentResponseDTO>> getCommentsForPick(
            @PathVariable UUID pickId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ResponseEntity.ok(PageResponseDTO.of(commentService.getCommentsForPick(getCurrentUserId(), pickId, page, size)));
    }

    @PostMapping("/picks/{pickId}/comments")
    public ResponseEntity<CommentResponseDTO> createCommentOnPick(
            @PathVariable UUID pickId, @Valid @RequestBody CommentCreationDTO request,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        UUID actor = getCurrentUserId();
        return publishComment(actor, "PICK", pickId, request, key,
                () -> commentService.createCommentOnPick(actor, pickId, request));
    }

    public ResponseEntity<CommentResponseDTO> createCommentOnPick(UUID pickId, CommentCreationDTO request) {
        return createCommentOnPick(pickId, request, null);
    }

    @GetMapping("/picks-templates/{templateId}/comments")
    public ResponseEntity<PageResponseDTO<CommentResponseDTO>> getCommentsForPicksTemplate(
            @PathVariable UUID templateId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ResponseEntity.ok(PageResponseDTO.of(commentService.getCommentsForPicksTemplate(getCurrentUserId(), templateId, page, size)));
    }

    @PostMapping("/picks-templates/{templateId}/comments")
    public ResponseEntity<CommentResponseDTO> createCommentOnPicksTemplate(
            @PathVariable UUID templateId, @Valid @RequestBody CommentCreationDTO request,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        UUID actor = getCurrentUserId();
        return publishComment(actor, "TEMPLATE", templateId, request, key,
                () -> commentService.createCommentOnPicksTemplate(actor, templateId, request));
    }

    public ResponseEntity<CommentResponseDTO> createCommentOnPicksTemplate(UUID templateId, CommentCreationDTO request) {
        return createCommentOnPicksTemplate(templateId, request, null);
    }

    @DeleteMapping("/comments/{commentId}")
    public ResponseEntity<Void> deleteComment(@PathVariable UUID commentId) {
        commentService.deleteComment(getCurrentUserId(), commentId);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/comments/{commentId}")
    public ResponseEntity<CommentResponseDTO> updateComment(
            @PathVariable UUID commentId,
            @Valid @RequestBody CommentUpdateDTO commentUpdateDTO) {
        return ResponseEntity.ok(commentService.updateComment(getCurrentUserId(), commentId, commentUpdateDTO));
    }

    private ResponseEntity<CommentResponseDTO> publishComment(UUID actor, String type, UUID targetId,
            CommentCreationDTO request, String key, Supplier<CommentResponseDTO> create) {
        CommentResponseDTO response = key == null ? create.get()
                : publication.publishWithReplayCheck(actor, UserActionOperation.COMMENT_CREATION, key,
                        List.of(type, targetId, request), CommentResponseDTO.class, create, CommentResponseDTO::id,
                        result -> commentService.assertCommentCreationReplayAllowed(actor, result.id()));
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    private UUID getCurrentUserId() {
        return (UUID) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }
}
