package com.vhgintelligence.rag.controller;

import com.vhgintelligence.rag.dto.ChatRequest;
import com.vhgintelligence.rag.dto.ChatResponse;
import com.vhgintelligence.rag.service.ChatService;
import com.vhgintelligence.rag.tenant.TenantContext;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @PostMapping("/chat")
    public ChatResponse chat(@RequestBody ChatRequest request, @AuthenticationPrincipal Jwt jwt) {
        Object iss = jwt.getClaims().get("iss");
        String issuer = iss == null ? "" : iss.toString();
        return chatService.chat(TenantContext.require(), issuer, jwt.getSubject(), jwt.getClaimAsStringList("tenant_roles"), request);
    }
}
