package portal;

import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.*;
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler;
import org.springframework.security.oauth2.client.registration.*;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.core.oidc.user.OidcUserAuthority;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizedClientManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

// Keycloak manages passwords; the portal manages the browser session
@Configuration
@EnableWebSecurity
class PortalSecurity {
    // Tell Spring how to sign in through the project's Keycloak server
    @Bean
    ClientRegistrationRepository registrations(
            @Value("${uaccess.identity-public-url}") String publicUrl,
            @Value("${uaccess.identity-internal-url}") String internalUrl,
            @Value("${uaccess.client-secret}") String secret) {
        String publicRealm = publicUrl + "/realms/uaccess";
        String internalRealm = internalUrl + "/realms/uaccess";
        // The browser uses localhost; containers use the internal Docker address
        var registration =
                ClientRegistration.withRegistrationId("keycloak")
                        .clientId("uaccess-portal")
                        .clientSecret(secret)
                        .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                        .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                        .scope("openid", "profile", "email", "roles")
                        .authorizationUri(publicRealm + "/protocol/openid-connect/auth")
                        .tokenUri(internalRealm + "/protocol/openid-connect/token")
                        .jwkSetUri(internalRealm + "/protocol/openid-connect/certs")
                        .userInfoUri(internalRealm + "/protocol/openid-connect/userinfo")
                        .userNameAttributeName("sub")
                        .issuerUri(publicRealm)
                        .providerConfigurationMetadata(
                                Map.of(
                                        "end_session_endpoint",
                                        publicRealm + "/protocol/openid-connect/logout"))
                        .clientName("UAccess account")
                        .build();
        return new InMemoryClientRegistrationRepository(registration);
    }


    // Choose which pages each role can open and set up sign-in and sign-out
    @Bean
    SecurityFilterChain browserSecurity(
            HttpSecurity http,
            ClientRegistrationRepository registrations,
            @Value("${uaccess.portal-url}") String portalUrl)
            throws Exception {
        var logout = new OidcClientInitiatedLogoutSuccessHandler(registrations);
        logout.setPostLogoutRedirectUri(portalUrl + "/");
        var resolver =
                new DefaultOAuth2AuthorizationRequestResolver(
                        registrations, "/oauth2/authorization");
        // Open registration through Spring so the sign-in state is still checked
        resolver.setAuthorizationRequestCustomizer(
                builder -> {
                    var attributes = RequestContextHolder.getRequestAttributes();
                    if (attributes instanceof ServletRequestAttributes servlet
                            && "register".equals(servlet.getRequest().getParameter("screen"))) {
                        String uri =
                                registrations
                                        .findByRegistrationId("keycloak")
                                        .getProviderDetails()
                                        .getAuthorizationUri();
                        builder.authorizationUri(
                                uri.replace(
                                        "/openid-connect/auth", "/openid-connect/registrations"));
                    }
                });
        http.authorizeHttpRequests(a -> a
                .requestMatchers("/", "/login", "/register", "/forgot-password", "/css/**",
                        "/images/**", "/error", "/actuator/health/**").permitAll()
                .requestMatchers("/admin/**").hasRole("ADMIN")
                .anyRequest().hasAnyRole("STUDENT", "ADMIN"))
            .oauth2Login(o -> o
                .loginPage("/login")
                .defaultSuccessUrl("/center", true)
                .authorizationEndpoint(a -> a.authorizationRequestResolver(resolver))
                .userInfoEndpoint(u -> u.userAuthoritiesMapper(authorities -> {
                    Set<GrantedAuthority> mapped = new HashSet<>(authorities);
                    for (var authority : authorities) {
                        if (authority instanceof OidcUserAuthority oidc) {
                            // Read roles from the verified ID token, not from form fields
                            Object access = oidc.getIdToken().getClaims().get("realm_access");
                            if (access instanceof Map<?, ?> realm
                                    && realm.get("roles") instanceof Collection<?> roles) {
                                roles.stream()
                                    .filter(r -> r.equals("ADMIN") || r.equals("STUDENT"))
                                    .forEach(r -> mapped.add(new SimpleGrantedAuthority("ROLE_" + r)));
                            }
                        }
                    }
                    return mapped;
                })))
            .logout(l -> l.logoutSuccessHandler(logout))
            .exceptionHandling(e -> e.accessDeniedPage("/access-denied"));
        // Keep CSRF protection on. Thymeleaf adds a token to each POST form
        return http.build();
    }


    // Let Spring renew an expired access token with a refresh token
    @Bean
    OAuth2AuthorizedClientManager authorizedClients(
            ClientRegistrationRepository clients, OAuth2AuthorizedClientRepository repository) {
        var manager = new DefaultOAuth2AuthorizedClientManager(clients, repository);
        manager.setAuthorizedClientProvider(
                OAuth2AuthorizedClientProviderBuilder.builder()
                        .authorizationCode()
                        .refreshToken()
                        .build());
        return manager;
    }
}
