// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.security;

import com.explorerdesktop.api.common.AppProperties;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Tells the web page how to sign in and who is signed in. */
@RestController
@RequestMapping("/api")
public class SessionController {

    private final AppProperties app;
    private final boolean development;

    /** Sign-in settings for the web page. */
    public record Config(boolean development, String tenantId, String clientId) {
    }

    /**
     * The signed-in user.
     *
     * @param seesResults true if the user may open tools and their results
     * @param editsTools true if the user may build tools and shared lists
     * @param editsContent true if the user may write content
     * @param runs true if the user may run tools
     * @param admin true if the user looks after the whole application
     */
    public record Me(String name, boolean seesResults, boolean editsTools, boolean editsContent, boolean runs, boolean admin) {
    }

    public SessionController(AppProperties app, Environment environment) {
        this.app = app;
        this.development = environment.acceptsProfiles(Profiles.of("local"));
    }

    @GetMapping("/config")
    public Config config() {
        return new Config(development, app.entra().tenantId(), app.entra().clientId());
    }

    @GetMapping("/me")
    public Me me(Authentication user) {
        return new Me(user.getName(), Users.maySeeResults(user), Users.mayEditTools(user), Users.mayEditContent(user), Users.mayRun(user), Users.isAdmin(user));
    }
}
