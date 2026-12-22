package com.watchwise.watchwise_api.pickstemplate.service.impl;

import com.watchwise.watchwise_api.pickstemplate.dto.PicksTemplateCategoryDTO;
import com.watchwise.watchwise_api.pickstemplate.dto.PicksTemplateOptionDTO;
import com.watchwise.watchwise_api.pickstemplate.dto.PicksTemplatePreviewDTO;
import com.watchwise.watchwise_api.pickstemplate.dto.PicksTemplateResponseDTO;
import com.watchwise.watchwise_api.pickstemplate.entity.PicksTemplate;
import com.watchwise.watchwise_api.pickstemplate.entity.PicksTemplateCategory;
import com.watchwise.watchwise_api.pickstemplate.entity.PicksTemplateOption;
import com.watchwise.watchwise_api.pickstemplate.mapper.PicksTemplateOptionMapper;
import com.watchwise.watchwise_api.pickstemplate.repository.PicksTemplateCategoryRepository;
import com.watchwise.watchwise_api.pickstemplate.repository.PicksTemplateOptionRepository;
import com.watchwise.watchwise_api.user.mapper.UserMapper;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class PicksTemplateResponseAssembler {
    private final PicksTemplateCategoryRepository categories;
    private final PicksTemplateOptionRepository options;
    private final PicksTemplateOptionMapper optionMapper;
    private final UserMapper userMapper;
    private final PicksTemplatePreviewAssembler previewAssembler;

    public PicksTemplateResponseAssembler(PicksTemplateCategoryRepository categories,
                                          PicksTemplateOptionRepository options,
                                          PicksTemplateOptionMapper optionMapper,
                                          UserMapper userMapper,
                                          PicksTemplatePreviewAssembler previewAssembler) {
        this.categories = categories;
        this.options = options;
        this.optionMapper = optionMapper;
        this.userMapper = userMapper;
        this.previewAssembler = previewAssembler;
    }

    public PicksTemplateResponseDTO toResponse(PicksTemplate template, UUID viewerId) {
        List<PicksTemplateCategory> templateCategories = categories
                .findByPicksTemplateIdOrderByGroupAscDisplayOrderAsc(template.getId());
        Map<UUID, List<PicksTemplateOption>> optionsByCategory = templateCategories.isEmpty() ? Map.of()
                : options.findByCategoryIdIn(templateCategories.stream().map(PicksTemplateCategory::getId).toList())
                        .stream().collect(Collectors.groupingBy(option -> option.getCategory().getId()));
        List<PicksTemplateCategoryDTO> categoryDtos = templateCategories.stream()
                .map(category -> toCategoryDto(category, optionsByCategory.getOrDefault(category.getId(), List.of())))
                .toList();
        PicksTemplatePreviewDTO preview = Objects.requireNonNull(previewAssembler.assembleOne(template, viewerId),
                "Persisted template must have a preview");
        return new PicksTemplateResponseDTO(template.getId(),
                template.getCreator() == null ? null : userMapper.userToUserPreviewDto(template.getCreator()),
                template.getOrigin(), template.getName(), template.getDescription(), template.getCoverImage(),
                template.getInstructions(), template.getEligibilityStartDate(), template.getEligibilityEndDate(),
                template.getCreatedAt(), template.getUpdatedAt(), categoryDtos, preview.picksCount(),
                preview.categoriesCount(), preview.categoryNames(), preview.likesCount(), preview.commentsCount(),
                preview.isLikedByViewer(), preview.myPicksCount(), preview.latestMyPickId());
    }

    private PicksTemplateCategoryDTO toCategoryDto(PicksTemplateCategory category, List<PicksTemplateOption> categoryOptions) {
        List<PicksTemplateOptionDTO> optionDtos = categoryOptions.stream()
                .sorted(Comparator.comparing(PicksTemplateOption::getDisplayOrder)
                        .thenComparing(option -> option.getId().toString()))
                .map(option -> new PicksTemplateOptionDTO(option.getId(),
                        optionMapper.picksTemplateOptionToSearchDto(option), option.getCreatedAt())).toList();
        return new PicksTemplateCategoryDTO(category.getId(), category.getName(), category.getDescription(),
                category.getGroup(), category.getDisplayOrder(), category.getAllowedType(), category.getOptionMode(),
                category.getCreatedAt(), category.getUpdatedAt(), optionDtos);
    }
}
