package drinkcounter.posthog;

import com.posthog.server.PostHog;
import drinkcounter.authentication.DrinkcounterUserDetails;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.TraceContext;
import jakarta.servlet.RequestDispatcher;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.ServletWebRequest;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class PostHogErrorAttributesTest {

    private final PostHog postHog = mock(PostHog.class);
    private final Tracer tracer = mock(Tracer.class);
    private final PostHogErrorAttributes errorAttributes = new PostHogErrorAttributes(postHog, tracer, "production");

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

        verify(postHog).captureException(error, "42", Map.of("deployment.environment", "production"));
    }

    @Test
    public void serverErrorWithoutSignedInUserIsCapturedPersonless() {
        RuntimeException error = new RuntimeException("boom");

        errorAttributes.getErrorAttributes(errorRequest(error, 500), ErrorAttributeOptions.defaults());

        verify(postHog).captureException(error, null, Map.of("deployment.environment", "production"));
    }

    @Test
    public void serverErrorIsLinkedToTheCurrentTrace() {
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn("4bf92f3577b34da6a3ce929d0e0e4736");
        when(context.spanId()).thenReturn("00f067aa0ba902b7");
        RuntimeException error = new RuntimeException("boom");

        errorAttributes.getErrorAttributes(errorRequest(error, 500), ErrorAttributeOptions.defaults());

        verify(postHog).captureException(error, null, Map.of(
                "deployment.environment", "production",
                "$trace_id", "4bf92f3577b34da6a3ce929d0e0e4736",
                "$span_id", "00f067aa0ba902b7"));
    }

    @Test
    public void serverErrorWithoutEnvironmentIsCapturedUnlabelled() {
        RuntimeException error = new RuntimeException("boom");

        new PostHogErrorAttributes(postHog, tracer, "").getErrorAttributes(errorRequest(error, 500),
                ErrorAttributeOptions.defaults());

        verify(postHog).captureException(error, null, (Map<String, Object>) null);
    }

    @Test
    public void clientErrorIsNotCaptured() {
        errorAttributes.getErrorAttributes(errorRequest(new IllegalArgumentException(), 400),
                ErrorAttributeOptions.defaults());

        verify(postHog, never()).captureException(any(Throwable.class), any(), anyMap());
    }

    @Test
    public void errorPageWithoutExceptionIsNotCaptured() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 500);

        errorAttributes.getErrorAttributes(new ServletWebRequest(request), ErrorAttributeOptions.defaults());

        verify(postHog, never()).captureException(any(Throwable.class), any(), anyMap());
    }

    private static ServletWebRequest errorRequest(Throwable error, int status) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, error);
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, status);
        return new ServletWebRequest(request);
    }
}
