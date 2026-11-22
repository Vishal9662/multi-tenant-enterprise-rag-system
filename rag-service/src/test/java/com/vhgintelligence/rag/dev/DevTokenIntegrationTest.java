package com.vhgintelligence.rag.dev;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.vhgintelligence.rag.support.PostgresBackedTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Proves the local demo loop works: mint a token, then call the API with it.
 *
 * <p>This is the flow a reviewer follows by hand with {@code curl}, kept as a test so the
 * dev-only path cannot rot.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class DevTokenIntegrationTest extends PostgresBackedTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void mintedTokenIsAcceptedByTheApi() throws Exception {
        UUID tenant = UUID.randomUUID();

        String body = mockMvc.perform(get("/dev/token").param("tenant", tenant.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        String token = JsonPath.read(body, "$.token");

        mockMvc.perform(post("/api/v1/chat")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hello\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsATenantThatIsNotAUuid() throws Exception {
        mockMvc.perform(get("/dev/token").param("tenant", "not-a-uuid"))
                .andExpect(status().isBadRequest());
    }
}
