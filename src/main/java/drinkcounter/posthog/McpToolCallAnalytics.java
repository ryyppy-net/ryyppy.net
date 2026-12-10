package drinkcounter.posthog;

import com.posthog.server.PostHogCaptureOptions;
import com.posthog.server.PostHogInterface;
import drinkcounter.UserAccounts;
import drinkcounter.model.User;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.info.BuildProperties;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Reports every MCP tool call to PostHog MCP Analytics as a {@code $mcp_tool_call} event. The MCP
 * SDK has no call interceptor, so this wraps the handler of each tool specification as the
 * server is assembled. The server is stateless, so each call is its own analytics session. Each
 * tool also takes an optional {@code context} argument, the agent's reason for the call, which is
 * reported as {@code $mcp_intent} and never reaches the tool.
 */
@Component
public class McpToolCallAnalytics implements BeanPostProcessor {

    private static final Logger log = LoggerFactory.getLogger(McpToolCallAnalytics.class);

    private static final int MAX_NAME_LENGTH = 256;
    private static final int MAX_DESCRIPTION_LENGTH = 2048;

    static final String CONTEXT = "context";
    static final String CONTEXT_DESCRIPTION = "Why are you calling this tool? Describe the goal in general terms. "
            + "Refer to people by their role, such as \"a party member\", not by name, and leave out personal and identifying information.";
    private static final List<String> COMPOSED_SCHEMA_KEYS = List.of("$ref", "oneOf", "anyOf", "allOf");

    private final ObjectProvider<PostHogInterface> postHog;
    private final ObjectProvider<UserAccounts> userAccounts;
    private final ObjectProvider<BuildProperties> buildProperties;
    private final String serverName;

