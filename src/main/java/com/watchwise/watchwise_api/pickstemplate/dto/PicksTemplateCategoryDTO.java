package com.watchwise.watchwise_api.pickstemplate.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.watchwise.watchwise_api.common.dto.PageResponseDTO;
import com.watchwise.watchwise_api.pick.dto.PickOptionViewDTO;
import com.watchwise.watchwise_api.pickstemplate.entity.PickAllowedType;
import com.watchwise.watchwise_api.pickstemplate.entity.PickCategoryGroup;
import com.watchwise.watchwise_api.pickstemplate.entity.PickCategoryOptionMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public record PicksTemplateCategoryDTO(UUID id, String name, String description, PickCategoryGroup group,
                                        Integer displayOrder, PickAllowedType allowedType,
                                        PickCategoryOptionMode optionMode, LocalDateTime createdAt,
                                        LocalDateTime updatedAt, List<PicksTemplateOptionDTO> options,
                                        @JsonInclude(JsonInclude.Include.NON_NULL) PageResponseDTO<PickOptionViewDTO> optionsPage) {
    public PicksTemplateCategoryDTO(UUID id, String name, String description, PickCategoryGroup group,
            Integer displayOrder, PickAllowedType allowedType, PickCategoryOptionMode optionMode, LocalDateTime createdAt,
            LocalDateTime updatedAt, List<PicksTemplateOptionDTO> options) {
        this(id, name, description, group, displayOrder, allowedType, optionMode, createdAt, updatedAt, options, null);
    }

    public PicksTemplateCategoryDTO withOptionsPage(PageResponseDTO<PickOptionViewDTO> page) {
        return new PicksTemplateCategoryDTO(id, name, description, group, displayOrder, allowedType, optionMode,
                createdAt, updatedAt, options, page);
    }
}
