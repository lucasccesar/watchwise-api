package com.watchwise.watchwise_api.diaryentry.dto;

import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntrySort;

import java.time.LocalDate;

public record DiaryReviewFilter(
        ContentType type,
        LocalDate dateFrom,
        LocalDate dateTo,
        Integer scoreFrom,
        Integer scoreTo,
        boolean theaterOnly,
        DiaryEntrySort sortBy
) {
    public boolean isEmpty() {
        return type == null && dateFrom == null && dateTo == null
                && scoreFrom == null && scoreTo == null && !theaterOnly && sortBy == null;
    }
}
