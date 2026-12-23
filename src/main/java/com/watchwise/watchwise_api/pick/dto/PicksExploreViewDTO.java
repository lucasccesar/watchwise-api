package com.watchwise.watchwise_api.pick.dto;

import com.watchwise.watchwise_api.common.dto.PageResponseDTO;
import com.watchwise.watchwise_api.pickstemplate.dto.PicksTemplatePreviewDTO;

public record PicksExploreViewDTO(
        PageResponseDTO<PicksTemplatePreviewDTO> popularWeek,
        PageResponseDTO<PicksTemplatePreviewDTO> mostPicked,
        PageResponseDTO<PicksTemplatePreviewDTO> recent,
        PicksTotalsDTO myTotals) {
}
