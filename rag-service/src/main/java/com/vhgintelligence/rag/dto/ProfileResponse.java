package com.vhgintelligence.rag.dto;

import java.util.List;

public record ProfileResponse(
        String subject,
        String tenantId,
        boolean admin,
        List<String> roles) {
}
