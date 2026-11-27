package com.devmind.ai.behaviour;

import com.devmind.ai.auth.UserPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/repositories/{repositoryId}/scenarios")
public class ScenarioController {
    private final ScenarioService scenarioService;

    public ScenarioController(ScenarioService scenarioService) {
        this.scenarioService = scenarioService;
    }

    @PostMapping
    public ResponseEntity<ScenarioDtos.ScenarioSummary> create(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID repositoryId,
            @Valid @RequestBody ScenarioDtos.CreateScenario request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(scenarioService.create(principal.id(), repositoryId, request));
    }

    @GetMapping
    public List<ScenarioDtos.ScenarioSummary> list(@AuthenticationPrincipal UserPrincipal principal,
                                                   @PathVariable UUID repositoryId) {
        return scenarioService.list(principal.id(), repositoryId);
    }

    @GetMapping("/{scenarioId}")
    public ScenarioDtos.ScenarioDetail detail(@AuthenticationPrincipal UserPrincipal principal,
                                              @PathVariable UUID repositoryId,
                                              @PathVariable UUID scenarioId) {
        return scenarioService.detail(principal.id(), repositoryId, scenarioId);
    }

    @DeleteMapping("/{scenarioId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal UserPrincipal principal,
                                       @PathVariable UUID repositoryId,
                                       @PathVariable UUID scenarioId) {
        scenarioService.delete(principal.id(), repositoryId, scenarioId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{scenarioId}/captures")
    public ResponseEntity<ScenarioDtos.ScenarioDetail> recordCapture(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID repositoryId,
            @PathVariable UUID scenarioId,
            @Valid @RequestBody ScenarioDtos.RecordCapture request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(scenarioService.recordCapture(principal.id(), repositoryId, scenarioId, request));
    }

    @PostMapping("/{scenarioId}/tests")
    public ResponseEntity<ScenarioDtos.ScenarioDetail> recordTestEvidence(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID repositoryId,
            @PathVariable UUID scenarioId,
            @Valid @RequestBody ScenarioDtos.RecordTestEvidence request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(scenarioService.recordTestEvidence(principal.id(), repositoryId, scenarioId, request));
    }

    @PostMapping("/{scenarioId}/invariants")
    public ResponseEntity<ScenarioDtos.ScenarioDetail> createInvariant(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID repositoryId,
            @PathVariable UUID scenarioId,
            @Valid @RequestBody ScenarioDtos.CreateInvariant request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(scenarioService.createInvariant(principal.id(), repositoryId, scenarioId, request));
    }

    @PostMapping("/{scenarioId}/links")
    public ScenarioDtos.ScenarioDetail linkNode(@AuthenticationPrincipal UserPrincipal principal,
                                                @PathVariable UUID repositoryId,
                                                @PathVariable UUID scenarioId,
                                                @Valid @RequestBody ScenarioDtos.LinkNode request) {
        return scenarioService.linkNode(principal.id(), repositoryId, scenarioId, request);
    }
}
