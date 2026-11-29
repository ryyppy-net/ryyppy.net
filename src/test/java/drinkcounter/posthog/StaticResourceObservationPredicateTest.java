package drinkcounter.posthog;

import io.micrometer.observation.Observation;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class StaticResourceObservationPredicateTest {

    private final StaticResourceObservationPredicate predicate = new StaticResourceObservationPredicate();

    @AfterEach
    public void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/app/js/app-1a2b.js", "/app/css/app.css", "/webjars/jquery/1.8.3/jquery.js",
            "/static/vendor/x.js", "/static/css/a.css", "/static/js/a.js", "/static/sounds/a.ogg",
            "/static/fonts/a.woff2", "/static/images/a.png", "/favicon.ico"})
    public void staticPathsAreNotObserved(String path) {
        assertFalse(predicate.test("http.server.requests", serverContext(path)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/API/parties", "/actuator/health", "/app/", "/app/party/1", "/party.html"})
    public void otherPathsAreObserved(String path) {
        assertTrue(predicate.test("http.server.requests", serverContext(path)));
    }

    @Test
    public void securityObservationsOfStaticRequestsAreNotObserved() {
        inRequestFor("/static/js/a.js");

        assertFalse(predicate.test("spring.security.http.secured.requests", new Observation.Context()));
        assertFalse(predicate.test("spring.security.authorizations", new Observation.Context()));
    }

    @Test
    public void securityObservationsOfApiRequestsAreObserved() {
        inRequestFor("/API/parties");

        assertTrue(predicate.test("spring.security.http.secured.requests", new Observation.Context()));
    }

    @Test
    public void observationsOutsideARequestAreObserved() {
        assertTrue(predicate.test("spring.security.authorizations", new Observation.Context()));
        assertTrue(predicate.test("jvm.something", new Observation.Context()));
    }

    private static ServerRequestObservationContext serverContext(String path) {
        return new ServerRequestObservationContext(request(path), new MockHttpServletResponse());
    }

    private static HttpServletRequest request(String path) {
        return new MockHttpServletRequest("GET", path);
    }

    private static void inRequestFor(String path) {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest("GET", path)));
    }
}
