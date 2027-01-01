// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class UsersTest {

    private static Authentication signIn(String id, String name, String... roles) {
        Jwt.Builder token = Jwt.withTokenValue("t").header("alg", "RS256").claim("preferred_username", name);
        if (id != null) {
            token.claim("oid", id);
        }
        return new JwtAuthenticationToken(token.build(), AuthorityUtils.createAuthorityList(roles), name);
    }

    @Test
    void ownershipFollowsTheFixedIdentifierAndNotTheName() {
        Authentication before = signIn("1", "ann@example.com", "ROLE_ToolUser");
        Authentication married = signIn("1", "ann.new@example.com", "ROLE_ToolUser");
        Authentication successor = signIn("2", "ann@example.com", "ROLE_ToolUser");
        String owner = Users.person(before).id();
        assertThat(Users.canSeeRun(married, "LIVE", owner, true)).isTrue();
        assertThat(Users.canSeeRun(successor, "LIVE", owner, true)).isFalse();
        assertThat(Users.canCancel(successor, owner)).isFalse();
        Authentication unknown = signIn(null, "ann@example.com", "ROLE_Admin");
        assertThatThrownBy(() -> Users.person(unknown)).hasMessageContaining("oid");
    }

    @Test
    void anOwnerWithoutARoleForToolsSeesNothing() {
        assertThat(Users.canSeeRun(signIn("1", "ann", "ROLE_Reader", "ROLE_ContentAdmin"), "LIVE", "1", false)).isFalse();
        assertThat(Users.canSeeRun(signIn("1", "ann", "ROLE_ToolReader"), "SANDBOX", "1", false)).isFalse();
        assertThat(Users.isAdmin(signIn("1", "ann", "ROLE_ToolAdmin", "ROLE_ContentAdmin"))).isFalse();
        assertThat(Users.isAdmin(signIn("1", "ann", "ROLE_Admin"))).isTrue();
    }
}
