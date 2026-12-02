package lab.roundbook.desk;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.*;

@SpringBootTest(properties = {"DESK_PASSWORD=test-browser-password", "CARD_SERVICE_PASSWORD=test-service-password"})
@AutoConfigureMockMvc
class DeskAccessTest {
    @Autowired MockMvc http;

    @Test void anonymousBrowserGoesToLogin() throws Exception {
        http.perform(get("/").accept("text/html")).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login.html"));
        http.perform(get("/login.html")).andExpect(status().isOk());
    }

    @Test void anonymousApiIsProtectedAndReadinessIsPublic() throws Exception {
        http.perform(get("/lookup/00000000-0000-0000-0000-000000000001"))
                .andExpect(status().isUnauthorized());
        http.perform(post("/cards").with(csrf())).andExpect(status().isUnauthorized());
        http.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }

    @Test void wrongPasswordDoesNotCreateAuthenticatedSession() throws Exception {
        http.perform(formLogin("/login").user("operator").password("wrong"))
                .andExpect(unauthenticated()).andExpect(redirectedUrl("/login.html?error"));
    }

    @Test void authenticatedSessionRequiresCsrfAndEndsOnLogout() throws Exception {
        var login = http.perform(formLogin("/login").user("operator").password("test-browser-password"))
                .andExpect(authenticated().withUsername("operator")).andReturn();
        var session = (MockHttpSession) login.getRequest().getSession(false);
        http.perform(get("/index.html").session(session)).andExpect(status().isOk());
        http.perform(post("/cards").session(session).contentType("application/json")
                .content("{\"instruction\":\"Inspect disk\"}")).andExpect(status().isForbidden());
        http.perform(post("/logout").session(session).with(csrf())).andExpect(unauthenticated())
                .andExpect(redirectedUrl("/login.html"));
        org.junit.jupiter.api.Assertions.assertTrue(session.isInvalid());
    }
}
