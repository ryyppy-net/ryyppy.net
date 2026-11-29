package drinkcounter.web;

import drinkcounter.authentication.GoogleIdentityLinkingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import jakarta.servlet.http.Cookie;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;

/**
 * Google posts the One Tap credential as a plain form with no Spring CSRF token, so the endpoint
 * relies on Google's double-submit {@code g_csrf_token} cookie and field instead.
 */
@ControllerWebTest
public class GoogleOneTapCsrfWebTest {

    private MockMvc mvc;

    @Autowired
    private GoogleIdentityLinkingService identityLinkingService;

    @BeforeEach
    public void setUp(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    public void matchingCookieAndFieldPassTheCsrfLayerWithoutASpringToken() throws Exception {
        mvc.perform(post("/api/auth/google/one-tap")
                        .cookie(new Cookie("g_csrf_token", "abc"))
                        .param("g_csrf_token", "abc")
                        .param("credential", "token"))
                .andExpect(redirectedUrl("/ui/login?error=google_not_configured"));
    }

    @Test
    public void missingCookieIsRejected() throws Exception {
        mvc.perform(post("/api/auth/google/one-tap")
                        .param("g_csrf_token", "abc")
                        .param("credential", "token"))
                .andExpect(redirectedUrl("/ui/login?error=csrf"));
        verifyNoInteractions(identityLinkingService);
    }

    @Test
    public void missingFieldIsRejected() throws Exception {
        mvc.perform(post("/api/auth/google/one-tap")
                        .cookie(new Cookie("g_csrf_token", "abc"))
                        .param("credential", "token"))
                .andExpect(redirectedUrl("/ui/login?error=csrf"));
    }

    @Test
    public void mismatchedCookieAndFieldAreRejected() throws Exception {
        mvc.perform(post("/api/auth/google/one-tap")
                        .cookie(new Cookie("g_csrf_token", "abc"))
                        .param("g_csrf_token", "xyz")
                        .param("credential", "token"))
                .andExpect(redirectedUrl("/ui/login?error=csrf"));
    }
}