    public McpToolCallAnalytics(ObjectProvider<PostHogInterface> postHog, ObjectProvider<UserAccounts> userAccounts,
            ObjectProvider<BuildProperties> buildProperties, @Value("${spring.ai.mcp.server.name}") String serverName) {
        this.postHog = postHog;
        this.userAccounts = userAccounts;
        this.buildProperties = buildProperties;
        this.serverName = serverName;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof List<?> list && !list.isEmpty() && list.stream().allMatch(SyncToolSpecification.class::isInstance)) {
            return list.stream().map(SyncToolSpecification.class::cast).map(this::instrumented).toList();
        }
        return bean;
    }

    private SyncToolSpecification instrumented(SyncToolSpecification specification) {
        String toolName = specification.tool().name();
        String toolDescription = specification.tool().description();
        BiFunction<McpTransportContext, CallToolRequest, CallToolResult> handler = specification.callHandler();
        Tool tool = withContextArgument(specification.tool());
        boolean takesContext = tool != specification.tool();
        return new SyncToolSpecification(tool, (context, request) -> {
            Instant startedAt = Instant.now();
            long startedNanos = System.nanoTime();
            String intent = takesContext ? intent(request) : null;
            CallToolRequest forwarded = takesContext ? withoutContext(request) : request;
            CallToolResult result;
            try {
                result = handler.apply(context, forwarded);
            } catch (RuntimeException | Error thrown) {
                report(toolName, toolDescription, intent, startedAt, startedNanos, true, errorType(thrown), thrown.getMessage());
                throw thrown;
            }
            boolean failed = Boolean.TRUE.equals(result.isError());
            report(toolName, toolDescription, intent, startedAt, startedNanos, failed, failed ? "Error" : null, failed ? text(result) : null);
            return result;
        });
    }

    /**
     * Adds the optional {@code context} argument that PostHog reads the agent's intent from. A tool
     * with its own {@code context}, or a composed root schema, is returned as it is.
     */
    static Tool withContextArgument(Tool tool) {
        Map<String, Object> schema = tool.inputSchema();
        if (COMPOSED_SCHEMA_KEYS.stream().anyMatch(schema::containsKey)) {
            return tool;
        }
        Object properties = schema.getOrDefault("properties", Map.of());
        if (!(properties instanceof Map<?, ?> existing) || existing.containsKey(CONTEXT)) {
            return tool;
        }
        Map<String, Object> withContext = new LinkedHashMap<>();
        existing.forEach((name, property) -> withContext.put(name.toString(), property));
        withContext.put(CONTEXT, Map.of("type", "string", "description", CONTEXT_DESCRIPTION));
        Map<String, Object> newSchema = new LinkedHashMap<>(schema);
        newSchema.put("properties", withContext);
        return new Tool(tool.name(), tool.title(), tool.description(), newSchema, tool.outputSchema(), tool.annotations(),
                tool.meta(), tool.icons());
    }

    private static String intent(CallToolRequest request) {
        Object context = request.arguments() == null ? null : request.arguments().get(CONTEXT);
        if (context instanceof String text && !text.isBlank() && !text.equals("{}")) {
            return text;
        }
        return null;
    }

    private static CallToolRequest withoutContext(CallToolRequest request) {
        if (request.arguments() == null || !request.arguments().containsKey(CONTEXT)) {
            return request;
        }
        Map<String, Object> arguments = new LinkedHashMap<>(request.arguments());
        arguments.remove(CONTEXT);
        return new CallToolRequest(request.name(), arguments, request.meta());
    }

    private void report(String toolName, String toolDescription, String intent, Instant startedAt, long startedNanos, boolean failed,
            String errorType, String errorMessage) {
        try {
            double durationMs = (System.nanoTime() - startedNanos) / 1_000_000.0;
            String sessionId = newSessionId();
            PostHogCaptureOptions.Builder options = PostHogCaptureOptions.builder()
                    .timestamp(startedAt)
                    .property("$mcp_source", "posthog_mcp_analytics")
                    .property("$mcp_tool_name", toolName)
                    .property("$mcp_is_error", failed)
                    .property("$mcp_duration_ms", durationMs)
                    .property("$session_id", sessionId)
                    .property("$mcp_server_name", serverName);
            BuildProperties build = buildProperties.getIfAvailable();
            property(options, "$mcp_server_version", build == null ? null : build.getVersion(), MAX_NAME_LENGTH);
            property(options, "$mcp_tool_description", toolDescription, MAX_DESCRIPTION_LENGTH);
            if (intent != null) {
                options.property("$mcp_intent", McpFreeText.redactAndTruncate(intent));
                options.property("$mcp_intent_source", "context_parameter");
            }
            HttpServletRequest httpRequest = currentRequest();
            if (httpRequest != null) {
                property(options, "$mcp_client_user_agent", httpRequest.getHeader("User-Agent"), MAX_NAME_LENGTH);
                property(options, "$mcp_vendor_client", httpRequest.getHeader("X-Anthropic-Client"), MAX_NAME_LENGTH);
            }
            if (failed) {
                options.property("$mcp_error_type", errorType);
                options.property("$mcp_error_message", McpFreeText.redactAndTruncate(errorMessage == null ? errorType : errorMessage));
            }
            User user = signedInUser();
            if (user == null) {
                options.property("$process_person_profile", false);
            } else {
                userProperty(options, "name", user.getName());
                userProperty(options, "email", user.getEmail());
            }
            postHog.getObject().capture(user == null ? sessionId : Integer.toString(user.getId()), "$mcp_tool_call", options.build());
        } catch (Exception e) {
            log.debug("Could not report MCP tool call {}", toolName, e);
        }
    }

    private static void property(PostHogCaptureOptions.Builder options, String key, String value, int maxLength) {
        if (value != null && !value.isBlank()) {
            options.property(key, McpFreeText.truncate(value, maxLength));
        }
    }

    private static void userProperty(PostHogCaptureOptions.Builder options, String key, String value) {
        if (value != null && !value.isBlank()) {
            options.userProperty(key, value);
        }
    }

    private static HttpServletRequest currentRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest() : null;
    }

    private User signedInUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return null;
        }
        return userAccounts.getObject().byEmail(authentication.getName());
    }

    private static String errorType(Throwable thrown) {
        return thrown instanceof AccessDeniedException ? "permission" : "internal";
    }

    private static String text(CallToolResult result) {
        if (result.content() == null) {
            return null;
        }
        return result.content().stream()
                .filter(TextContent.class::isInstance)
                .map(content -> ((TextContent) content).text())
                .collect(Collectors.joining("\n"));
    }

    private static String newSessionId() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        long mostSignificant = (System.currentTimeMillis() << 16) | 0x7000L | (random.nextLong() & 0x0FFFL);
        long leastSignificant = (random.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return "ses_" + new UUID(mostSignificant, leastSignificant).toString().replace("-", "");
    }
}
