package drinkcounter.web;

import drinkcounter.UserAccounts;
import drinkcounter.authentication.CustomOAuth2UserService;
import drinkcounter.authentication.UserDetailsServiceImpl;
import drinkcounter.authentication.relay.RelayAwareAuthenticationSuccessHandler;
import drinkcounter.web.controllers.DefaultController;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.autoconfigure.web.servlet.PathRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class WebSecurityConfiguration {

    private final UserAccounts userAccounts;
    private final CustomOAuth2UserService customOAuth2UserService;
    private final OidcUserService oidcUserService;
    private final RelayAwareAuthenticationSuccessHandler relayAwareAuthenticationSuccessHandler;

    @Autowired
    public WebSecurityConfiguration(
            UserAccounts userAccounts,
            CustomOAuth2UserService customOAuth2UserService,
            OidcUserService oidcUserService,
            RelayAwareAuthenticationSuccessHandler relayAwareAuthenticationSuccessHandler) {
        this.userAccounts = userAccounts;
        this.customOAuth2UserService = customOAuth2UserService;
        this.oidcUserService = oidcUserService;
        this.relayAwareAuthenticationSuccessHandler = relayAwareAuthenticationSuccessHandler;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .formLogin(form -> form
                .loginPage("/ui/login")
                .loginProcessingUrl("/login")
                .defaultSuccessUrl(DefaultController.APP_ROOT)
                .permitAll()
            )
            .logout(logout -> logout
                .permitAll()
            )
            .csrf(csrf -> csrf
                .spa()
                // The passphrase in the URL authenticates these, not the session.
                .ignoringRequestMatchers("/API/passphrase/**")
                // Google posts the sign-in form itself; GoogleOneTapController checks its g_csrf_token.
                .ignoringRequestMatchers("/api/auth/google/one-tap")
            )
            .authorizeHttpRequests(authorize -> {
                authorize
                    .dispatcherTypeMatchers(DispatcherType.FORWARD, DispatcherType.ERROR).permitAll()
                    .requestMatchers(PathRequest.toStaticResources().atCommonLocations()).permitAll()
                    .requestMatchers(
                        "/login",
                        "/ui/login",
                        "/ui/privacy",
                        "/ui/terms",
                        "/ui/mcp",
                        "/static/**",
                        "/ui/newuser",
                        "/ui/addUser",
                        "/ui/checkEmail*",
                        "/ui/timezone/*",
                        "/join/*",
                        "/app/css/**",
                        "/app/js/**",
                        "/sw.js",
                        "/apple-touch-icon.png",
                        "/apple-touch-icon-precomposed.png",
                        "/API/passphrase/**",
                        "/oauth2/**",
                        "/api/auth/google/one-tap",
                        "/api/auth/relay/**",
                        "/actuator/health"
                    ).permitAll()
                    .anyRequest().authenticated();
            })
            .oauth2Login(oauth2 -> oauth2
                .loginPage("/ui/login")
                .userInfoEndpoint(userInfo -> userInfo
                    .oidcUserService(oidcUserService)
                    .userService(customOAuth2UserService)
                )
                .successHandler(relayAwareAuthenticationSuccessHandler)
            );

        return http.build();
    }

    @Bean
    public UserDetailsService userDetailsService() {
        return new UserDetailsServiceImpl(userAccounts);
    }

    @Bean
    public BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
