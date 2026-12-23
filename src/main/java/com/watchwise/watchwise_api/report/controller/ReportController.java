package com.watchwise.watchwise_api.report.controller;

import com.watchwise.watchwise_api.common.idempotency.IdempotentPublication;
import com.watchwise.watchwise_api.common.idempotency.UserActionOperation;
import com.watchwise.watchwise_api.report.dto.ReportCreationDTO;
import com.watchwise.watchwise_api.report.dto.ReportSubmissionResponseDTO;
import com.watchwise.watchwise_api.report.service.ReportService;
import com.watchwise.watchwise_api.report.service.ReportTargetResolver;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class ReportController {

    private final ReportService reportService;
    private final ReportTargetResolver targets;
    private final IdempotentPublication publication;

    @PostMapping("/reports")
    public ResponseEntity<ReportSubmissionResponseDTO> create(@Valid @RequestBody ReportCreationDTO request,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        UUID actor = currentUserId();
        ReportSubmissionResponseDTO response = key == null ? reportService.create(actor, request)
                : publication.publishWithReplayCheck(actor, UserActionOperation.REPORT_SUBMISSION, key, request,
                        ReportSubmissionResponseDTO.class, () -> reportService.create(actor, request),
                        result -> request.targetId(),
                        result -> targets.resolve(actor, request.targetType(), request.targetId()));
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    public ResponseEntity<ReportSubmissionResponseDTO> create(ReportCreationDTO request) {
        return create(request, null);
    }

    private UUID currentUserId() {
        return (UUID) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }
}
