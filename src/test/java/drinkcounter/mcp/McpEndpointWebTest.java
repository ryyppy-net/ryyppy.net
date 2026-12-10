package drinkcounter.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import drinkcounter.DrinkLog;
import drinkcounter.InvitationSuggestions;
import drinkcounter.NearbyParties;
import drinkcounter.PartyDeletion;
import drinkcounter.PartyJoinLinks;
import drinkcounter.PartyLocationInvites;
import drinkcounter.Position;
import drinkcounter.PartyRoster;
import drinkcounter.UserAccounts;
import drinkcounter.model.Drink;
import drinkcounter.model.Party;
import drinkcounter.model.PartyJoinLink;
import drinkcounter.model.PartyLocationInvite;
import drinkcounter.model.User;
import drinkcounter.posthog.McpToolCallAnalytics;
import drinkcounter.repository.PartyRepository;
import drinkcounter.web.ControllerWebTest;
import com.posthog.server.PostHogCaptureOptions;
import com.posthog.server.PostHogInterface;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The MCP server and its authorization server, behind the real security filter chains. */
@ControllerWebTest
@TestPropertySource(properties = {
        "spring.ai.mcp.server.protocol=STATELESS",
        "spring.security.oauth2.authorizationserver.issuer=http://localhost"
})
@Import({McpSecurityConfiguration.class, McpErrorSerializer.class, McpToolCallAnalytics.class, PropertySourcesPlaceholderConfigurer.class, PartyTools.class, StatusTools.class, DrinkTools.class})
@ImportAutoConfiguration(classes = {
        org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet.OAuth2AuthorizationServerAutoConfiguration.class,
        org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet.OAuth2AuthorizationServerJwtAutoConfiguration.class,
        org.springframework.ai.mcp.server.common.autoconfigure.McpServerJsonMapperAutoConfiguration.class,
        org.springframework.ai.mcp.server.common.autoconfigure.McpServerStatelessAutoConfiguration.class,
        org.springframework.ai.mcp.server.common.autoconfigure.StatelessToolCallbackConverterAutoConfiguration.class,
        org.springframework.ai.mcp.server.common.autoconfigure.annotations.StatelessServerSpecificationFactoryAutoConfiguration.class,
        org.springframework.ai.mcp.server.common.autoconfigure.annotations.McpServerAnnotationScannerAutoConfiguration.class,
        org.springframework.ai.mcp.server.webmvc.autoconfigure.McpServerStatelessWebMvcAutoConfiguration.class
})
class McpEndpointWebTest {

    private static final String JSON_RPC_LIST_TOOLS = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";
    private static final String JSON_AND_SSE = "application/json, text/event-stream";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    UserAccounts userAccounts;

    @Autowired
    PartyRoster partyRoster;

    @Autowired
    PartyRepository partyRepository;

    @Autowired
    DrinkLog drinkLog;

    @Autowired
    InvitationSuggestions invitationSuggestions;

    @Autowired
    PartyJoinLinks joinLinks;

    @Autowired
    PartyLocationInvites locationInvites;

    @Autowired
    NearbyParties nearbyParties;

    @Autowired
    PartyDeletion partyDeletion;

    @Autowired
    PostHogInterface postHog;

