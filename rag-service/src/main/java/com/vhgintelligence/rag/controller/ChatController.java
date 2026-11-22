package com.vhgintelligence.rag.controller;

import com.vhgintelligence.rag.dto.ChatRequest;
import com.vhgintelligence.rag.tenant.TenantContext;
import com.vhgintelligence.rag.tenant.TenantId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    @PostMapping("/chat")
    public String chat(@RequestBody ChatRequest request) {
        // Explicit tenant parameter, per ADR-0003: no hidden lookup deeper in the call stack.
        TenantId tenantId = TenantContext.require();
        String message = request.message() == null ? "" : request.message();

        // Message content is deliberately not logged: it can contain tenant-confidential text.
        log.info("Chat request accepted for tenant {} ({} characters)", tenantId, message.length());

        return "RAG chat controller placeholder: " + message;
    }
}
