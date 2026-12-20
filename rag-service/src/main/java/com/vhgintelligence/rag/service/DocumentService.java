package com.vhgintelligence.rag.service;

import com.vhgintelligence.rag.dto.DocumentDetailsResponse;
import com.vhgintelligence.rag.dto.IngestionResponse;
import com.vhgintelligence.rag.persistence.DocumentRecord;
import com.vhgintelligence.rag.persistence.DocumentRepository;
import com.vhgintelligence.rag.persistence.DocumentStatus;
import com.vhgintelligence.rag.persistence.OutboxRepository;
import com.vhgintelligence.rag.persistence.TenantAuthorizationRepository;
import com.vhgintelligence.rag.persistence.TenantJdbcExecutor;
import com.vhgintelligence.rag.storage.DocumentObjectStore;
import com.vhgintelligence.rag.tenant.TenantId;
import com.vhgintelligence.rag.tenant.TenantRoleRecord;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import com.vhgintelligence.rag.util.Constants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Service;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);
    private static final String DEFAULT_CONTENT_TYPE = "application/octet-stream";

    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final DocumentRepository documentRepository;
    private final DocumentObjectStore objectStore;
    private final OutboxRepository outboxRepository;
    private final TenantAuthorizationService authorizationService;
    private final TenantAuthorizationRepository authorizationRepository;

    public DocumentService(TenantJdbcExecutor tenantJdbcExecutor,
                           DocumentRepository documentRepository,
                           DocumentObjectStore objectStore,
                           OutboxRepository outboxRepository,
                           TenantAuthorizationService authorizationService,
                           TenantAuthorizationRepository authorizationRepository) {
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.documentRepository = documentRepository;
        this.objectStore = objectStore;
        this.outboxRepository = outboxRepository;
        this.authorizationService = authorizationService;
        this.authorizationRepository = authorizationRepository;
    }

    public IngestionResponse upload(TenantId tenantId, String issuer, String subject, List<String> tokenTenantRoles, String actor,
                                    MultipartFile file, List<String> audienceRoles) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A non-empty file is required");
        }
        String filename = file.getOriginalFilename();
        if (filename == null || filename.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A filename is required");
        }
        List<TenantRoleRecord> grantRoles = authorizationService.resolveGrantableRoles(tenantId, issuer, subject, audienceRoles, tokenTenantRoles);

        byte[] content = readContent(file);
        String contentSha256 = sha256(content);
        UUID documentId = UUID.randomUUID();
        String objectKey = "tenants/" + tenantId + "/documents/" + documentId + "/original";
        String contentType = file.getContentType() == null || file.getContentType().isBlank()
                ? DEFAULT_CONTENT_TYPE : file.getContentType();
        DocumentRecord document = new DocumentRecord(documentId, tenantId.value(), filename,
                contentType, file.getSize(), DocumentStatus.UPLOADING, objectKey, null, contentSha256,
                null, null);

        try {
            tenantJdbcExecutor.execute(tenantId, jdbc -> {
                documentRepository.insert(jdbc, document);
                authorizationRepository.insertDocumentAudienceRoles(jdbc, tenantId.value(), documentId,
                        grantRoles.stream().map(TenantRoleRecord::id).toList(), actor);
                return null;
            });
        } catch (DataIntegrityViolationException ex) {
            DocumentRecord existing = tenantJdbcExecutor.execute(tenantId, jdbc ->
                    documentRepository.findActiveByContentHash(jdbc, tenantId.value(), contentSha256)
                            .orElse(null));
            if (existing != null) {
                log.warn("Rejected duplicate document upload: tenantId={} existingDocumentId={} existingStatus={} sizeBytes={}",
                        tenantId, existing.id(), existing.status(), file.getSize());
                throw duplicateUpload(existing);
            }
            log.warn("Duplicate upload conflict without an active matching document: tenantId={} sizeBytes={}", tenantId, file.getSize());
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A document with the same content already exists for this tenant");
        }

        boolean objectStored = false;
        try {
            objectStore.put(objectKey, new ByteArrayInputStream(content), content.length, contentType);
            objectStored = true;
            log.info("Original document stored: tenantId={} documentId={} sizeBytes={} sha256={}", tenantId, documentId, file.getSize(), contentSha256);
        } catch (RuntimeException ex) {
            if (objectStored) {
                try {
                    objectStore.delete(objectKey);
                } catch (RuntimeException cleanupFailure) {
                    ex.addSuppressed(cleanupFailure);
                    log.error("Could not clean up document object after upload stream failure: tenantId={} documentId={}", tenantId, documentId, cleanupFailure);
                }
            }
            markFailed(tenantId, documentId, Constants.OBJECT_STORAGE_FAILURE, ex);
            log.error("Document upload failed: tenantId={} documentId={} sizeBytes={}", tenantId, documentId, file.getSize(), ex);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Document storage is unavailable", ex);
        }

        try {
            tenantJdbcExecutor.execute(tenantId, jdbc -> {
                if (!documentRepository.updateStatus(jdbc, tenantId.value(), documentId,
                        DocumentStatus.STORED, null)) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found");
                }
                outboxRepository.insertDocumentStored(jdbc, tenantId.value(), documentId);
                return null;
            });
        } catch (RuntimeException databaseFailure) {
            if (objectStored) {
                try {
                    objectStore.delete(objectKey);
                } catch (RuntimeException cleanupFailure) {
                    databaseFailure.addSuppressed(cleanupFailure);
                    log.error("Orphaned document object after metadata update failure: tenantId={} documentId={}", tenantId, documentId, cleanupFailure);
                }
            }
            markFailed(tenantId, documentId, Constants.METADATA_UPDATE_FAILURE, databaseFailure);
            throw databaseFailure;
        }

        log.info("Document upload completed: tenantId={} documentId={} status={} sha256={} audienceRoleCount={}",
                tenantId, documentId, DocumentStatus.STORED, contentSha256, grantRoles.size());
        log.info("Document ingestion event queued: tenantId={} documentId={} eventType=DOCUMENT_STORED", tenantId, documentId);
        return new IngestionResponse(documentId, filename, file.getSize(), DocumentStatus.STORED.name());
    }

    public List<DocumentDetailsResponse> listDocuments(TenantId tenantId, String issuer, String subject, List<String> tokenTenantRoles) {
        List<String> roles = authorizationService.effectiveRoles(tenantId, issuer, subject, tokenTenantRoles);
        List<DocumentDetailsResponse> documents = tenantJdbcExecutor.execute(tenantId,
                jdbc -> documentRepository.findAllForUser(jdbc, tenantId.value(), roles).stream()
                        .map(this::details)
                        .toList());
        log.info("Document list returned: tenantId={} count={} roleCount={}", tenantId, documents.size(), roles.size());
        return documents;
    }

    public DocumentDetailsResponse get(TenantId tenantId, String issuer, String subject, List<String> tokenTenantRoles, UUID documentId) {
        List<String> roles = authorizationService.effectiveRoles(tenantId, issuer, subject, tokenTenantRoles);
        DocumentRecord document = tenantJdbcExecutor.execute(tenantId,
                jdbc -> documentRepository.findByIdForUser(jdbc, tenantId.value(), documentId, roles)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found")));
        log.info("Document details returned: tenantId={} documentId={} status={}", tenantId, documentId, document.status());
        return details(document);
    }

    public IngestionResponse delete(TenantId tenantId, String issuer, String subject, List<String> tokenTenantRoles, UUID documentId) {
        List<String> roles = authorizationService.effectiveRoles(tenantId, issuer, subject, tokenTenantRoles);
        DocumentRecord document = tenantJdbcExecutor.execute(tenantId,
                jdbc -> documentRepository.findByIdForUser(jdbc, tenantId.value(), documentId, roles)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found")));

        if (document.status() == DocumentStatus.DELETED) {
            return response(document);
        }
        if (document.storageKey() == null || document.storageKey().isBlank()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Document has no original object in storage");
        }

        updateStatus(tenantId, documentId, DocumentStatus.DELETE_PENDING, null);
        try {
            objectStore.delete(document.storageKey());
        } catch (RuntimeException ex) {
            log.error("Document object deletion failed: tenantId={} documentId={}", tenantId, documentId, ex);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Document deletion is pending; retry later", ex);
        }

        tenantJdbcExecutor.execute(tenantId, jdbc -> {
            documentRepository.deleteChunks(jdbc, tenantId.value(), documentId);
            if (!documentRepository.updateStatus(jdbc, tenantId.value(), documentId,
                    DocumentStatus.DELETED, null)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found");
            }
            return null;
        });

        log.info("Document deleted: tenantId={} documentId={}", tenantId, documentId);
        return new IngestionResponse(documentId, document.filename(), document.sizeBytes(), DocumentStatus.DELETED.name());
    }

    private void updateStatus(TenantId tenantId, UUID documentId,
                              DocumentStatus status, String failureReason) {
        tenantJdbcExecutor.execute(tenantId, jdbc -> {
            if (!documentRepository.updateStatus(jdbc, tenantId.value(), documentId,
                    status, failureReason)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found");
            }
            return null;
        });
    }

    private void markFailed(TenantId tenantId, UUID documentId, String reason, Throwable originalFailure) {
        try {
            updateStatus(tenantId, documentId, DocumentStatus.FAILED, reason);
        } catch (RuntimeException statusFailure) {
            originalFailure.addSuppressed(statusFailure);
            log.error("Could not persist document failure state: tenantId={} documentId={}", tenantId, documentId, statusFailure);
        }
    }

    private IngestionResponse response(DocumentRecord document) {
        return new IngestionResponse(document.id(), document.filename(), document.sizeBytes(), document.status().name());
    }

    private DocumentDetailsResponse details(DocumentRecord document) {
        return new DocumentDetailsResponse(document.id(), document.filename(), document.contentType(),
                document.sizeBytes(), document.status().name(), document.failureReason(),
                document.createdAt(), document.updatedAt());
    }

    private static byte[] readContent(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not read uploaded file", ex);
        }
    }

    private static String sha256(byte[] content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(content));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private static ErrorResponseException duplicateUpload(DocumentRecord existing) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "A document with the same content already exists for this tenant");
        problem.setTitle("Duplicate document upload");
        problem.setProperty("code", Constants.DUPLICATE_UPLOAD_FAILURE);
        problem.setProperty("existingDocumentId", existing.id());
        problem.setProperty("existingStatus", existing.status().name());
        return new ErrorResponseException(HttpStatus.CONFLICT, problem, null);
    }
}
