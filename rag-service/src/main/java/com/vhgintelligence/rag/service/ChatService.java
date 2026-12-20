package com.vhgintelligence.rag.service;

import com.vhgintelligence.rag.config.ChatRetrievalProperties;
import com.vhgintelligence.rag.dto.ChatRequest;
import com.vhgintelligence.rag.dto.ChatResponse;
import com.vhgintelligence.rag.persistence.ChunkSearchRepository;
import com.vhgintelligence.rag.persistence.RetrievedChunk;
import com.vhgintelligence.rag.persistence.TenantJdbcExecutor;
import com.vhgintelligence.rag.tenant.TenantId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private static final int MAX_QUESTION_LENGTH = 4_000;
    private static final int MAX_EXCERPT_LENGTH = 500;

    private final QueryEmbeddingClient embeddingClient;
    private final ChunkSearchRepository chunkSearchRepository;
    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final ChatClient groqChatClient;
    private final ChatRetrievalProperties retrievalProperties;
    private final TenantAuthorizationService authorizationService;

    public ChatService(QueryEmbeddingClient embeddingClient,
                       ChunkSearchRepository chunkSearchRepository,
                       TenantJdbcExecutor tenantJdbcExecutor,
                       ChatClient groqChatClient,
                       ChatRetrievalProperties retrievalProperties,
                       TenantAuthorizationService authorizationService) {
        this.embeddingClient = embeddingClient;
        this.chunkSearchRepository = chunkSearchRepository;
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.groqChatClient = groqChatClient;
        this.retrievalProperties = retrievalProperties;
        this.authorizationService = authorizationService;
    }

    public ChatResponse chat(TenantId tenantId, String issuer, String subject, List<String> tokenTenantRoles, ChatRequest request) {
        String question = request == null ? null : request.message();
        if (question == null || question.isBlank() || question.length() > MAX_QUESTION_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "message must contain between 1 and 4000 characters");
        }
        List<String> effectiveRoles = authorizationService.effectiveRoles(tenantId, issuer, subject, tokenTenantRoles);
        log.info("Chat request accepted: tenantId={} questionCharacters={} roleCount={}", tenantId, question.length(), effectiveRoles.size());

        ChatClient.InitialTurn initial = groqChatClient.start(question, tenantId.toString());
        if (!initial.requiresSearch()) {
            log.info("Chat answered without document retrieval: tenantId={} questionCharacters={}", tenantId, question.length());
            return new ChatResponse(initial.directAnswer(), List.of());
        }

        String searchQuery = initial.searchRequest().query();
        List<Double> vector = embeddingClient.embed(searchQuery, tenantId.toString());
        int limit = Math.max(1, Math.min(retrievalProperties.topK(), 10));
        int candidateLimit = Math.min(Math.max(limit * 4, limit), 40);
        List<RetrievedChunk> candidates = tenantJdbcExecutor.execute(tenantId,
                jdbc -> chunkSearchRepository.search(jdbc, tenantId.value(), vector, candidateLimit, effectiveRoles));
        List<RetrievedChunk> chunks = diversifyByDocument(candidates, limit);
        log.info("Chat retrieval selected chunks: tenantId={} candidateCount={} selectedCount={} distinctDocumentCount={} roleCount={}",
                tenantId, candidates.size(), chunks.size(),
                chunks.stream().map(RetrievedChunk::documentId).distinct().count(), effectiveRoles.size());
        String answer = groqChatClient.finish(initial, chunks, tenantId.toString());
        List<ChatResponse.Source> sources = chunks.stream().map(chunk ->
                new ChatResponse.Source(chunk.documentId(), chunk.filename(), chunk.chunkIndex(),
                        excerpt(chunk.content()), chunk.relevance())).toList();
        log.info("Chat response completed: tenantId={} sourceCount={} distinctDocumentCount={}",
                tenantId, sources.size(), sources.stream().map(ChatResponse.Source::documentId).distinct().count());
        return new ChatResponse(answer, sources);
    }

    private List<RetrievedChunk> diversifyByDocument(List<RetrievedChunk> candidates, int limit) {
        if (candidates.size() <= limit) {
            return candidates;
        }
        Map<UUID, List<RetrievedChunk>> byDocument = new LinkedHashMap<>();
        for (RetrievedChunk chunk : candidates) {
            byDocument.computeIfAbsent(chunk.documentId(), ignored -> new ArrayList<>()).add(chunk);
        }
        if (byDocument.size() <= 1) {
            return candidates.subList(0, limit);
        }

        List<RetrievedChunk> selected = new ArrayList<>(limit);
        boolean added;
        do {
            added = false;
            for (List<RetrievedChunk> documentChunks : byDocument.values()) {
                if (selected.size() >= limit) {
                    return selected;
                }
                if (!documentChunks.isEmpty()) {
                    selected.add(documentChunks.removeFirst());
                    added = true;
                }
            }
        } while (added && selected.size() < limit);
        return selected;
    }

    private String excerpt(String content) {
        return content.length() <= MAX_EXCERPT_LENGTH
                ? content : content.substring(0, MAX_EXCERPT_LENGTH) + "â€¦";
    }
}
