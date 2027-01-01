// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.security;

import com.explorerdesktop.api.common.AppProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.function.Predicate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer.FrameOptionsConfig;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

/** Requires an Entra ID token with a role for every API call. */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private static final String POLICY = "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; "
            + "connect-src 'self' https://login.microsoftonline.com; frame-src 'self' blob: https://login.microsoftonline.com; "
            + "object-src 'none'; base-uri 'self'; frame-ancestors ";
    /** Entra ID returns here when a sign-in is renewed, which happens in a hidden frame of our own page. */
    private static final String RETURN_PAGE = "/signed-in/";

    /**
     * CSRF protection is off because no cookie or other automatic credential exists: every caller must add its own
     * token header, which another site cannot do.
     */
    @SuppressWarnings("java:S4502")
    private static HttpSecurity common(HttpSecurity http) {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(h -> h.frameOptions(FrameOptionsConfig::disable).addHeaderWriter(SecurityConfig::policy))
                .authorizeHttpRequests(r -> r
                        .requestMatchers("/api/config").permitAll()
                        // These take large files, so the role is checked here, before anything is read.
                        .requestMatchers(HttpMethod.POST, "/api/images").access(only(Users::mayEditContent))
                        .requestMatchers(HttpMethod.POST, "/api/templates").access(only(Users::mayEditTools))
                        .requestMatchers(HttpMethod.POST, "/api/packages/**").access(only(Users::mayEdit))
                        .requestMatchers("/api/**").hasAnyRole(Role.ids())
                        .requestMatchers("/actuator/health/**").permitAll()
                        .requestMatchers("/actuator/**").denyAll()
                        .anyRequest().permitAll());
    }

    /** No site may show our pages in a frame, except our own site for the page that sign-ins return to. */
    private static void policy(HttpServletRequest request, HttpServletResponse response) {
        boolean own = request.getRequestURI().startsWith(RETURN_PAGE);
        response.setHeader("Content-Security-Policy", POLICY + (own ? "'self'" : "'none'"));
        response.setHeader("X-Frame-Options", own ? "SAMEORIGIN" : "DENY");
    }

    private static AuthorizationManager<RequestAuthorizationContext> only(Predicate<Authentication> allowed) {
        return (user, request) -> new AuthorizationDecision(allowed.test(user.get()));
    }

    @Bean
    @Profile("!local")
    SecurityFilterChain entra(HttpSecurity http, AppProperties app) {
        // Without the client id, a token for any other application of the tenant would do.
        if (isBlank(app.entra().tenantId()) || isBlank(app.entra().clientId())) {
            throw new IllegalStateException("Set ENTRA_TENANT_ID and ENTRA_CLIENT_ID, or use the local profile on a developer's computer");
        }
        return common(http).oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(roles()))).build();
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    private static Converter<Jwt, AbstractAuthenticationToken> roles() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("roles");
        authorities.setAuthorityPrefix(Users.PREFIX);
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        converter.setPrincipalClaimName("preferred_username");
        return converter;
    }

    @Bean
    @Profile("local")
    SecurityFilterChain development(HttpSecurity http, AppProperties app,
            @Value("${CONTAINER_APP_NAME:}") String containerApp, @Value("${WEBSITE_INSTANCE_ID:}") String appService) {
        boolean configured = !isBlank(app.entra().tenantId());
        if (configured || !containerApp.isBlank() || !appService.isBlank()) {
            throw new IllegalStateException("The local profile has no real sign-in and must not run in Azure");
        }
        return common(http).anonymous(Customizer.withDefaults())
                .addFilterBefore(new DevelopmentSignInFilter(), AnonymousAuthenticationFilter.class).build();
    }
}
