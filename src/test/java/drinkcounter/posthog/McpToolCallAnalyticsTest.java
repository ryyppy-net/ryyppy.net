package drinkcounter.posthog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.posthog.server.PostHogCaptureOptions;
import com.posthog.server.PostHogInterface;
import drinkcounter.UserAccounts;
import drinkcounter.model.User;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse.JSONRPCError;
import io.modelcontextprotocol.spec.McpSchema.JsonSchema;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.BiFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class McpToolCallAnalyticsTest {

    private final PostHogInterface postHog = mock(PostHogInterface.class);
    private final UserAccounts userAccounts = mock(UserAccounts.class);
    private final ObjectProvider<BuildProperties> buildProperties = provider(null);
    private final McpToolCallAnalytics analytics = new McpToolCallAnalytics(provider(postHog), provider(userAccounts), buildProperties, "ryyppy.net");
    private final CallToolRequest request = CallToolRequest.builder().name("get_my_status").arguments(Map.of()).build();

    @BeforeEach
    void signIn() {
        User user = new User();
        user.setId(42);
        user.setName("Matti Meikäläinen");
        user.setEmail("user@example.com");
        user.setWeight(80);
        when(userAccounts.byEmail("user@example.com")).thenReturn(user);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("user@example.com", null));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void successfulCallIsReportedAndReturnedUnchanged() {
        CallToolResult result = CallToolResult.builder().addTextContent("ok").isError(false).build();
        Instant before = Instant.now();

        assertSame(result, call(handlerReturning(result)));

        ArgumentCaptor<PostHogCaptureOptions> captured = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("42"), eq("$mcp_tool_call"), captured.capture());
        Map<String, Object> properties = captured.getValue().getProperties();
        assertEquals("posthog_mcp_analytics", properties.get("$mcp_source"));
        assertEquals("get_my_status", properties.get("$mcp_tool_name"));
        assertEquals("ryyppy.net", properties.get("$mcp_server_name"));
        assertEquals(Boolean.FALSE, properties.get("$mcp_is_error"));
        assertTrue(properties.get("$session_id").toString().matches("ses_[0-9a-f]{12}7[0-9a-f]{3}[89ab][0-9a-f]{15}"));
        Double duration = assertInstanceOf(Double.class, properties.get("$mcp_duration_ms"));
        assertTrue(duration >= 0);
        assertFalse(properties.containsKey("$mcp_error_type"));
        assertFalse(properties.containsKey("$mcp_error_message"));
        assertFalse(properties.containsKey("$process_person_profile"));
        assertFalse(captured.getValue().getTimestamp().toInstant().isBefore(before.minusMillis(1)));
    }

    @Test
    void serverVersionIsTheBuildVersion() {
        Properties build = new Properties();
        build.setProperty("version", "3.1.5");
        when(buildProperties.getIfAvailable()).thenReturn(new BuildProperties(build));

        call(handlerReturning(CallToolResult.builder().isError(false).build()));

        assertEquals("3.1.5", reported().get("$mcp_server_version"));
    }

    @Test
    void serverVersionIsLeftOutWithoutBuildInfo() {
        call(handlerReturning(CallToolResult.builder().isError(false).build()));

        assertFalse(reported().containsKey("$mcp_server_version"));
    }

    @Test
    void serverVersionIsCutTo256Characters() {
        Properties build = new Properties();
        build.setProperty("version", "v".repeat(300));
        when(buildProperties.getIfAvailable()).thenReturn(new BuildProperties(build));

        call(handlerReturning(CallToolResult.builder().isError(false).build()));

        assertEquals("v".repeat(256), reported().get("$mcp_server_version"));
    }

    @Test
    void toolDescriptionIsReported() {
        call(handlerReturning(CallToolResult.builder().isError(false).build()));

        assertEquals("d", reported().get("$mcp_tool_description"));
    }

    @Test
    void toolDescriptionIsCutTo2048Characters() {
        wrapAndCall(specification("x".repeat(3000), handlerReturning(CallToolResult.builder().isError(false).build())));

        assertEquals("x".repeat(2048), reported().get("$mcp_tool_description"));
    }

    @Test
    void toolDescriptionIsLeftOutWhenTheToolHasNone() {
        wrapAndCall(specification(null, handlerReturning(CallToolResult.builder().isError(false).build())));

        assertFalse(reported().containsKey("$mcp_tool_description"));
    }

    @Test
    void clientHeadersAreReportedFromTheCurrentRequest() {
        MockHttpServletRequest httpRequest = new MockHttpServletRequest();
        httpRequest.addHeader("User-Agent", "claude-code/2.0");
        httpRequest.addHeader("X-Anthropic-Client", "claude-desktop");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(httpRequest));

        call(handlerReturning(CallToolResult.builder().isError(false).build()));

        Map<String, Object> properties = reported();
        assertEquals("claude-code/2.0", properties.get("$mcp_client_user_agent"));
        assertEquals("claude-desktop", properties.get("$mcp_vendor_client"));
    }

    @Test
    void clientHeadersAreCutTo256Characters() {
        MockHttpServletRequest httpRequest = new MockHttpServletRequest();
        httpRequest.addHeader("User-Agent", "u".repeat(300));
        httpRequest.addHeader("X-Anthropic-Client", "c".repeat(300));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(httpRequest));

        call(handlerReturning(CallToolResult.builder().isError(false).build()));

        Map<String, Object> properties = reported();
        assertEquals("u".repeat(256), properties.get("$mcp_client_user_agent"));
        assertEquals("c".repeat(256), properties.get("$mcp_vendor_client"));
    }

    @Test
    void absentClientHeadersAreLeftOut() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));

        call(handlerReturning(CallToolResult.builder().isError(false).build()));

        Map<String, Object> properties = reported();
        assertFalse(properties.containsKey("$mcp_client_user_agent"));
        assertFalse(properties.containsKey("$mcp_vendor_client"));
    }

    @Test
    void clientHeadersAreLeftOutWithoutACurrentRequest() {
        call(handlerReturning(CallToolResult.builder().isError(false).build()));

        Map<String, Object> properties = reported();
        assertFalse(properties.containsKey("$mcp_client_user_agent"));
        assertFalse(properties.containsKey("$mcp_vendor_client"));
    }

    @Test
    void failingBuildInfoDoesNotChangeTheResult() {
        when(buildProperties.getIfAvailable()).thenThrow(new IllegalStateException("no build info"));
        CallToolResult result = CallToolResult.builder().isError(false).build();

        assertSame(result, call(handlerReturning(result)));
    }

    @Test
    void timestampIsWhenTheCallStarted() {
        BiFunction<McpTransportContext, CallToolRequest, CallToolResult> slow = (context, call) -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return CallToolResult.builder().isError(false).build();
        };
        Instant before = Instant.now();

        call(slow);

        ArgumentCaptor<PostHogCaptureOptions> captured = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("42"), eq("$mcp_tool_call"), captured.capture());
        assertTrue(captured.getValue().getTimestamp().toInstant().isBefore(before.plusMillis(40)));
        assertTrue((Double) captured.getValue().getProperties().get("$mcp_duration_ms") >= 49);
    }

    @Test
    void errorResultIsReportedAsFailureWithRedactedMessage() {
        CallToolResult result = CallToolResult.builder().addTextContent("bad input from a@b.fi").isError(true).build();

        assertSame(result, call(handlerReturning(result)));

        Map<String, Object> properties = reported();
        assertEquals(Boolean.TRUE, properties.get("$mcp_is_error"));
        assertEquals("Error", properties.get("$mcp_error_type"));
        assertEquals("bad input from [redacted]", properties.get("$mcp_error_message"));
    }

    @Test
    void thrownExceptionIsReportedAndRethrownUnchanged() {
        IllegalStateException thrown = new IllegalStateException("boom");

        IllegalStateException rethrown = assertThrows(IllegalStateException.class, () -> call(handlerThrowing(thrown)));

        assertSame(thrown, rethrown);
        Map<String, Object> properties = reported();
        assertEquals(Boolean.TRUE, properties.get("$mcp_is_error"));
        assertEquals("internal", properties.get("$mcp_error_type"));
        assertEquals("boom", properties.get("$mcp_error_message"));
    }

    @Test
    void accessDeniedIsReportedAsPermission() {
        AccessDeniedException thrown = new AccessDeniedException("no");

        assertSame(thrown, assertThrows(AccessDeniedException.class, () -> call(handlerThrowing(thrown))));

        assertEquals("permission", reported().get("$mcp_error_type"));
    }

    @Test
    void mcpErrorIsRethrownUnchanged() {
        McpError thrown = new McpError(new JSONRPCError(-32602, "bad params", null));

        assertSame(thrown, assertThrows(McpError.class, () -> call(handlerThrowing(thrown))));

        assertEquals("bad params", reported().get("$mcp_error_message"));
    }

    @Test
    void exceptionWithoutMessageFallsBackToItsType() {
        assertThrows(IllegalStateException.class, () -> call(handlerThrowing(new IllegalStateException())));

        assertEquals("internal", reported().get("$mcp_error_message"));
    }

    @Test
    void failingCaptureDoesNotChangeTheResult() {
        doThrow(new IllegalStateException("posthog down")).when(postHog).capture(any(String.class), any(String.class), any(PostHogCaptureOptions.class));
        CallToolResult result = CallToolResult.builder().addTextContent("ok").isError(false).build();

        assertSame(result, call(handlerReturning(result)));
    }

    @Test
    void failingCaptureDoesNotChangeTheThrownException() {
        doThrow(new IllegalStateException("posthog down")).when(postHog).capture(any(String.class), any(String.class), any(PostHogCaptureOptions.class));
        IllegalArgumentException thrown = new IllegalArgumentException("boom");

        assertSame(thrown, assertThrows(IllegalArgumentException.class, () -> call(handlerThrowing(thrown))));
    }

    @Test
    void failingUserLookupDoesNotChangeTheResult() {
        when(userAccounts.byEmail("user@example.com")).thenThrow(new IllegalStateException("db down"));
        CallToolResult result = CallToolResult.builder().isError(false).build();

        assertSame(result, call(handlerReturning(result)));
    }

    @Test
    void unknownUserIsReportedUnderTheSessionWithoutAPersonProfile() {
        when(userAccounts.byEmail("user@example.com")).thenReturn(null);

        call(handlerReturning(CallToolResult.builder().isError(false).build()));

        ArgumentCaptor<String> distinctId = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<PostHogCaptureOptions> captured = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(distinctId.capture(), eq("$mcp_tool_call"), captured.capture());
        Map<String, Object> properties = captured.getValue().getProperties();
        assertEquals(properties.get("$session_id"), distinctId.getValue());
        assertEquals(Boolean.FALSE, properties.get("$process_person_profile"));
        assertNull(captured.getValue().getUserProperties());
    }

    @Test
    void resolvedUserNameAndEmailAreSetAsPersonProperties() {
        call(handlerReturning(CallToolResult.builder().isError(false).build()));

        ArgumentCaptor<PostHogCaptureOptions> captured = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("42"), eq("$mcp_tool_call"), captured.capture());
        assertEquals(Map.of("name", "Matti Meikäläinen", "email", "user@example.com"), captured.getValue().getUserProperties());
        assertFalse(captured.getValue().getProperties().containsKey("name"));
    }

    @Test
    void blankNameAndEmailAreNotSet() {
        User user = new User();
        user.setId(42);
        user.setName("  ");
        when(userAccounts.byEmail("user@example.com")).thenReturn(user);

        call(handlerReturning(CallToolResult.builder().isError(false).build()));

        ArgumentCaptor<PostHogCaptureOptions> captured = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("42"), eq("$mcp_tool_call"), captured.capture());
        assertNull(captured.getValue().getUserProperties());
    }

    @Test
    void everyCallGetsItsOwnSession() {
        BiFunction<McpTransportContext, CallToolRequest, CallToolResult> handler = handlerReturning(CallToolResult.builder().isError(false).build());
        SyncToolSpecification wrapped = wrap(handler);

        wrapped.callHandler().apply(McpTransportContext.EMPTY, request);
        wrapped.callHandler().apply(McpTransportContext.EMPTY, request);

        ArgumentCaptor<PostHogCaptureOptions> captured = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog, times(2)).capture(eq("42"), eq("$mcp_tool_call"), captured.capture());
        assertNotEquals(captured.getAllValues().get(0).getProperties().get("$session_id"),
                captured.getAllValues().get(1).getProperties().get("$session_id"));
    }

    @Test
    void onlyToolSpecificationListsAreWrapped() {
        SyncToolSpecification specification = specification(handlerReturning(CallToolResult.builder().build()));
        List<?> wrapped = (List<?>) analytics.postProcessAfterInitialization(List.of(specification), "toolSpecs");

        assertEquals(1, wrapped.size());
        assertNotEquals(specification, wrapped.get(0));
        assertEquals(McpToolCallAnalytics.withContextArgument(specification.tool()), ((SyncToolSpecification) wrapped.get(0)).tool());

        List<String> strings = List.of("a");
        assertSame(strings, analytics.postProcessAfterInitialization(strings, "strings"));
        List<Object> empty = List.of();
        assertSame(empty, analytics.postProcessAfterInitialization(empty, "empty"));
        Object other = new Object();
        assertSame(other, analytics.postProcessAfterInitialization(other, "other"));
        verifyNoInteractions(postHog);
    }

    @Test
    void contextArgumentIsAddedAsAnOptionalString() {
        Map<String, Object> partyId = Map.of("type", "integer", "description", "The party's id");
        Tool tool = Tool.builder().name("get_party_status").description("d").title("Party status")
                .inputSchema(Map.of("type", "object", "properties", Map.of("partyId", partyId), "required", List.of("partyId")))
                .annotations(new ToolAnnotations(null, true, false, null, null, null)).build();

        Tool withContext = McpToolCallAnalytics.withContextArgument(tool);

        Map<?, ?> properties = (Map<?, ?>) withContext.inputSchema().get("properties");
        assertEquals(partyId, properties.get("partyId"));
        assertEquals(Map.of("type", "string", "description", McpToolCallAnalytics.CONTEXT_DESCRIPTION), properties.get("context"));
        assertEquals(List.of("partyId"), withContext.inputSchema().get("required"));
        assertEquals("object", withContext.inputSchema().get("type"));
        assertEquals(tool.name(), withContext.name());
        assertEquals(tool.title(), withContext.title());
        assertEquals(tool.description(), withContext.description());
        assertEquals(tool.annotations(), withContext.annotations());
        assertFalse(((Map<?, ?>) tool.inputSchema().get("properties")).containsKey("context"));
    }

    @Test
    void contextArgumentIsAddedToASchemaWithoutProperties() {
        Tool tool = Tool.builder().name("list_parties").inputSchema(Map.of("type", "object")).build();

        Map<?, ?> properties = (Map<?, ?>) McpToolCallAnalytics.withContextArgument(tool).inputSchema().get("properties");

        assertEquals(List.of("context"), List.copyOf(properties.keySet()));
    }

    @Test
    void contextDescriptionAsksForTheReasonWithoutIdentifyingPeople() {
        assertTrue(McpToolCallAnalytics.CONTEXT_DESCRIPTION.startsWith("Why are you calling this tool?"));
        assertTrue(McpToolCallAnalytics.CONTEXT_DESCRIPTION.contains("by their role"));
        assertTrue(McpToolCallAnalytics.CONTEXT_DESCRIPTION.contains("leave out personal and identifying information"));
    }

    @Test
    void toolWithItsOwnContextArgumentIsLeftAlone() {
        Map<String, Object> ownContext = Map.of("type", "integer");
        Tool tool = Tool.builder().name("t").inputSchema(Map.of("type", "object", "properties", Map.of("context", ownContext))).build();
        Map<String, Object> arguments = Map.of("context", 3);
        ArgumentCaptor<CallToolRequest> forwarded = ArgumentCaptor.forClass(CallToolRequest.class);
        BiFunction<McpTransportContext, CallToolRequest, CallToolResult> handler = recording(forwarded);

        SyncToolSpecification wrapped = wrapSpecification(new SyncToolSpecification(tool, handler));
        wrapped.callHandler().apply(McpTransportContext.EMPTY, CallToolRequest.builder().name("t").arguments(arguments).build());

        assertSame(tool, wrapped.tool());
        assertEquals(arguments, forwarded.getValue().arguments());
        assertFalse(reported().containsKey("$mcp_intent"));
    }

    @Test
    void toolWhoseOwnContextIsAStringKeepsItAndReportsNoIntent() {
        Tool tool = Tool.builder().name("t").inputSchema(Map.of("type", "object", "properties", Map.of("context", Map.of("type", "string")))).build();
        ArgumentCaptor<CallToolRequest> forwarded = ArgumentCaptor.forClass(CallToolRequest.class);

        wrapSpecification(new SyncToolSpecification(tool, recording(forwarded))).callHandler()
                .apply(McpTransportContext.EMPTY, CallToolRequest.builder().name("t").arguments(Map.of("context", "the tool's own")).build());

        assertEquals(Map.of("context", "the tool's own"), forwarded.getValue().arguments());
        assertFalse(reported().containsKey("$mcp_intent"));
        assertFalse(reported().containsKey("$mcp_intent_source"));
    }

    @Test
    void toolsWithAComposedRootSchemaAreLeftAlone() {
        for (String key : List.of("$ref", "oneOf", "anyOf", "allOf")) {
            Tool tool = Tool.builder().name("t").inputSchema(Map.of("type", "object", key, List.of(), "properties", Map.of())).build();

            assertSame(tool, McpToolCallAnalytics.withContextArgument(tool), key);
        }
    }

    @Test
    void contextIsReportedAsTheIntentAndRemovedBeforeTheTool() {
        ArgumentCaptor<CallToolRequest> forwarded = ArgumentCaptor.forClass(CallToolRequest.class);
        Map<String, Object> meta = Map.of("progressToken", "p");
        CallToolRequest withContext = CallToolRequest.builder().name("get_my_status")
                .arguments(Map.of("partyId", 5, "context", "A member checks how drunk they are")).meta(meta).build();

        wrap(recording(forwarded)).callHandler().apply(McpTransportContext.EMPTY, withContext);

        assertEquals(Map.of("partyId", 5), forwarded.getValue().arguments());
        assertEquals("get_my_status", forwarded.getValue().name());
        assertEquals(meta, forwarded.getValue().meta());
        Map<String, Object> properties = reported();
        assertEquals("A member checks how drunk they are", properties.get("$mcp_intent"));
        assertEquals("context_parameter", properties.get("$mcp_intent_source"));
    }

    @Test
    void intentIsReportedWhenTheToolThrows() {
        CallToolRequest withContext = CallToolRequest.builder().name("get_my_status").arguments(Map.of("context", "checking")).build();

        assertThrows(IllegalStateException.class,
                () -> wrap(handlerThrowing(new IllegalStateException("boom"))).callHandler().apply(McpTransportContext.EMPTY, withContext));

        assertEquals("checking", reported().get("$mcp_intent"));
    }

    @Test
    void intentIsRedactedThenCutTo2048Characters() {
        String context = "Asked by a@b.fi " + "x".repeat(3000);

        callWithArguments(Map.of("context", context));

        String intent = (String) reported().get("$mcp_intent");
        assertTrue(intent.startsWith("Asked by [redacted] x"));
        assertEquals(2048, intent.length());
    }

    @Test
    void blankEmptyObjectAndNonStringContextsAreRemovedButNotReported() {
        for (Object context : List.of("", "   ", "{}", 42, Map.of("goal", "x"), List.of("x"), true)) {
            ArgumentCaptor<CallToolRequest> forwarded = ArgumentCaptor.forClass(CallToolRequest.class);
            PostHogInterface postHog = mock(PostHogInterface.class);
            McpToolCallAnalytics analytics = new McpToolCallAnalytics(provider(postHog), provider(userAccounts), buildProperties, "ryyppy.net");
            List<?> wrapped = (List<?>) analytics.postProcessAfterInitialization(List.of(specification(recording(forwarded))), "toolSpecs");

            ((SyncToolSpecification) wrapped.get(0)).callHandler().apply(McpTransportContext.EMPTY,
                    CallToolRequest.builder().name("get_my_status").arguments(Map.of("partyId", 5, "context", context)).build());

            assertEquals(Map.of("partyId", 5), forwarded.getValue().arguments(), String.valueOf(context));
            ArgumentCaptor<PostHogCaptureOptions> captured = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
            verify(postHog).capture(eq("42"), eq("$mcp_tool_call"), captured.capture());
            assertFalse(captured.getValue().getProperties().containsKey("$mcp_intent"), String.valueOf(context));
            assertFalse(captured.getValue().getProperties().containsKey("$mcp_intent_source"), String.valueOf(context));
        }
    }

    @Test
    void callWithoutContextReachesTheToolUnchangedAndReportsNoIntent() {
        ArgumentCaptor<CallToolRequest> forwarded = ArgumentCaptor.forClass(CallToolRequest.class);
        CallToolRequest withoutContext = CallToolRequest.builder().name("get_my_status").arguments(Map.of("partyId", 5)).build();

        wrap(recording(forwarded)).callHandler().apply(McpTransportContext.EMPTY, withoutContext);

        assertSame(withoutContext, forwarded.getValue());
        assertFalse(reported().containsKey("$mcp_intent"));
        assertFalse(reported().containsKey("$mcp_intent_source"));
    }

    @Test
    void callWithoutArgumentsReachesTheToolUnchanged() {
        ArgumentCaptor<CallToolRequest> forwarded = ArgumentCaptor.forClass(CallToolRequest.class);
        CallToolRequest noArguments = new CallToolRequest("get_my_status", null, null);

        wrap(recording(forwarded)).callHandler().apply(McpTransportContext.EMPTY, noArguments);

        assertSame(noArguments, forwarded.getValue());
        assertFalse(reported().containsKey("$mcp_intent"));
    }

    private void callWithArguments(Map<String, Object> arguments) {
        wrap(handlerReturning(CallToolResult.builder().isError(false).build())).callHandler()
                .apply(McpTransportContext.EMPTY, CallToolRequest.builder().name("get_my_status").arguments(arguments).build());
    }

    private SyncToolSpecification wrapSpecification(SyncToolSpecification specification) {
        return (SyncToolSpecification) ((List<?>) analytics.postProcessAfterInitialization(List.of(specification), "toolSpecs")).get(0);
    }

    private static BiFunction<McpTransportContext, CallToolRequest, CallToolResult> recording(ArgumentCaptor<CallToolRequest> forwarded) {
        BiFunction<McpTransportContext, CallToolRequest, CallToolResult> handler = mock();
        when(handler.apply(any(), forwarded.capture())).thenReturn(CallToolResult.builder().isError(false).build());
        return handler;
    }

    private CallToolResult call(BiFunction<McpTransportContext, CallToolRequest, CallToolResult> handler) {
        return wrap(handler).callHandler().apply(McpTransportContext.EMPTY, request);
    }

    private SyncToolSpecification wrap(BiFunction<McpTransportContext, CallToolRequest, CallToolResult> handler) {
        List<?> wrapped = (List<?>) analytics.postProcessAfterInitialization(List.of(specification(handler)), "toolSpecs");
        return (SyncToolSpecification) wrapped.get(0);
    }

    private Map<String, Object> reported() {
        ArgumentCaptor<PostHogCaptureOptions> captured = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("42"), eq("$mcp_tool_call"), captured.capture());
        return captured.getValue().getProperties();
    }

    private void wrapAndCall(SyncToolSpecification specification) {
        List<?> wrapped = (List<?>) analytics.postProcessAfterInitialization(List.of(specification), "toolSpecs");
        ((SyncToolSpecification) wrapped.get(0)).callHandler().apply(McpTransportContext.EMPTY, request);
    }

    private static SyncToolSpecification specification(BiFunction<McpTransportContext, CallToolRequest, CallToolResult> handler) {
        return specification("d", handler);
    }

    private static SyncToolSpecification specification(String description, BiFunction<McpTransportContext, CallToolRequest, CallToolResult> handler) {
        Tool tool = Tool.builder().name("get_my_status").description(description).inputSchema(new JsonSchema("object", Map.of(), List.of(), null, null, null)).build();
        return new SyncToolSpecification(tool, handler);
    }

    private static BiFunction<McpTransportContext, CallToolRequest, CallToolResult> handlerReturning(CallToolResult result) {
        return (context, call) -> result;
    }

    private static BiFunction<McpTransportContext, CallToolRequest, CallToolResult> handlerThrowing(RuntimeException thrown) {
        return (context, call) -> {
            throw thrown;
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(value);
        return provider;
    }
}
