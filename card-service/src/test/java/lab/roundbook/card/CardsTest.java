package lab.roundbook.card;

import java.util.UUID;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.test.context.support.WithAnonymousUser;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "CARD_SERVICE_PASSWORD=test-only",
        "spring.datasource.url=jdbc:h2:mem:cards;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password="
})
@AutoConfigureMockMvc
@WithMockUser(username = "desk", roles = "SERVICE")
class CardsTest {
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;

    @Test void readsPersistedCard() throws Exception {
        String body = http.perform(post("/cards").contentType("application/json")
                        .content("{\"instruction\":\"  Check disk  \"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = json.readTree(body).get("id").asText();
        http.perform(get("/cards/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.instruction").value("Check disk"));
    }

    @Test void rejectsBlankInstruction() throws Exception {
        http.perform(post("/cards").contentType("application/json").content("{\"instruction\":\"  \"}"))
                .andExpect(status().isBadRequest());
    }

    @Test void unknownCardIsNotFound() throws Exception {
        http.perform(get("/cards/" + UUID.randomUUID())).andExpect(status().isNotFound());
    }

    @Test @WithAnonymousUser void directCardAccessRequiresServiceCredentials() throws Exception {
        http.perform(get("/cards/" + UUID.randomUUID())).andExpect(status().isUnauthorized());
    }

    @Test @WithAnonymousUser void readinessIncludesDatabase() throws Exception {
        http.perform(get("/actuator/health/readiness")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
