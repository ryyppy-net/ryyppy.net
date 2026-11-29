package drinkcounter.posthog;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationPredicate;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Keeps requests for static files out of the exported traces: they outnumber every other
 * request. The patterns are the resource handlers in {@code WebConfiguration}. Spring Security's
 * observations of such a request are dropped as well, as they carry no request of their own.
 */
@Component
class StaticResourceObservationPredicate implements ObservationPredicate {

    private static final List<PathPattern> STATIC_PATHS = Stream.of(
                    "/webjars/**", "/static/**", "/app/css/**", "/app/js/**",
                    "/favicon.ico", "/apple-touch-icon.png", "/apple-touch-icon-precomposed.png")
            .map(PathPatternParser.defaultInstance::parse)
            .toList();

    @Override
    public boolean test(String name, Observation.Context context) {
        if (context instanceof ServerRequestObservationContext server) {
            return !isStatic(server.getCarrier());
        }
        if (name.startsWith("spring.security.")
                && RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return !isStatic(attributes.getRequest());
        }
        return true;
    }

    private static boolean isStatic(HttpServletRequest request) {
        PathContainer path = PathContainer.parsePath(request.getRequestURI());
        return STATIC_PATHS.stream().anyMatch(pattern -> pattern.matches(path));
    }
}