    @Test
    void authorizationServerAcceptsClientsWithoutASecret() throws Exception {
        mockMvc.perform(get("/.well-known/oauth-authorization-server"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token_endpoint_auth_methods_supported", hasItem("none")))
                .andExpect(jsonPath("$.client_id_metadata_document_supported").value(true));
    }

    @Test
    void protectedResourceNamesTheMcpScope() throws Exception {
        mockMvc.perform(get("/.well-known/oauth-protected-resource/mcp"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scopes_supported", hasItem("mcp")))
                .andExpect(jsonPath("$.authorization_servers", hasItem("http://localhost")))
                .andExpect(jsonPath("$.resource_name").value("Spring MCP Resource Server"));
    }

    @Test
    void aRequestWithoutATokenGetsTheChallengeThatStartsSignIn() throws Exception {
        mockMvc.perform(post("/mcp").contentType(MediaType.APPLICATION_JSON).header("Accept", JSON_AND_SSE)
                        .content(JSON_RPC_LIST_TOOLS))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate",
                        containsString("resource_metadata=http://localhost/.well-known/oauth-protected-resource/mcp")));
    }

    @Test
    void theSessionCookieAloneDoesNotSignInToMcp() throws Exception {
        mockMvc.perform(post("/mcp").session(signedInSession())
                        .contentType(MediaType.APPLICATION_JSON).header("Accept", JSON_AND_SSE).content(JSON_RPC_LIST_TOOLS))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", containsString("resource_metadata=")));
    }

    @Test
    void theTokenSignsInEvenWhenASessionIsPresent() throws Exception {
        mockMvc.perform(post("/mcp").session(signedInSession()).with(jwt().jwt(jwt -> jwt.subject("matti@example.com")))
                        .contentType(MediaType.APPLICATION_JSON).header("Accept", JSON_AND_SSE).content(JSON_RPC_LIST_TOOLS))
                .andExpect(status().isOk());
    }

    @Test
    void aRequestToMcpCreatesNoSession() throws Exception {
        MockHttpServletRequest request = mockMvc.perform(post("/mcp").with(jwt().jwt(jwt -> jwt.subject("matti@example.com")))
                        .contentType(MediaType.APPLICATION_JSON).header("Accept", JSON_AND_SSE).content(JSON_RPC_LIST_TOOLS))
                .andExpect(status().isOk())
                .andReturn().getRequest();

        assertThat(request.getSession(false)).isNull();
    }

    private static MockHttpSession signedInSession() {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "matti@example.com", null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        return session;
    }

    @Test
    void listPartiesIsMarkedReadOnly() throws Exception {
        when(userAccounts.byEmail("matti@example.com")).thenReturn(new User());

        mockMvc.perform(post("/mcp").with(jwt().jwt(jwt -> jwt.subject("matti@example.com")))
                        .contentType(MediaType.APPLICATION_JSON).header("Accept", JSON_AND_SSE).content(JSON_RPC_LIST_TOOLS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.tools[?(@.name=='list_parties')].annotations.readOnlyHint").value(true))
                .andExpect(jsonPath("$.result.tools[?(@.name=='list_parties')].annotations.destructiveHint").value(false));
    }

    @Test
    void readToolsAreMarkedReadOnly() throws Exception {
        mockMvc.perform(post("/mcp").with(jwt().jwt(jwt -> jwt.subject("matti@example.com")))
                        .contentType(MediaType.APPLICATION_JSON).header("Accept", JSON_AND_SSE).content(JSON_RPC_LIST_TOOLS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.tools[?(@.name=='get_my_status')].annotations.readOnlyHint").value(true))
                .andExpect(jsonPath("$.result.tools[?(@.name=='list_my_drinks')].annotations.readOnlyHint").value(true))
                .andExpect(jsonPath("$.result.tools[?(@.name=='get_party_status')].annotations.readOnlyHint").value(true));
    }

    @Test
    void everyToolCallIsReportedToPostHogAsTheSignedInUser() throws Exception {
        signedInAs(7);
        when(partyRepository.countUserParticipations(5, 7)).thenReturn(0L);

        mockMvc.perform(callTool("get_party_status", "{\"partyId\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true));

        ArgumentCaptor<PostHogCaptureOptions> captured = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("7"), eq("$mcp_tool_call"), captured.capture());
        assertThat(captured.getValue().getProperties())
                .containsEntry("$mcp_tool_name", "get_party_status")
                .containsEntry("$mcp_source", "posthog_mcp_analytics")
                .containsEntry("$mcp_server_name", "ryyppy.net")
                .containsEntry("$mcp_is_error", true);
        assertThat(captured.getValue().getUserProperties())
                .containsOnly(entry("name", "Matti Meikäläinen"), entry("email", "matti@example.com"));
    }

    @Test
    void toolCallReportsTheClientHeadersAndToolDescription() throws Exception {
        signedInAs(7);
        when(partyRepository.countUserParticipations(5, 7)).thenReturn(0L);

        mockMvc.perform(callTool("get_party_status", "{\"partyId\":5}")
                        .header("User-Agent", "claude-code/2.0 (cli)")
                        .header("X-Anthropic-Client", "claude-desktop"))
                .andExpect(status().isOk());

        ArgumentCaptor<PostHogCaptureOptions> captured = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("7"), eq("$mcp_tool_call"), captured.capture());
        assertThat(captured.getValue().getProperties())
                .containsEntry("$mcp_client_user_agent", "claude-code/2.0 (cli)")
                .containsEntry("$mcp_vendor_client", "claude-desktop")
                .hasEntrySatisfying("$mcp_tool_description", description -> assertThat(description.toString()).isNotBlank());
    }

    @Test
    void toolCallWithoutClientHeadersReportsNone() throws Exception {
        signedInAs(7);
        when(partyRepository.countUserParticipations(5, 7)).thenReturn(0L);

        mockMvc.perform(callTool("get_party_status", "{\"partyId\":5}"))
                .andExpect(status().isOk());

        ArgumentCaptor<PostHogCaptureOptions> captured = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("7"), eq("$mcp_tool_call"), captured.capture());
        assertThat(captured.getValue().getProperties())
                .doesNotContainKeys("$mcp_client_user_agent", "$mcp_vendor_client");
    }

    @Test
    void everyToolOffersAnOptionalContextArgument() throws Exception {
        mockMvc.perform(post("/mcp").with(jwt().jwt(jwt -> jwt.subject("matti@example.com")))
                        .contentType(MediaType.APPLICATION_JSON).header("Accept", JSON_AND_SSE).content(JSON_RPC_LIST_TOOLS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.tools").isNotEmpty())
                .andExpect(jsonPath("$.result.tools[?(!@.inputSchema.properties.context)]").isEmpty())
                .andExpect(jsonPath("$.result.tools[?(@.inputSchema.properties.context.type != 'string')]").isEmpty())
                .andExpect(jsonPath("$.result.tools[?(@.inputSchema.required && 'context' in @.inputSchema.required)]").isEmpty())
                .andExpect(jsonPath("$.result.tools[?(@.name=='get_party_status')].inputSchema.properties.context.description",
                        hasItem(containsString("Why are you calling this tool?"))));
    }

    @Test
    void theContextOfAToolCallIsReportedAsTheIntentAndNeverReachesTheTool() throws Exception {
        signedInAs(7);
        when(partyRepository.countUserParticipations(3, 7)).thenReturn(1L);
        when(partyRepository.countUserParticipations(3, 8)).thenReturn(1L);
        Drink drink = new Drink();
        drink.setId(41);
        drink.setTimeStamp(Instant.parse("2026-11-15T20:00:00Z"));
        drink.setAlcohol(12f);
        when(drinkLog.recordInParty(eq(3), eq(8), any(), eq(12f))).thenReturn(drink);

        mockMvc.perform(callTool("log_drink", "{\"partyId\":3,\"userId\":8,"
                        + "\"context\":\"A member logs a beer for a party mate, who wrote from liisa@example.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("\"id\":41")));

        verify(drinkLog).recordInParty(eq(3), eq(8), any(), eq(12f));
        ArgumentCaptor<PostHogCaptureOptions> captured = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("7"), eq("$mcp_tool_call"), captured.capture());
        assertThat(captured.getValue().getProperties())
                .containsEntry("$mcp_tool_name", "log_drink")
                .containsEntry("$mcp_is_error", false)
                .containsEntry("$mcp_intent", "A member logs a beer for a party mate, who wrote from [redacted]")
                .containsEntry("$mcp_intent_source", "context_parameter");
    }

    @Test
    void aToolCallWithoutContextReportsNoIntent() throws Exception {
        signedInAs(7);
        when(partyRepository.countUserParticipations(5, 7)).thenReturn(0L);

        mockMvc.perform(callTool("get_party_status", "{\"partyId\":5,\"context\":\"  \"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<PostHogCaptureOptions> captured = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("7"), eq("$mcp_tool_call"), captured.capture());
        assertThat(captured.getValue().getProperties()).doesNotContainKeys("$mcp_intent", "$mcp_intent_source");
    }

    @Test
    void aMemberReadsThePartyStatus() throws Exception {
        signedInAs(7);
        when(partyRepository.countUserParticipations(5, 7)).thenReturn(1L);
        Party party = new Party();
        party.setId(5);
        party.setName("Sauna night");
        party.setStartTime(Instant.parse("2026-01-01T18:00:00Z"));
        party.setEndTime(Instant.parse("2026-01-02T18:00:00Z"));
        when(partyRoster.get(5)).thenReturn(party);
        when(partyRoster.members(5)).thenReturn(List.of());

        mockMvc.perform(callTool("get_party_status", "{\"partyId\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andExpect(jsonPath("$.result.content[0].text", containsString("Sauna night")));
    }

    @Test
    void anOutsiderGetsAToolErrorAndNothingOfThePartyIsRead() throws Exception {
        signedInAs(7);
        when(partyRepository.countUserParticipations(5, 7)).thenReturn(0L);

        mockMvc.perform(callTool("get_party_status", "{\"partyId\":5}"))
                .andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(content().string(not(containsString("Sauna night"))));

        verifyNoInteractions(partyRoster);
    }

    @Test
    void partyToolsAreAnnotatedByWhatTheyDo() throws Exception {
        mockMvc.perform(post("/mcp").with(jwt().jwt(jwt -> jwt.subject("matti@example.com")))
                        .contentType(MediaType.APPLICATION_JSON).header("Accept", JSON_AND_SSE).content(JSON_RPC_LIST_TOOLS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.tools[?(@.name=='start_party')].annotations.readOnlyHint").value(false))
                .andExpect(jsonPath("$.result.tools[?(@.name=='start_party')].annotations.destructiveHint").value(false))
                .andExpect(jsonPath("$.result.tools[?(@.name=='invite_to_party')].annotations.readOnlyHint").value(false))
                .andExpect(jsonPath("$.result.tools[?(@.name=='invite_to_party')].annotations.destructiveHint").value(false))
                .andExpect(jsonPath("$.result.tools[?(@.name=='get_party_invite')].annotations.readOnlyHint").value(false))
                .andExpect(jsonPath("$.result.tools[?(@.name=='get_party_invite')].annotations.destructiveHint").value(true))
                .andExpect(jsonPath("$.result.tools[?(@.name=='join_party')].annotations.readOnlyHint").value(false))
                .andExpect(jsonPath("$.result.tools[?(@.name=='join_party')].annotations.destructiveHint").value(false))
                .andExpect(jsonPath("$.result.tools[?(@.name=='join_party')].annotations.idempotentHint").value(true))
                .andExpect(jsonPath("$.result.tools[?(@.name=='find_nearby_parties')].annotations.readOnlyHint").value(true))
                .andExpect(jsonPath("$.result.tools[?(@.name=='update_party')].annotations.readOnlyHint").value(false))
                .andExpect(jsonPath("$.result.tools[?(@.name=='update_party')].annotations.destructiveHint").value(true))
                .andExpect(jsonPath("$.result.tools[?(@.name=='remove_participant')].annotations.destructiveHint").value(true))
                .andExpect(jsonPath("$.result.tools[?(@.name=='delete_party')].annotations.readOnlyHint").value(false))
                .andExpect(jsonPath("$.result.tools[?(@.name=='delete_party')].annotations.destructiveHint").value(true))
                .andExpect(jsonPath("$.result.tools[?(@.name=='suggest_invitees')]").isEmpty())
                .andExpect(jsonPath("$.result.tools[?(@.name=='invite_friend')]").isEmpty())
                .andExpect(jsonPath("$.result.tools[?(@.name=='add_user_by_email')]").isEmpty())
                .andExpect(jsonPath("$.result.tools[?(@.name=='get_join_link')]").isEmpty())
                .andExpect(jsonPath("$.result.tools[?(@.name=='create_join_link')]").isEmpty());
    }

    @Test
    void anOutsiderCanDoNothingWithAPartyThroughThePartyTools() throws Exception {
        signedInAs(7);
        when(partyRepository.countUserParticipations(5, 7)).thenReturn(0L);
        when(partyRepository.countUserParticipations(5, 8)).thenReturn(1L);

        mockMvc.perform(callTool("invite_to_party", "{\"partyId\":5,\"people\":[{\"name\":\"Liisa\"},"
                        + "{\"email\":\"make@example.com\"},{\"name\":\"Veli\",\"sex\":\"MALE\",\"weight\":80}]}"))
                .andExpect(jsonPath("$.result.isError").value(true));
        mockMvc.perform(callTool("get_party_invite", "{\"partyId\":5}"))
                .andExpect(jsonPath("$.result.isError").value(true));
        mockMvc.perform(callTool("get_party_invite", "{\"partyId\":5,\"replaceLink\":true}"))
                .andExpect(jsonPath("$.result.isError").value(true));
        mockMvc.perform(callTool("update_party", "{\"partyId\":5,\"days\":2}"))
                .andExpect(jsonPath("$.result.isError").value(true));
        mockMvc.perform(callTool("update_party", "{\"partyId\":5,\"stopLocationInvite\":true}"))
                .andExpect(jsonPath("$.result.isError").value(true));
        mockMvc.perform(callTool("update_party", "{\"partyId\":5,\"name\":\"Mökki\"}"))
                .andExpect(jsonPath("$.result.isError").value(true));
        mockMvc.perform(callTool("remove_participant", "{\"partyId\":5,\"userId\":8}"))
                .andExpect(jsonPath("$.result.isError").value(true));
        mockMvc.perform(callTool("delete_party", "{\"partyId\":5,\"confirm\":true}"))
                .andExpect(jsonPath("$.result.isError").value(true));

        verifyNoInteractions(partyRoster, invitationSuggestions, joinLinks, locationInvites, nearbyParties, partyDeletion);
        verify(userAccounts, never()).add(any());
    }

    @Test
    void aMemberGetsTheJoinLinkAndTheLocationInvite() throws Exception {
        signedInAs(7);
        when(partyRepository.countUserParticipations(5, 7)).thenReturn(1L);
        PartyJoinLink link = new PartyJoinLink();
        link.setPartyId(5);
        link.setToken("fresh");
        link.setCreatedAt(Instant.parse("2026-11-15T20:00:00Z"));
        when(joinLinks.current(5)).thenReturn(Optional.of(link));
        Party party = new Party();
        party.setId(5);
        party.setName("Sauna night");
        party.setStartTime(Instant.parse("2026-01-01T18:00:00Z"));
        party.setEndTime(Instant.parse("2026-01-02T18:00:00Z"));
        when(partyRoster.get(5)).thenReturn(party);
        PartyLocationInvite place = new PartyLocationInvite();
        place.setLatitude(62.5);
        place.setLongitude(27.5);
        place.setRadiusM(400);
        when(locationInvites.current(5)).thenReturn(Optional.of(place));

        mockMvc.perform(callTool("get_party_invite", "{\"partyId\":5}"))
                .andExpect(jsonPath("$.result.isError").value(false))
                .andExpect(jsonPath("$.result.content[0].text", containsString("/join/fresh")))
                .andExpect(jsonPath("$.result.content[0].text", containsString("\"radiusM\":400")));
    }

    @Test
    void anyoneSignedInFindsNearbyPartiesAndAnInvalidPositionIsAToolError() throws Exception {
        signedInAs(7);
        when(nearbyParties.around(new Position(62.5, 27.5))).thenReturn(List.of());

        mockMvc.perform(callTool("find_nearby_parties", "{\"latitude\":62.5,\"longitude\":27.5}"))
                .andExpect(jsonPath("$.result.isError").value(false));
        mockMvc.perform(callTool("find_nearby_parties", "{\"latitude\":962.5,\"longitude\":27.5}"))
                .andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(content().string(not(containsString("962"))));
    }

    void drinkToolsAreWritesAndOnlyUndoIsDestructive() throws Exception {
        mockMvc.perform(post("/mcp").with(jwt().jwt(jwt -> jwt.subject("matti@example.com")))
                        .contentType(MediaType.APPLICATION_JSON).header("Accept", JSON_AND_SSE).content(JSON_RPC_LIST_TOOLS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.tools[?(@.name=='log_drink')].annotations.readOnlyHint").value(false))
                .andExpect(jsonPath("$.result.tools[?(@.name=='log_drink')].annotations.destructiveHint").value(false))
                .andExpect(jsonPath("$.result.tools[?(@.name=='correct_drink')].annotations.destructiveHint").value(false))
                .andExpect(jsonPath("$.result.tools[?(@.name=='undo_drink')].annotations.destructiveHint").value(true));
    }

    @Test
    void anOutsiderLogsNoDrinkForAPartyMemberThroughTheirParty() throws Exception {
        signedInAs(7);
        when(partyRepository.countUserParticipations(3, 7)).thenReturn(0L);
        when(partyRepository.countUserParticipations(3, 8)).thenReturn(1L);

        mockMvc.perform(callTool("log_drink", "{\"partyId\":3,\"userId\":8}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true));

        verifyNoInteractions(drinkLog);
    }

    @Test
    void aMemberLogsADrinkForAPartyMate() throws Exception {
        signedInAs(7);
        when(partyRepository.countUserParticipations(3, 7)).thenReturn(1L);
        when(partyRepository.countUserParticipations(3, 8)).thenReturn(1L);
        Drink drink = new Drink();
        drink.setId(41);
        drink.setTimeStamp(Instant.parse("2026-11-15T20:00:00Z"));
        drink.setAlcohol(12f);
        when(drinkLog.recordInParty(eq(3), eq(8), any(), eq(12f))).thenReturn(drink);

        mockMvc.perform(callTool("log_drink", "{\"partyId\":3,\"userId\":8}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("\"id\":41")))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("\"userId\":8")));
    }

    @Test
    void anOutsiderCorrectsAndUndoesNothingOfAPartyMate() throws Exception {
        signedInAs(7);
        when(partyRepository.countUserParticipations(3, 7)).thenReturn(0L);
        when(partyRepository.countUserParticipations(3, 8)).thenReturn(1L);

        mockMvc.perform(callTool("correct_drink", "{\"drinkId\":5,\"volumeMl\":500,\"alcoholPercent\":5,\"partyId\":3,\"userId\":8}"))
                .andExpect(jsonPath("$.result.isError").value(true));
        mockMvc.perform(callTool("undo_drink", "{\"drinkId\":5,\"partyId\":3,\"userId\":8}"))
                .andExpect(jsonPath("$.result.isError").value(true));

        verifyNoInteractions(drinkLog);
    }

    private void signedInAs(int userId) {
        User user = new User();
        user.setId(userId);
        user.setName("Matti Meikäläinen");
        user.setEmail("matti@example.com");
        user.setWeight(80);
        when(userAccounts.byEmail("matti@example.com")).thenReturn(user);
    }

    private static MockHttpServletRequestBuilder callTool(String name, String arguments) {
        return post("/mcp").with(jwt().jwt(jwt -> jwt.subject("matti@example.com")))
                .contentType(MediaType.APPLICATION_JSON).header("Accept", JSON_AND_SSE)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + name
                        + "\",\"arguments\":" + arguments + "}}");
    }

    @Test
    void rejectedRequestIsAJsonRpcErrorWithoutExceptionDetails() throws Exception {
        mockMvc.perform(post("/mcp").with(jwt().jwt(jwt -> jwt.subject("matti@example.com")))
                        .contentType(MediaType.APPLICATION_JSON).header("Accept", JSON_AND_SSE).content("{bad"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.jsonrpc").value("2.0"))
                .andExpect(jsonPath("$.error.code").value(-32600))
                .andExpect(jsonPath("$.error.message").value("Invalid message format"))
                .andExpect(jsonPath("$.stackTrace").doesNotExist())
                .andExpect(content().string(not(containsString("className"))));
    }
}
