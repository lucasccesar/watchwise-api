package com.watchwise.watchwise_api.pick.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.watchwise.watchwise_api.comment.dto.CommentResponseDTO;
import com.watchwise.watchwise_api.common.dto.PageResponseDTO;
import com.watchwise.watchwise_api.pickstemplate.dto.PicksTemplateResponseDTO;

public record PicksTemplateScreenViewDTO(
        @JsonUnwrapped PicksTemplateResponseDTO template,
        @JsonInclude(JsonInclude.Include.NON_NULL) PageResponseDTO<PickTemplatePickViewDTO> myPicks,
        @JsonInclude(JsonInclude.Include.NON_NULL) PageResponseDTO<PickTemplatePickViewDTO> communityPicks,
        @JsonInclude(JsonInclude.Include.NON_NULL) PageResponseDTO<CommentResponseDTO> comments) {

    public enum Include {
        all,
        options
    }
}
