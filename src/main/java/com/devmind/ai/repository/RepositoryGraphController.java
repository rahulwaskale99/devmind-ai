package com.devmind.ai.repository;

import com.devmind.ai.auth.UserPrincipal;
import com.devmind.ai.common.PageResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/repositories/{repositoryId}/graph")
@Validated
public class RepositoryGraphController {
    private final GraphQueryService graphQueryService;

    public RepositoryGraphController(GraphQueryService graphQueryService) {
        this.graphQueryService = graphQueryService;
    }

    @GetMapping("/summary")
    public GraphSummaryResponse summary(@AuthenticationPrincipal UserPrincipal principal,
                                        @PathVariable UUID repositoryId) {
        return graphQueryService.summary(principal.id(), repositoryId);
    }

    @GetMapping("/nodes")
    public PageResponse<CodeNodeSummary> search(@AuthenticationPrincipal UserPrincipal principal,
                                                @PathVariable UUID repositoryId,
                                                @RequestParam(required = false) String kind,
                                                @RequestParam(required = false) String q,
                                                @RequestParam(defaultValue = "0") @Min(0) int page,
                                                @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return graphQueryService.search(principal.id(), repositoryId, kind, q, page, size);
    }

    @GetMapping("/nodes/{nodeId}")
    public CodeNodeDetail node(@AuthenticationPrincipal UserPrincipal principal,
                               @PathVariable UUID repositoryId,
                               @PathVariable UUID nodeId) {
        return graphQueryService.node(principal.id(), repositoryId, nodeId);
    }

    @GetMapping("/nodes/{nodeId}/dependencies")
    public List<GraphEdgeView> dependencies(@AuthenticationPrincipal UserPrincipal principal,
                                            @PathVariable UUID repositoryId,
                                            @PathVariable UUID nodeId) {
        return graphQueryService.dependencies(principal.id(), repositoryId, nodeId);
    }

    @GetMapping("/nodes/{nodeId}/callers")
    public TraversalResult callers(@AuthenticationPrincipal UserPrincipal principal,
                                   @PathVariable UUID repositoryId,
                                   @PathVariable UUID nodeId,
                                   @RequestParam(required = false) Integer depth) {
        return graphQueryService.callers(principal.id(), repositoryId, nodeId, depth);
    }

    @GetMapping("/nodes/{nodeId}/impact")
    public TraversalResult impact(@AuthenticationPrincipal UserPrincipal principal,
                                  @PathVariable UUID repositoryId,
                                  @PathVariable UUID nodeId,
                                  @RequestParam(required = false) Integer depth) {
        return graphQueryService.impact(principal.id(), repositoryId, nodeId, depth);
    }

    @GetMapping("/nodes/{nodeId}/affected-tests")
    public AffectedTestsResponse affectedTests(@AuthenticationPrincipal UserPrincipal principal,
                                               @PathVariable UUID repositoryId,
                                               @PathVariable UUID nodeId,
                                               @RequestParam(required = false) Integer depth) {
        return graphQueryService.affectedTests(principal.id(), repositoryId, nodeId, depth);
    }

    @GetMapping("/api-flows/{nodeId}")
    public TraversalResult requestFlow(@AuthenticationPrincipal UserPrincipal principal,
                                       @PathVariable UUID repositoryId,
                                       @PathVariable UUID nodeId,
                                       @RequestParam(required = false) Integer depth) {
        return graphQueryService.requestFlow(principal.id(), repositoryId, nodeId, depth);
    }

    @GetMapping("/architecture")
    public ArchitectureViewResponse architecture(@AuthenticationPrincipal UserPrincipal principal,
                                                 @PathVariable UUID repositoryId,
                                                 @RequestParam(defaultValue = "TYPE") String groupBy) {
        return graphQueryService.architecture(principal.id(), repositoryId, groupBy);
    }

    @GetMapping("/cycles")
    public DependencyCyclesResponse cycles(@AuthenticationPrincipal UserPrincipal principal,
                                           @PathVariable UUID repositoryId) {
        return graphQueryService.cycles(principal.id(), repositoryId);
    }

    @GetMapping("/nodes/{nodeId}/paths")
    public DependencyPathsResponse paths(@AuthenticationPrincipal UserPrincipal principal,
                                         @PathVariable UUID repositoryId,
                                         @PathVariable UUID nodeId,
                                         @RequestParam UUID targetNodeId,
                                         @RequestParam(required = false) Integer maxLength) {
        return graphQueryService.paths(principal.id(), repositoryId, nodeId, targetNodeId, maxLength);
    }
}
