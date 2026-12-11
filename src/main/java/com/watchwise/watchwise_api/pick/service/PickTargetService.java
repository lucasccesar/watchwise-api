package com.watchwise.watchwise_api.pick.service;

import com.watchwise.watchwise_api.pick.dto.PickTargetDTO;
import com.watchwise.watchwise_api.pick.entity.PickSelection;
import com.watchwise.watchwise_api.pickstemplate.entity.PicksTemplate;
import com.watchwise.watchwise_api.pickstemplate.entity.PicksTemplateCategory;
import com.watchwise.watchwise_api.pickstemplate.entity.PicksTemplateOption;

import java.util.UUID;
import java.util.Collection;
import java.util.List;

public interface PickTargetService {

    PreparedPickTarget prepareForCategory(UUID viewerId, PicksTemplate template, PicksTemplateCategory category, PickTargetDTO target);

    List<CategoryTarget<PreparedPickTarget>> prepareForCategories(PicksTemplate template,
            List<CategoryTarget<PickTargetDTO>> selections);

    ResolvedPickTarget resolvePreparedForCategory(PicksTemplate template, PicksTemplateCategory category, PreparedPickTarget prepared);

    List<CategoryTarget<ResolvedPickTarget>> resolvePreparedForCategories(PicksTemplate template,
            List<CategoryTarget<PreparedPickTarget>> selections);

    PreparedTargetValidation prepareValidation(PickSelection selection);

    boolean isValidPrepared(PicksTemplate template, PicksTemplateCategory category, PickSelection selection,
            PreparedTargetValidation prepared);

    ResolvedPickTarget validateForCategory(
            UUID viewerId,
            PicksTemplate template,
            PicksTemplateCategory category,
            PickTargetDTO target);

    ResolvedPickTarget validateFixedOption(
            UUID viewerId,
            PicksTemplate template,
            PicksTemplateCategory category,
            PickTargetDTO target);

    boolean matches(PicksTemplateOption option, ResolvedPickTarget target);

    boolean isValid(
            UUID viewerId,
            PicksTemplate template,
            PicksTemplateCategory category,
            PickSelection selection);

    boolean isStructurallyValid(PicksTemplateCategory category, PickSelection selection,
            Collection<PicksTemplateOption> fixedOptions);

    record CategoryTarget<T>(PicksTemplateCategory category, T target) {
    }
}
