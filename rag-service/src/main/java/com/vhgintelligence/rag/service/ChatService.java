package com.vhgintelligence.rag.service;

import com.vhgintelligence.rag.config.ChatRetrievalProperties;
import com.vhgintelligence.rag.dto.ChatRequest;
import com.vhgintelligence.rag.dto.ChatResponse;
import com.vhgintelligence.rag.persistence.ChunkSearchRepository;
import com.vhgintelligence.rag.persistence.RetrievedChunk;
import com.vhgintelligence.rag.persistence.TenantJdbcExecutor;
import com.vhgintelligence.rag.tenant.TenantId;
import java.util.List;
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

    public ChatService(QueryEmbeddingClient embeddingClient,
                       ChunkSearchRepository chunkSearchRepository,
                       TenantJdbcExecutor tenantJdbcExecutor,
                       ChatClient groqChatClient,
                       ChatRetrievalProperties retrievalProperties) {
        this.embeddingClient = embeddingClient;
        this.chunkSearchRepository = chunkSearchRepository;
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.groqChatClient = groqChatClient;
        this.retrievalProperties = retrievalProperties;
    }

    public ChatResponse chat(TenantId tenantId, ChatRequest request) {
        String question = request == null ? null : request.message();
        if (question == null || question.isBlank() || question.length() > MAX_QUESTION_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "message must contain between 1 and 4000 characters");
        }
        log.info("Chat request accepted: tenantId={} questionCharacters={}", tenantId, question.length());

        ChatClient.InitialTurn initial = groqChatClient.start(question, tenantId.toString());
        if (!initial.requiresSearch()) {
            log.info("Chat answered without document retrieval: tenantId={} questionCharacters={}",
                    tenantId, question.length());
            return new ChatResponse(initial.directAnswer(), List.of());
        }

        String searchQuery = initial.searchRequest().query();
        List<Double> vector = embeddingClient.embed(searchQuery, tenantId.toString());
        List<RetrievedChunk> chunks = tenantJdbcExecutor.execute(tenantId,
                jdbc -> chunkSearchRepository.search(jdbc, tenantId.value(), vector,
                        Math.max(1, Math.min(retrievalProperties.topK(), 10))));
        String answer = groqChatClient.finish(initial, chunks, tenantId.toString());
        List<ChatResponse.Source> sources = chunks.stream().map(chunk ->
                new ChatResponse.Source(chunk.documentId(), chunk.filename(), chunk.chunkIndex(),
                        excerpt(chunk.content()), chunk.relevance())).toList();
        log.info("Chat response completed: tenantId={} sourceCount={} distinctDocumentCount={}",
                tenantId, sources.size(), sources.stream().map(ChatResponse.Source::documentId).distinct().count());
        return new ChatResponse(answer, sources);
    }

    private String excerpt(String content) {
        return content.length() <= MAX_EXCERPT_LENGTH
                ? content : content.substring(0, MAX_EXCERPT_LENGTH) + "…";
    }
}
