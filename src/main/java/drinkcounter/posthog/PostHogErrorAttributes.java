package drinkcounter.posthog;

import com.posthog.server.PostHogInterface;
import drinkcounter.authentication.DrinkcounterUserDetails;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.RequestDispatcher;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.webmvc.error.DefaultErrorAttributes;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.WebRequest;

/**
 * Reports to PostHog error tracking every exception that ends in a 5xx error page or body,
 * as the signed-in user when there is one, labelled with the Railway environment it ran in
 * and linked to the trace of the failed request.
 */
@Component
public class PostHogErrorAttributes extends DefaultErrorAttributes {

    private final PostHogInterface postHog;
    private final Tracer tracer;
    private final String environment;

    public PostHogErrorAttributes(PostHogInterface postHog, Tracer tracer,
            @Value("${railway.environment.name:}") String environment) {
        this.postHog = postHog;
        this.tracer = tracer;
        this.environment = environment;
    }

    @Override
    public Map<String, Object> getErrorAttributes(WebRequest webRequest, ErrorAttributeOptions options) {
        Throwable error = getError(webRequest);
        if (error != null && isServerError(webRequest)) {
            postHog.captureException(error, signedInUserId(), properties());
        }
        return super.getErrorAttributes(webRequest, options);
    }

    private Map<String, Object> properties() {
        Map<String, Object> properties = new HashMap<>();
        if (!environment.isBlank()) {
            properties.put("deployment.environment", environment);
        }
        Span span = tracer.currentSpan();
        if (span != null) {
            properties.put("$trace_id", span.context().traceId());
            properties.put("$span_id", span.context().spanId());
        }
        return properties.isEmpty() ? null : properties;
    }

    private static boolean isServerError(WebRequest webRequest) {
        Object status = webRequest.getAttribute(RequestDispatcher.ERROR_STATUS_CODE, RequestAttributes.SCOPE_REQUEST);
        return !(status instanceof Integer code) || code >= 500;
    }

    private static String signedInUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof DrinkcounterUserDetails details) {
            return Integer.toString(details.getUserId());
        }
        return null;
    }
}
