package com.devmind.ai.replay;

import com.devmind.ai.auth.UserPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/repositories/{repositoryId}/replay")
public class ReplayController {
    private final ReplayService replayService;

    public ReplayController(ReplayService replayService) {
        this.replayService = replayService;
    }

    @PostMapping("/versions")
    public ResponseEntity<ReplayDtos.VersionResponse> createVersion(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID repositoryId,
            @Valid @RequestBody ReplayDtos.CreateVersion request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(replayService.createVersion(principal.id(), repositoryId, request));
    }

    @GetMapping("/versions")
    public List<ReplayDtos.VersionResponse> versions(@AuthenticationPrincipal UserPrincipal principal,
                                                     @PathVariable UUID repositoryId) {
        return replayService.listVersions(principal.id(), repositoryId);
    }

    @PostMapping(path = "/versions/{versionId}/source", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ReplayDtos.VersionSourceResponse> attachSource(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID repositoryId,
            @PathVariable UUID versionId,
            @RequestParam("file") MultipartFile file) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(replayService.attachSource(principal.id(), repositoryId, versionId, file));
    }

    @GetMapping("/versions/{versionId}/source")
    public ReplayDtos.VersionSourceResponse versionSource(@AuthenticationPrincipal UserPrincipal principal,
                                                          @PathVariable UUID repositoryId,
                                                          @PathVariable UUID versionId) {
        return replayService.versionSource(principal.id(), repositoryId, versionId);
    }

    @PostMapping("/plans")
    public ResponseEntity<ReplayDtos.PlanResponse> createPlan(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID repositoryId,
            @Valid @RequestBody ReplayDtos.CreatePlan request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(replayService.createPlan(principal.id(), repositoryId, request));
    }

    @GetMapping("/plans")
    public List<ReplayDtos.PlanResponse> plans(@AuthenticationPrincipal UserPrincipal principal,
                                               @PathVariable UUID repositoryId) {
        return replayService.listPlans(principal.id(), repositoryId);
    }

    @GetMapping("/plans/{planId}")
    public ReplayDtos.PlanDetail plan(@AuthenticationPrincipal UserPrincipal principal,
                                      @PathVariable UUID repositoryId,
                                      @PathVariable UUID planId) {
        return replayService.planDetail(principal.id(), repositoryId, planId);
    }

    @GetMapping("/plans/{planId}/report")
    public ReplayDtos.ChangeReplayReport report(@AuthenticationPrincipal UserPrincipal principal,
                                                @PathVariable UUID repositoryId,
                                                @PathVariable UUID planId) {
        return replayService.report(principal.id(), repositoryId, planId);
    }

    @PostMapping("/plans/{planId}/scenarios/{scenarioId}/candidate")
    public ReplayDtos.PlanScenario recordCandidate(
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID repositoryId,
            @PathVariable UUID planId,
            @PathVariable UUID scenarioId,
            @Valid @RequestBody ReplayDtos.RecordCandidate request) {
        return replayService.recordCandidate(principal.id(), repositoryId, planId, scenarioId, request);
    }
}
