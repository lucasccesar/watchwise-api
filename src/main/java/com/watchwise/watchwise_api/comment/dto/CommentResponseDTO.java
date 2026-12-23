package com.watchwise.watchwise_api.comment.dto;

import com.watchwise.watchwise_api.user.dto.PublicUserDTO;
import com.watchwise.watchwise_api.user.dto.ViewerFollowStatus;

import java.time.LocalDateTime;
import java.util.UUID;

public record CommentResponseDTO(
        UUID id,
        PublicUserDTO user,
        UUID contentId,
        UUID listId,
        UUID diaryEntryId,
        UUID contentReviewId,
        UUID droppedEntryId,
        UUID pickId,
        UUID picksTemplateId,
        UUID parentCommentId,
        String text,
        Boolean containsSpoiler,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        Integer likesCount,
        Boolean likedByMe
) {
    public CommentResponseDTO withViewerFollowStatus(ViewerFollowStatus status) {
        return user == null ? this : new CommentResponseDTO(id, user.withViewerFollowStatus(status),
                contentId, listId, diaryEntryId, contentReviewId, droppedEntryId, pickId, picksTemplateId,
                parentCommentId, text, containsSpoiler, createdAt, updatedAt, likesCount, likedByMe);
    }

    public CommentResponseDTO(UUID id, PublicUserDTO user, UUID contentId, UUID listId, UUID diaryEntryId,
            UUID parentCommentId, String text, Boolean containsSpoiler, LocalDateTime createdAt,
            LocalDateTime updatedAt, Integer likesCount, Boolean likedByMe) {
        this(id, user, contentId, listId, diaryEntryId, null, null, null, null, parentCommentId, text, containsSpoiler,
                createdAt, updatedAt, likesCount, likedByMe);
    }

    public CommentResponseDTO(UUID id, PublicUserDTO user, UUID contentId, UUID listId, UUID diaryEntryId,
            UUID droppedEntryId, UUID pickId, UUID picksTemplateId, UUID parentCommentId, String text,
            Boolean containsSpoiler, LocalDateTime createdAt, LocalDateTime updatedAt, Integer likesCount,
            Boolean likedByMe) {
        this(id, user, contentId, listId, diaryEntryId, null, droppedEntryId, pickId, picksTemplateId,
                parentCommentId, text, containsSpoiler,
                createdAt, updatedAt, likesCount, likedByMe);
    }
}
