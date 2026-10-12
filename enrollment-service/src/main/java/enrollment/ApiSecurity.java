package enrollment;

import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.GrantedAuthority;

// Each API checks signed access tokens before handling a request
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
class ApiSecurity {
    // Check the token signature, issuer, audience, expiry, and account ID
    @Bean
    JwtDecoder jwtDecoder(
            @Value("${uaccess.security.issuer:http://localhost:8090/realms/uaccess}") String issuer,
            @Value(
                            "${uaccess.security.jwk-set-uri:http://localhost:8090/realms/uaccess/protocol/openid-connect/certs}")
                    String keys) {
        var decoder = NimbusJwtDecoder.withJwkSetUri(keys).build();
        decoder.setJwtValidator(
                new DelegatingOAuth2TokenValidator<>(
                        JwtValidators.createDefaultWithIssuer(issuer),
                        new JwtClaimValidator<List<String>>(
                                "aud", a -> a != null && a.contains("uaccess-api")),
                        new JwtClaimValidator<String>(
                                "sub", subject -> subject != null && !subject.isBlank())));
        return decoder;
    }


    // Read project roles from the token and protect the API routes
    @Bean
    SecurityFilterChain apiFilterChain(HttpSecurity http) throws Exception {
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(
                jwt -> {
                    // Translate Keycloak roles into the role names Spring Security expects
                    Object access = jwt.getClaims().get("realm_access");
                    if (access instanceof Map<?, ?> realm
                            && realm.get("roles") instanceof Collection<?> roles) {
                        return roles.stream()
                                .filter(r -> r.equals("ADMIN") || r.equals("STUDENT"))
                                .map(
                                        r ->
                                                (GrantedAuthority)
                                                        new SimpleGrantedAuthority("ROLE_" + r))
                                .toList();
                    }
                    return List.of();
                });
        // API callers send a bearer token, so these routes do not use browser sessions.
        // The portal keeps CSRF protection on its browser forms
        http.csrf(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(
                        a ->
                                a.requestMatchers(
                                                "/actuator/health", "/actuator/health/**", "/error")
                                        .permitAll()
                                        .requestMatchers(
                                                "/api/v1/me",
                                                "/api/v1/me/**",
                                                "/api/v1/students/*/enrollments",
                                                "/api/v1/students/*/enrollments/*")
                                        .hasAnyRole("STUDENT", "ADMIN")
                                        .requestMatchers("/api/v1/**", "/actuator/refresh")
                                        .hasRole("ADMIN")
                                        .anyRequest()
                                        .denyAll())
                .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(converter)));
        return http.build();
    }
}
