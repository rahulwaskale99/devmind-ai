package com.devmind.ai.repository;

import com.devmind.ai.auth.UserPrincipal;
import com.devmind.ai.common.PageResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/repositories")
@Validated
public class RepositoryController {
    private final RepositoryIngestionService ingestionService;

    public RepositoryController(RepositoryIngestionService ingestionService) {
        this.ingestionService = ingestionService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<RepositoryResponse> upload(@AuthenticationPrincipal UserPrincipal principal,
                                                      @RequestPart("file") MultipartFile file) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(ingestionService.upload(principal.id(), file));
    }

    @GetMapping
    public PageResponse<RepositoryResponse> list(@AuthenticationPrincipal UserPrincipal principal,
                                                 @RequestParam(defaultValue = "0") @Min(0) int page,
                                                 @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        PageRequest pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        return ingestionService.list(principal.id(), pageable);
    }

    @GetMapping("/{repositoryId}")
    public RepositoryResponse get(@AuthenticationPrincipal UserPrincipal principal,
                                  @PathVariable UUID repositoryId) {
        return ingestionService.get(principal.id(), repositoryId);
    }

    @DeleteMapping("/{repositoryId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal UserPrincipal principal,
                                      @PathVariable UUID repositoryId) {
        ingestionService.delete(principal.id(), repositoryId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{repositoryId}/retry")
    public ResponseEntity<RepositoryResponse> retry(@AuthenticationPrincipal UserPrincipal principal,
                                                    @PathVariable UUID repositoryId) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(ingestionService.retry(principal.id(), repositoryId));
    }
}
