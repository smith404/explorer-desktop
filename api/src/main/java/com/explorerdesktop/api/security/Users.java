// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.security;

import com.explorerdesktop.api.common.Person;
import com.explorerdesktop.api.security.Role.Right;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/** The single place that decides what a user may see and do. The annotations beside it use it too. */
public final class Users {

    static final String PREFIX = "ROLE_";
    private static final String FIXED_ID = "oid";

    private Users() {
    }

    /** Who the user is. A sign-in name can change or be given to someone else, so Entra ID's fixed identifier decides what belongs to them. */
    public static Person person(Authentication user) {
        String id = user.getPrincipal() instanceof Jwt token ? token.getClaimAsString(FIXED_ID) : user.getName();
        return new Person(Optional.ofNullable(id).orElseThrow(() -> new IllegalStateException("The sign-in token has no " + FIXED_ID)), user.getName());
    }

    /** True for those who may open tools in production and what came out of them. */
    public static boolean maySeeResults(Authentication user) {
        return allows(user, Right.SEE_RESULTS);
    }

    /** True for those who may build tools, and see them before they are in production. */
    public static boolean mayEditTools(Authentication user) {
        return allows(user, Right.EDIT_TOOLS);
    }

    public static boolean mayEditContent(Authentication user) {
        return allows(user, Right.EDIT_CONTENT);
    }

    /** True for those who look after the whole application. */
    public static boolean isAdmin(Authentication user) {
        return allows(user, Right.ADMINISTER);
    }

    /** True for those who may edit something. */
    public static boolean mayEdit(Authentication user) {
        return mayEditTools(user) || mayEditContent(user);
    }

    /** True for those who may start something that reads a data source. */
    public static boolean mayRun(Authentication user) {
        return allows(user, Right.RUN);
    }

    private static boolean allows(Authentication user, Right right) {
        Set<String> held = user.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        return Arrays.stream(Role.values()).filter(r -> r.allows(right)).anyMatch(r -> held.contains(PREFIX + r.id));
    }

    /** Production is for everyone who may see results. Test is only for those who build tools. */
    public static boolean canSeeEnvironment(Authentication user, String environment) {
        return mayEditTools(user) || (maySeeResults(user) && "LIVE".equals(environment));
    }

    /** A private run is for its owner. An admin can open it if they have to, and that is recorded. */
    public static boolean canSeeRun(Authentication user, String environment, String ownerId, boolean privateRun) {
        return canSeeEnvironment(user, environment) && (!privateRun || owns(user, ownerId) || isAdmin(user));
    }

    public static boolean owns(Authentication user, String ownerId) {
        return person(user).id().equals(ownerId);
    }

    public static boolean canCancel(Authentication user, String ownerId) {
        return mayEditTools(user) || (mayRun(user) && owns(user, ownerId));
    }
}
