package drinkcounter.web;

import com.posthog.server.PostHog;
import drinkcounter.InvitationSuggestions;
import drinkcounter.NearbyParties;
import drinkcounter.PartyDeletion;
import drinkcounter.PartyJoinLinks;
import drinkcounter.PartyLocationInvites;
import drinkcounter.PartyRoster;
import drinkcounter.DrinkLog;
import drinkcounter.PassphraseLogin;
import drinkcounter.Promilles;
import drinkcounter.UserAccounts;
import drinkcounter.authentication.CustomOAuth2UserService;
import drinkcounter.authentication.GoogleIdentityLinkingService;
import drinkcounter.authentication.PartyAccess;
import drinkcounter.authentication.SignInDestination;
import drinkcounter.authentication.relay.AuthRelayTokenService;
import drinkcounter.authentication.relay.RelayAwareAuthenticationSuccessHandler;
import drinkcounter.mcp.McpConsentRequests;
import drinkcounter.repository.DrinkRepository;
import drinkcounter.repository.PartyRepository;
import drinkcounter.web.controllers.api.v2.OwnDrinks;
import io.micrometer.tracing.Tracer;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Web-layer test of every controller behind the app's security filter chain, with the services
 * mocked. All controller tests share this one configuration so they share one Spring context;
 * a test that declares its own {@code @MockitoBean} or narrows {@code @WebMvcTest} starts another.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@WebMvcTest
@Import({WebSecurityConfiguration.class, CsrfTokenConfiguration.class, SoundManifest.class, PartyAccess.class, Promilles.class, OwnDrinks.class, SignInDestination.class})
@MockitoBean(types = {
        PartyRoster.class,
        PartyDeletion.class,
        PartyJoinLinks.class,
        PartyLocationInvites.class,
        NearbyParties.class,
        InvitationSuggestions.class,
        DrinkLog.class,
        PartyRepository.class,
        DrinkRepository.class,
        UserAccounts.class,
        PassphraseLogin.class,
        GoogleIdentityLinkingService.class,
        AuthRelayTokenService.class,
        CustomOAuth2UserService.class,
        OidcUserService.class,
        ClientRegistrationRepository.class,
        RelayAwareAuthenticationSuccessHandler.class,
        JdbcOperations.class,
        McpConsentRequests.class,
        PostHog.class,
        Tracer.class
})
public @interface ControllerWebTest {
}
