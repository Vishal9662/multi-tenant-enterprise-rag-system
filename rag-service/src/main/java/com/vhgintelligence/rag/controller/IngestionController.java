package com.vhgintelligence.rag.controller;

import com.vhgintelligence.rag.dto.IngestionResponse;
import com.vhgintelligence.rag.tenant.TenantContext;
import com.vhgintelligence.rag.tenant.TenantId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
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

    @PostMapping(value = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public IngestionResponse ingest(@RequestParam("file") MultipartFile file) {
        TenantId tenantId = TenantContext.require();
        log.info("Document upload accepted for tenant {}: name={} size={} bytes",
                tenantId, file.getOriginalFilename(), file.getSize());
        return new IngestionResponse("Ingestion controller placeholder: " + file.getOriginalFilename());
    }

    @DeleteMapping("/documents/{documentId}")
    public IngestionResponse deleteDocument(@PathVariable String documentId) {
        TenantId tenantId = TenantContext.require();
        log.info("Document deletion requested for tenant {}: documentId={}", tenantId, documentId);
        return new IngestionResponse("Document deletion controller placeholder: " + documentId);
    }
}
