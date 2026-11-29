package drinkcounter.posthog;

import com.posthog.server.PostHogInterface;
import drinkcounter.authentication.DrinkcounterUserDetails;
import jakarta.servlet.RequestDispatcher;
import java.util.Map;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.webmvc.error.DefaultErrorAttributes;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.WebRequest;

/**
 * Reports to PostHog error tracking every exception that ends in a 5xx error page or body,
 * as the signed-in user when there is one.
 */
@Component
public class PostHogErrorAttributes extends DefaultErrorAttributes {

    private final PostHogInterface postHog;

    public PostHogErrorAttributes(PostHogInterface postHog) {
        this.postHog = postHog;
    }

    @Override
    public Map<String, Object> getErrorAttributes(WebRequest webRequest, ErrorAttributeOptions options) {
        Throwable error = getError(webRequest);
        if (error != null && isServerError(webRequest)) {
            postHog.captureException(error, signedInUserId());
        }
        return super.getErrorAttributes(webRequest, options);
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
