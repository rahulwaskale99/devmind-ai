package com.devmind.ai.execution;

import com.devmind.ai.auth.UserPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/repositories/{repositoryId}/replay/plans/{planId}/runs")
public class ExecutionController {
    private final ExecutionService executionService;

    public ExecutionController(ExecutionService executionService) {
        this.executionService = executionService;
    }

    @PostMapping
    public ResponseEntity<ExecutionDtos.RunSummary> start(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID repositoryId,
            @PathVariable UUID planId,
            @Valid @RequestBody ExecutionDtos.StartRun request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(executionService.start(principal.id(), repositoryId, planId, request));
    }

    @GetMapping
    public List<ExecutionDtos.RunSummary> runs(@AuthenticationPrincipal UserPrincipal principal,
                                               @PathVariable UUID repositoryId,
                                               @PathVariable UUID planId) {
        return executionService.list(principal.id(), repositoryId, planId);
    }

    @GetMapping("/{runId}")
    public ExecutionDtos.RunDetail run(@AuthenticationPrincipal UserPrincipal principal,
                                       @PathVariable UUID repositoryId,
                                       @PathVariable UUID planId,
                                       @PathVariable UUID runId) {
        return executionService.detail(principal.id(), repositoryId, planId, runId);
    }

    @GetMapping("/{runId}/certificate")
    public ExecutionDtos.Certificate certificate(@AuthenticationPrincipal UserPrincipal principal,
                                                 @PathVariable UUID repositoryId,
                                                 @PathVariable UUID planId,
                                                 @PathVariable UUID runId) {
        return executionService.certificate(principal.id(), repositoryId, planId, runId);
    }
}
