package com.watchwise.watchwise_api.pickstemplate.service.impl;

import com.watchwise.watchwise_api.pickstemplate.dto.PicksTemplateOptionDTO;
import com.watchwise.watchwise_api.pickstemplate.dto.PicksTemplatePreviewDTO;
import com.watchwise.watchwise_api.pickstemplate.entity.PickCategoryOptionMode;
import com.watchwise.watchwise_api.pickstemplate.entity.PicksTemplate;
import com.watchwise.watchwise_api.pickstemplate.entity.PicksTemplateCategory;
import com.watchwise.watchwise_api.pickstemplate.entity.PicksTemplateOption;
import com.watchwise.watchwise_api.pickstemplate.mapper.PicksTemplateOptionMapper;
import com.watchwise.watchwise_api.pickstemplate.repository.PicksTemplateCategoryRepository;
import com.watchwise.watchwise_api.pickstemplate.repository.PicksTemplateOptionRepository;
import com.watchwise.watchwise_api.user.mapper.UserMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PicksTemplateResponseAssemblerTest {

    @Test
    @DisplayName("[toResponse] Should Preserve Option Display Order - When Options Have The Same Creation Time")
    void shouldPreserveOptionDisplayOrderWhenOptionsHaveTheSameCreationTime() {
        var categories = mock(PicksTemplateCategoryRepository.class);
        var options = mock(PicksTemplateOptionRepository.class);
        var previews = mock(PicksTemplatePreviewAssembler.class);
        var assembler = new PicksTemplateResponseAssembler(categories, options, mock(PicksTemplateOptionMapper.class),
                mock(UserMapper.class), previews);
        var template = PicksTemplate.builder().id(UUID.randomUUID()).build();
        var open = PicksTemplateCategory.builder().id(UUID.randomUUID()).picksTemplate(template)
                .optionMode(PickCategoryOptionMode.OPEN).build();
        var fixed = PicksTemplateCategory.builder().id(UUID.randomUUID()).picksTemplate(template)
                .optionMode(PickCategoryOptionMode.FIXED).build();
        LocalDateTime now = LocalDateTime.of(2026, 11, 1, 12, 0);
        var first = PicksTemplateOption.builder().id(UUID.fromString("eeeeeeee-0000-0000-0000-000000000000"))
                .category(fixed).displayOrder(1).createdAt(now).build();
        var second = PicksTemplateOption.builder().id(UUID.fromString("11111111-0000-0000-0000-000000000000"))
                .category(fixed).displayOrder(2).createdAt(now).build();
        UUID viewerId = UUID.randomUUID();
        when(categories.findByPicksTemplateIdOrderByGroupAscDisplayOrderAsc(template.getId())).thenReturn(List.of(open, fixed));
        when(options.findByCategoryIdIn(List.of(open.getId(), fixed.getId()))).thenReturn(List.of(second, first));
        when(previews.assembleOne(template, viewerId)).thenReturn(mock(PicksTemplatePreviewDTO.class));

        var response = assembler.toResponse(template, viewerId);

        verify(options).findByCategoryIdIn(List.of(open.getId(), fixed.getId()));
        verify(options, never()).findByCategoryId(any());
        assertThat(response.categories()).hasSize(2);
        assertThat(response.categories().getFirst().options()).isEmpty();
        assertThat(response.categories().getLast().options()).extracting(PicksTemplateOptionDTO::id).containsExactly(first.getId(), second.getId());
    }
}
