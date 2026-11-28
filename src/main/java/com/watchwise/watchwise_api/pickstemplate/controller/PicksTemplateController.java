package com.watchwise.watchwise_api.pickstemplate.controller;

import com.watchwise.watchwise_api.common.dto.PageResponseDTO;
import com.watchwise.watchwise_api.common.idempotency.IdempotentPublication;
import com.watchwise.watchwise_api.common.idempotency.UserActionOperation;
import com.watchwise.watchwise_api.pickstemplate.dto.PicksTemplateCreationDTO;
import com.watchwise.watchwise_api.pickstemplate.dto.PicksTemplatePatchDTO;
import com.watchwise.watchwise_api.pickstemplate.dto.PicksTemplatePreviewDTO;
import com.watchwise.watchwise_api.pickstemplate.dto.PicksTemplateResponseDTO;
import com.watchwise.watchwise_api.pickstemplate.dto.PicksTemplateSort;
import com.watchwise.watchwise_api.pickstemplate.entity.PickOrigin;
import com.watchwise.watchwise_api.pickstemplate.service.PicksTemplateService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class PicksTemplateController {
    private final PicksTemplateService picksTemplateService;
    private final IdempotentPublication publication;

    @PostMapping("/picks-templates")
    public ResponseEntity<PicksTemplateResponseDTO> createTemplate(@Valid @RequestBody PicksTemplateCreationDTO dto,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        UUID actor = currentUserId();
        PicksTemplateResponseDTO created = key == null ? picksTemplateService.createTemplate(actor, dto)
                : publication.publish(actor, UserActionOperation.PICKS_TEMPLATE_PUBLICATION, key, dto,
                PicksTemplateResponseDTO.class, () -> picksTemplateService.createTemplate(actor, dto),
                PicksTemplateResponseDTO::id);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/picks-templates")
    public ResponseEntity<PageResponseDTO<PicksTemplatePreviewDTO>> listTemplates(
            @RequestParam(required = false) PickOrigin origin, @RequestParam(required = false) String name,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            @RequestParam(required = false) PicksTemplateSort sort) {
        Page<PicksTemplatePreviewDTO> templates = picksTemplateService.listTemplates(currentUserId(), origin, name, page, size, sort);
        return ResponseEntity.ok(PageResponseDTO.of(templates));
    }

    @GetMapping("/picks-templates/{templateId}")
    public ResponseEntity<PicksTemplateResponseDTO> getTemplate(@PathVariable UUID templateId) {
        return ResponseEntity.ok(picksTemplateService.getTemplate(currentUserId(), templateId));
    }

    @PatchMapping("/picks-templates/{templateId}")
    public ResponseEntity<PicksTemplateResponseDTO> updateTemplate(@PathVariable UUID templateId,
                                                                      @Valid @RequestBody PicksTemplatePatchDTO dto) {
        return ResponseEntity.ok(picksTemplateService.updateTemplate(currentUserId(), templateId, dto));
    }

    @DeleteMapping("/picks-templates/{templateId}")
    public ResponseEntity<Void> detachOrDeleteTemplate(@PathVariable UUID templateId) {
        picksTemplateService.detachOrDeleteTemplate(currentUserId(), templateId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/users/me/picks-templates/view")
    public ResponseEntity<PageResponseDTO<PicksTemplatePreviewDTO>> getMyTemplatesView(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) PicksTemplateSort sort) {
        Page<PicksTemplatePreviewDTO> templates = picksTemplateService.getMyTemplatesView(
                currentUserId(), page, size, sort);
        return ResponseEntity.ok(PageResponseDTO.of(templates));
    }

    private UUID currentUserId() {
        return (UUID) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }
}
