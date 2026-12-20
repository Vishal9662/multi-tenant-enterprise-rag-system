package com.vhgintelligence.rag.controller;

import com.vhgintelligence.rag.dto.DocumentDetailsResponse;
import com.vhgintelligence.rag.dto.IngestionResponse;
import com.vhgintelligence.rag.service.DocumentService;
import com.vhgintelligence.rag.tenant.TenantContext;
import com.vhgintelligence.rag.tenant.TenantId;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1")
public class IngestionController {

    private static final Logger log = LoggerFactory.getLogger(IngestionController.class);

    private final DocumentService documentService;

    public IngestionController(DocumentService documentService) {
        this.documentService = documentService;
    }

    @PostMapping(value = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<IngestionResponse> ingest(@RequestParam("file") MultipartFile file,
                                                    @RequestParam("audienceRoles") List<String> audienceRoles,
                                                    @AuthenticationPrincipal Jwt jwt) {
        TenantId tenantId = TenantContext.require();
        log.info("Document upload received: tenantId={} sizeBytes={} audienceRoleCount={}", tenantId, file.getSize(), audienceRoles == null ? 0 : audienceRoles.size());
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(documentService.upload(tenantId, iss(jwt), jwt.getSubject(), jwt.getClaimAsStringList("tenant_roles"), actor(jwt), file, audienceRoles));
    }

    @GetMapping("/documents")
    public List<DocumentDetailsResponse> listDocuments(@AuthenticationPrincipal Jwt jwt) {
        TenantId tenantId = TenantContext.require();
        log.info("Document list requested: tenantId={}", tenantId);
        return documentService.listDocuments(tenantId, iss(jwt), jwt.getSubject(), jwt.getClaimAsStringList("tenant_roles"));
    }

    @GetMapping("/documents/{documentId}")
    public DocumentDetailsResponse getDocument(@PathVariable UUID documentId,
                                                                            @AuthenticationPrincipal Jwt jwt) {
        TenantId tenantId = TenantContext.require();
        log.info("Document details requested: tenantId={} documentId={}", tenantId, documentId);
        return documentService.get(tenantId, iss(jwt), jwt.getSubject(), jwt.getClaimAsStringList("tenant_roles"), documentId);
    }

    @DeleteMapping("/documents/{documentId}")
    public IngestionResponse deleteDocument(@PathVariable UUID documentId, @AuthenticationPrincipal Jwt jwt) {
        TenantId tenantId = TenantContext.require();
        log.info("Document deletion requested: tenantId={} documentId={}", tenantId, documentId);
        return documentService.delete(tenantId, iss(jwt), jwt.getSubject(), jwt.getClaimAsStringList("tenant_roles"), documentId);
    }

    private static String iss(Jwt jwt) {
        Object iss = jwt.getClaims().get("iss");
        return iss == null ? "" : iss.toString();
    }

    private static String actor(Jwt jwt) {
        return jwt.getSubject() == null ? "unknown" : jwt.getSubject();
    }
}
