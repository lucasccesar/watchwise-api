package com.watchwise.watchwise_api.pick.controller;

import com.watchwise.watchwise_api.common.dto.PageResponseDTO;
import com.watchwise.watchwise_api.pick.dto.PickSort;
import com.watchwise.watchwise_api.pick.dto.PickViewCardDTO;
import com.watchwise.watchwise_api.pick.dto.PicksExploreViewDTO;
import com.watchwise.watchwise_api.pick.dto.PicksTemplateScreenViewDTO;
import com.watchwise.watchwise_api.pick.service.PickService;
import com.watchwise.watchwise_api.pick.service.PicksViewService;
import com.watchwise.watchwise_api.pickstemplate.entity.PickOrigin;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class PicksViewController {

    private final PicksViewService views;
    private final PickService picks;

    @GetMapping("/picks/explore/view")
    public PicksExploreViewDTO explore(@AuthenticationPrincipal UUID viewerId,
            @RequestParam(required = false) PickOrigin origin, @RequestParam(required = false) String name) {
        return views.explore(viewerId, origin, name);
    }

    @GetMapping("/picks-templates/{templateId}/view")
    public PicksTemplateScreenViewDTO template(@AuthenticationPrincipal UUID viewerId, @PathVariable UUID templateId,
            @RequestParam(defaultValue = "all") PicksTemplateScreenViewDTO.Include include,
            @RequestParam(defaultValue = "RECENT") PickSort communitySort) {
        return views.template(viewerId, templateId, include, communitySort);
    }

    @GetMapping("/users/{userId}/picks/view")
    public PageResponseDTO<PickViewCardDTO> userPicks(@AuthenticationPrincipal UUID viewerId,
            @PathVariable UUID userId, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return PageResponseDTO.of(picks.getUserPicksView(viewerId, userId, page, size));
    }
}
