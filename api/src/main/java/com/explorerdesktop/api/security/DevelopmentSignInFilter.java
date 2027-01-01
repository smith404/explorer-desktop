// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Local development only: trusts the roles named in a header, separated by commas. */
class DevelopmentSignInFilter extends OncePerRequestFilter {

    private static final Set<String> ROLES = Set.of(Role.ids());

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("X-Dev-Role");
        List<String> roles = header == null ? List.of() : List.of(header.split(","));
        if (!roles.isEmpty() && ROLES.containsAll(roles)) {
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated("local-" + String.join("-", roles), null,
                    AuthorityUtils.createAuthorityList(roles.stream().map(r -> Users.PREFIX + r).toList())));
            SecurityContextHolder.setContext(context);
        }
        chain.doFilter(request, response);
    }
}
