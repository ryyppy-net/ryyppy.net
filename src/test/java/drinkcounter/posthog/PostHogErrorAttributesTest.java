package drinkcounter.posthog;

import com.posthog.server.PostHog;
import drinkcounter.authentication.DrinkcounterUserDetails;
import jakarta.servlet.RequestDispatcher;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.ServletWebRequest;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

public class PostHogErrorAttributesTest {

    private final PostHog postHog = mock(PostHog.class);
    private final PostHogErrorAttributes errorAttributes = new PostHogErrorAttributes(postHog);

    @AfterEach
    public void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    public void serverErrorIsCapturedAsTheSignedInUser() {
        DrinkcounterUserDetails principal = new DrinkcounterUserDetails("user@example.com", "",
                true, true, true, true, List.of(new SimpleGrantedAuthority("ROLE_USER")), 42);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(principal, null));
        RuntimeException error = new RuntimeException("boom");

        errorAttributes.getErrorAttributes(errorRequest(error, 500), ErrorAttributeOptions.defaults());

        verify(postHog).captureException(error, "42");
    }

    @Test
    public void serverErrorWithoutSignedInUserIsCapturedPersonless() {
        RuntimeException error = new RuntimeException("boom");

        errorAttributes.getErrorAttributes(errorRequest(error, 500), ErrorAttributeOptions.defaults());

        verify(postHog).captureException(error, (String) null);
    }

    @Test
    public void clientErrorIsNotCaptured() {
        errorAttributes.getErrorAttributes(errorRequest(new IllegalArgumentException(), 400),
                ErrorAttributeOptions.defaults());

        verify(postHog, never()).captureException(any(Throwable.class), anyString());
    }

    @Test
    public void errorPageWithoutExceptionIsNotCaptured() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 500);

        errorAttributes.getErrorAttributes(new ServletWebRequest(request), ErrorAttributeOptions.defaults());

        verify(postHog, never()).captureException(any(Throwable.class), anyString());
    }

    private static ServletWebRequest errorRequest(Throwable error, int status) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, error);
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, status);
        return new ServletWebRequest(request);
    }
}
