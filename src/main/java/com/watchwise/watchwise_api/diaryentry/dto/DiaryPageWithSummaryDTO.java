package com.watchwise.watchwise_api.diaryentry.dto;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.watchwise.watchwise_api.summary.dto.DiaryReviewsSummaryResponseDTO;

public record DiaryPageWithSummaryDTO(@JsonUnwrapped Object page, DiaryReviewsSummaryResponseDTO summary) {
}
