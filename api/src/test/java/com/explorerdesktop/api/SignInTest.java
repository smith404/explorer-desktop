// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/** Signs in as in Azure: without the local profile, and with signed tokens from a server that stands in for Entra ID. */
@SpringBootTest
@AutoConfigureMockMvc
class SignInTest {

    private static final String CLIENT = "11111111-2222-3333-4444-555555555555";
    private static final RSAKey KEY = key();
    private static final HttpServer ENTRA = entra();

    @Autowired
    private MockMvc mvc;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        TestServers.use("signin", registry);
        registry.add("ENTRA_TENANT_ID", () -> "tenant");
        registry.add("ENTRA_CLIENT_ID", () -> CLIENT);
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", SignInTest::issuer);
    }

    private static RSAKey key() {
        try {
            return new RSAKeyGenerator(2048).keyID("known").algorithm(JWSAlgorithm.RS256).generate();
        } catch (com.nimbusds.jose.JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String issuer() {
        return "http://localhost:" + ENTRA.getAddress().getPort() + "/tenant/v2.0";
    }

    private static HttpServer entra() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                byte[] answer = (exchange.getRequestURI().getPath().endsWith("/keys") ? new JWKSet(KEY.toPublicJWK()).toString()
                        : "{\"issuer\":\"%1$s\",\"jwks_uri\":\"%1$s/keys\"}".formatted(issuer())).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, answer.length);
                exchange.getResponseBody().write(answer);
                exchange.close();
            });
            server.start();
            return server;
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @AfterAll
    static void stop() {
        ENTRA.stop(0);
    }

    private static String token(RSAKey key, Consumer<JWTClaimsSet.Builder> change, String... roles) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder().issuer(issuer()).audience(CLIENT).issueTime(Date.from(now.minusSeconds(60)))
                .expirationTime(Date.from(now.plusSeconds(3600))).claim("oid", "ann-id").claim("preferred_username", "ann@example.com");
        if (roles.length > 0) {
            claims.claim("roles", List.of(roles));
        }
        change.accept(claims);
        SignedJWT token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims.build());
        token.sign(new RSASSASigner(key));
        return token.serialize();
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request, String token) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token)).andReturn().getResponse();
    }

    private int status(MockHttpServletRequestBuilder request, String... roles) throws Exception {
        return call(request, token(KEY, c -> { }, roles)).getStatus();
    }

    @ParameterizedTest
    @CsvSource({"Reader, 403, 403, 403, 403", "ToolReader, 200, 403, 403, 403", "ToolUser, 200, 403, 403, 403", "ToolAdmin, 200, 201, 403, 403",
        "ContentAdmin, 403, 403, 200, 403", "Admin, 200, 201, 200, 200"})
    void eachRoleOpensItsOwnDoors(String role, int seesTools, int makesTools, int writes, int administers) throws Exception {
        assertThat(status(get("/api/me"), role)).isEqualTo(200);
        assertThat(status(get("/api/tools"), role)).isEqualTo(seesTools);
        assertThat(status(post("/api/tools").contentType("application/json").content("{\"kind\":\"TOOL\",\"name\":\"%s\",\"description\":\"\"}".formatted(UUID.randomUUID())), role))
                .isEqualTo(makesTools);
        assertThat(status(get("/api/content"), role)).isEqualTo(writes);
        assertThat(status(get("/api/activity?from=2026-01-01&to=2026-01-02&find="), role)).isEqualTo(administers);
    }

    @Test
    void severalRolesAddUpAndTheNameIsShown() throws Exception {
        MockHttpServletResponse me = call(get("/api/me"), token(KEY, c -> { }, "ToolReader", "ContentAdmin", "SomethingElse"));
        assertThat(JsonMapper.builder().build().readTree(me.getContentAsString()).toString())
                .isEqualTo("{\"name\":\"ann@example.com\",\"seesResults\":true,\"editsTools\":false,\"editsContent\":true,\"runs\":false,\"admin\":false}");
    }

    @Test
    void someoneWithoutARoleSeesNothing() throws Exception {
        assertThat(status(get("/api/me"))).isEqualTo(403);
        assertThat(status(get("/api/me"), "SomethingElse")).isEqualTo(403);
        // What people are called in their token must not be taken for a role.
        assertThat(call(get("/api/tools"), token(KEY, c -> c.claim("scp", "Admin").claim("groups", List.of("Admin")))).getStatus()).isEqualTo(403);
    }

    @Test
    void refusesTokensThatAreNotForThisApplication() throws Exception {
        RSAKey stranger = new RSAKeyGenerator(2048).keyID("known").generate();
        assertThat(call(get("/api/me"), token(KEY, c -> { }, "Admin")).getStatus()).isEqualTo(200);
        assertThat(call(get("/api/me"), token(stranger, c -> { }, "Admin")).getStatus()).isEqualTo(401);
        assertThat(call(get("/api/me"), token(KEY, c -> c.audience("another-application"), "Admin")).getStatus()).isEqualTo(401);
        assertThat(call(get("/api/me"), token(KEY, c -> c.issuer("http://localhost/another-tenant/v2.0"), "Admin")).getStatus()).isEqualTo(401);
        assertThat(call(get("/api/me"), token(KEY, c -> c.expirationTime(Date.from(Instant.now().minusSeconds(600))), "Admin")).getStatus()).isEqualTo(401);
    }

    @Test
    void theSignInForDevelopersDoesNotExist() throws Exception {
        assertThat(mvc.perform(get("/api/me").header("X-Dev-Role", "Admin")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mvc.perform(get("/api/config")).andReturn().getResponse().getContentAsString()).contains("\"development\":false", CLIENT);
    }
}
