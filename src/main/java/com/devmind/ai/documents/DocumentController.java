package com.devmind.ai.documents;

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
@RequestMapping("/api/v1/documents")
@Validated
public class DocumentController {
    private final DocumentService documentService;

    public DocumentController(DocumentService documentService) {
        this.documentService = documentService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<DocumentResponse> upload(@AuthenticationPrincipal UserPrincipal principal,
                                                    @RequestPart("file") MultipartFile file) {
        DocumentResponse response = documentService.upload(principal.id(), file);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }

    @GetMapping
    public PageResponse<DocumentResponse> list(@AuthenticationPrincipal UserPrincipal principal,
                                               @RequestParam(defaultValue = "0") @Min(0) int page,
                                               @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        PageRequest pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        return documentService.list(principal.id(), pageable);
    }

    @GetMapping("/{documentId}")
    public DocumentResponse get(@AuthenticationPrincipal UserPrincipal principal,
                                @PathVariable UUID documentId) {
        return documentService.get(principal.id(), documentId);
    }

    @DeleteMapping("/{documentId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal UserPrincipal principal,
                                      @PathVariable UUID documentId) {
        documentService.delete(principal.id(), documentId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{documentId}/retry")
    public ResponseEntity<DocumentResponse> retry(@AuthenticationPrincipal UserPrincipal principal,
                                                  @PathVariable UUID documentId) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(documentService.retry(principal.id(), documentId));
    }
}
