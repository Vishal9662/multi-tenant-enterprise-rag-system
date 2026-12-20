package com.vhgintelligence.rag.dev;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vhgintelligence.rag.support.PostgresBackedTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The token-minting endpoint must not exist outside the {@code dev} profile. Without it there is
 * no way to obtain a token from the running service, which is the point.
 */
@SpringBootTest(properties = {
        "vhg.security.jwt.secret=" + DevTokenDisabledTest.SECRET,
        "vhg.security.jwt.issuer=https://issuer.test",
        "vhg.security.jwt.audience=vhg-intelligence-api"})
@AutoConfigureMockMvc
class DevTokenDisabledTest extends PostgresBackedTest {

    static final String SECRET = "vhg-non-dev-test-secret-0123456789";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void devTokenEndpointIsNotReachableWithoutTheDevProfile() throws Exception {
        mockMvc.perform(get("/dev/token").param("tenant", UUID.randomUUID().toString()))
                .andExpect(status().is4xxClientError());
    }
}
