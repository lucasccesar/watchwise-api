package com.watchwise.watchwise_api.pick.service;

import com.watchwise.watchwise_api.comment.service.CommentService;
import com.watchwise.watchwise_api.common.dto.PageResponseDTO;
import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.content.service.ContentCardContext;
import com.watchwise.watchwise_api.pick.dto.PickOptionViewDTO;
import com.watchwise.watchwise_api.pick.dto.PickSort;
import com.watchwise.watchwise_api.pick.dto.PicksExploreViewDTO;
import com.watchwise.watchwise_api.pick.dto.PicksTemplateScreenViewDTO;
import com.watchwise.watchwise_api.pick.service.impl.PickTargetPreviewAssembler;
import com.watchwise.watchwise_api.pickstemplate.dto.PicksTemplateCategoryDTO;
import com.watchwise.watchwise_api.pickstemplate.dto.PicksTemplateOptionDTO;
import com.watchwise.watchwise_api.pickstemplate.entity.PickCategoryOptionMode;
import com.watchwise.watchwise_api.pickstemplate.entity.PickOrigin;
import com.watchwise.watchwise_api.pickstemplate.service.PicksTemplateService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

@Service
@RequiredArgsConstructor
public class PicksViewService {
    private static final int OPTIONS_SIZE = 20;

    private final PicksTemplateService templates;
    private final PickService picks;
    private final CommentService comments;
    private final PickTargetPreviewAssembler targets;

    public PicksExploreViewDTO explore(UUID viewerId, PickOrigin origin, String name) {
        return templates.getExploreView(viewerId, origin, name, picks.getMyTotals(viewerId));
    }

    @Transactional(readOnly = true)
    public PicksTemplateScreenViewDTO template(UUID viewerId, UUID templateId,
            PicksTemplateScreenViewDTO.Include include, PickSort communitySort) {
        var raw = templates.getTemplate(viewerId, templateId);
        List<PicksTemplateOptionDTO> firstPageOptions = raw.categories().stream()
                .filter(category -> category.optionMode() == PickCategoryOptionMode.FIXED)
                .flatMap(category -> category.options().stream().limit(OPTIONS_SIZE))
                .toList();
        var previews = targets.assemble(firstPageOptions.stream().map(PicksTemplateOptionDTO::target).toList(),
                new ContentCardContext(TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE, null, null, null));
        var previewsByOption = IntStream.range(0, firstPageOptions.size()).boxed().collect(Collectors.toMap(
                index -> firstPageOptions.get(index).id(), previews::get));
        List<PicksTemplateCategoryDTO> categories = raw.categories().stream().map(category -> {
            if (category.optionMode() != PickCategoryOptionMode.FIXED) {
                return category;
            }
            var content = category.options().stream().limit(OPTIONS_SIZE)
                    .map(option -> new PickOptionViewDTO(option.id(), option.target(), previewsByOption.get(option.id())))
                    .toList();
            return category.withOptionsPage(PageResponseDTO.of(
                    new PageImpl<>(content, PageRequest.of(0, OPTIONS_SIZE), category.options().size())));
        }).toList();
        var template = raw.withCategories(categories);
        if (include == PicksTemplateScreenViewDTO.Include.options) {
            return new PicksTemplateScreenViewDTO(template, null, null, null);
        }
        return new PicksTemplateScreenViewDTO(template,
                PageResponseDTO.of(picks.getMyPicksView(viewerId, templateId, 1, 10)),
                PageResponseDTO.of(picks.getTemplatePicksView(viewerId, templateId, communitySort, 1, 10)),
                PageResponseDTO.of(comments.getCommentsForPicksTemplate(viewerId, templateId, 1, 20)));
    }
}
