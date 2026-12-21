package ru.letenkov.threadsmcp.config;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import fixture.FixtureServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.SpringApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import ru.letenkov.threadsmcp.ThreadsMcpApplication;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class HttpTransportTest {
    private static final String RESOURCE = "https://mcp.example.org/mcp";
    private static final String ISSUER = "https://issuer.example.org";
    private static final String INIT = """
            {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25",
             "clientInfo":{"name":"fixture","version":"1"},"capabilities":{}}}
            """;
    private final HttpClient client = HttpClient.newHttpClient();
    private String base;
    private String session;

    static class Keys {
        @Bean
        KeyPair keys() throws Exception {
            return KeyPairGenerator.getInstance("RSA").generateKeyPair();
        }

        @Bean @Primary
        JwtDecoder fixtureDecoder(HttpSettings settings, KeyPair keys) {
            return HttpSecurityConfiguration.validate(
                    NimbusJwtDecoder.withPublicKey((RSAPublicKey) keys.getPublic()).build(), settings);
        }
    }

    private String token(KeyPair keys, String subject, String scope, String audience, long lifetime) throws Exception {
        var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), new JWTClaimsSet.Builder()
                .issuer(ISSUER).audience(audience).subject(subject).claim("scope", scope)
                .expirationTime(Date.from(Instant.now().plusSeconds(lifetime))).build());
        jwt.sign(new RSASSASigner((RSAPrivateKey) keys.getPrivate()));
        return jwt.serialize();
    }

    private HttpResponse<String> send(String body, String token, String origin) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + "/mcp")).timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json, text/event-stream")
                .header("Content-Type", "application/json");
        if (session != null) request.header("Mcp-Session-Id", session).header("MCP-Protocol-Version", "2025-11-25");
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (origin != null) request.header("Origin", origin);
        if (body == null) request.DELETE();
        else request.POST(HttpRequest.BodyPublishers.ofString(body));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode rpc(String body, String token) throws Exception {
        var response = send(body, token, null);
        assertEquals(200, response.statusCode(), response::body);
        String json = response.body().lines().filter(line -> line.startsWith("data:"))
                .map(line -> line.substring(5)).findFirst().orElse(response.body());
        return JsonMapper.shared().readTree(json);
    }

    @Test
    void requiresSecureConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new HttpSettings(null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () ->
                new HttpSettings(ISSUER, ISSUER + "/keys", "http://example.org/mcp", "owner", null));
        assertThrows(IllegalArgumentException.class, () ->
                new HttpSettings(ISSUER, ISSUER + "/keys", RESOURCE, "owner", "*"));
        assertThrows(IllegalArgumentException.class, () ->
                new HttpSettings(ISSUER, ISSUER + "/keys", RESOURCE, "", null));
    }

    @Test
    void rejectsUnsafeOverrides() {
        var env = new MockEnvironment().withProperty("server.address", "127.0.0.1")
                .withProperty("spring.ai.mcp.server.streamable-http.mcp-endpoint", "/mcp")
                .withProperty("spring.ai.mcp.server.stdio", "false")
                .withProperty("spring.ai.mcp.server.protocol", "STREAMABLE");
        assertThrows(IllegalStateException.class, () -> new HttpSecurityConfiguration(env));
        env.setActiveProfiles("streamable-http");
        assertDoesNotThrow(() -> new HttpSecurityConfiguration(env));
        for (String property : List.of("threads.write-enabled", "threads.bootstrap.smoke-enabled",
                "spring.ai.mcp.server.stdio")) {
            env.setProperty(property, "true");
            assertThrows(IllegalStateException.class, () -> new HttpSecurityConfiguration(env));
            env.setProperty(property, "false");
        }
        env.setProperty("server.address", "0.0.0.0");
        assertThrows(IllegalStateException.class, () -> new HttpSecurityConfiguration(env));
    }

    @Test
    @Timeout(35)
    void authenticatedSession() throws Exception {
        try (var app = new SpringApplication(ThreadsMcpApplication.class, FixtureServer.class, Keys.class).run(
                "--spring.config.location=classpath:/application.yml", "--spring.profiles.active=streamable-http",
                "--server.port=0", "--server.address=127.0.0.1", "--threads.api.access-token=fixture-secret",
                "--threads.write-enabled=false", "--threads.http.issuer=" + ISSUER, "--threads.http.subject=owner",
                "--threads.http.jwks=" + ISSUER + "/keys", "--threads.http.resource=" + RESOURCE,
                "--threads.http.origin=https://allowed.example.org")) {
            base = "http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.server.port");
            var keys = app.getBean(KeyPair.class);
            String owner = token(keys, "owner", "threads.read", RESOURCE, 300);
            var meta = client.send(HttpRequest.newBuilder(URI.create(base + HttpSettings.METADATA)).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, meta.statusCode());
            var metadata = JsonMapper.shared().readTree(meta.body());
            assertEquals(RESOURCE, metadata.path("resource").asString());
            assertEquals(ISSUER, metadata.at("/authorization_servers/0").asString());
            assertEquals("threads.read", metadata.at("/scopes_supported/0").asString());
            assertEquals("[\"header\"]", metadata.path("bearer_methods_supported").toString());
            assertFalse(metadata.path("tls_client_certificate_bound_access_tokens").asBoolean());
            var get = client.send(HttpRequest.newBuilder(URI.create(base + "/mcp")).build(),
                    HttpResponse.BodyHandlers.discarding());
            assertEquals(401, get.statusCode());
            var challenge = send(INIT, null, null);
            assertEquals(401, challenge.statusCode());
            assertTrue(challenge.headers().firstValue("WWW-Authenticate").orElseThrow().contains(HttpSettings.METADATA));
            assertEquals(403, send(INIT, owner, "https://other.example.org").statusCode());
            assertEquals(401, send(INIT, "malformed", null).statusCode());
            var otherKey = KeyPairGenerator.getInstance("RSA").generateKeyPair();
            assertEquals(401, send(INIT, token(otherKey, "owner", "threads.read", RESOURCE, 300), null).statusCode());
            assertEquals(401, send(INIT, token(keys, "owner", "threads.read", ISSUER, 300), null).statusCode());
            assertEquals(401, send(INIT, token(keys, "owner", "threads.read", RESOURCE, -300), null).statusCode());
            assertEquals(403, send(INIT, token(keys, "owner", "other", RESOURCE, 300), null).statusCode());
            var init = send(INIT, owner, "https://allowed.example.org");
            assertEquals(200, init.statusCode(), init::body);
            assertTrue(init.body().contains("2025-11-25"));
            var second = send(INIT, owner, null);
            session = init.headers().firstValue("Mcp-Session-Id").orElseThrow();
            String secondId = second.headers().firstValue("Mcp-Session-Id").orElseThrow();
            assertNotEquals(session, secondId);
            assertEquals(202, send("""
                    {"jsonrpc":"2.0","method":"notifications/initialized"}
                    """, owner, null).statusCode());
            String list = """
                    {"jsonrpc":"2.0","id":2,"method":"tools/list"}
                    """;
            assertEquals(401, send(list, null, null).statusCode());
            assertEquals(403, send(list, token(keys, "another", "threads.read", RESOURCE, 300), null).statusCode());
            var tools = rpc(list, owner).at("/result/tools");
            assertEquals(6, tools.size());
            for (var tool : tools) {
                assertTrue(tool.path("name").asString().startsWith("threads_get_"));
                assertEquals("false", tool.at("/inputSchema/additionalProperties").toString());
            }
            String call = """
                    {"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"%s","arguments":{}}}
                    """;
            for (var name : List.of("threads_create_thread", "threads_reply_to_thread")) {
                var denied = rpc(call.formatted(name), owner);
                assertTrue(denied.has("error") || denied.at("/result/isError").asBoolean());
            }
            var profile = rpc(call.formatted("threads_get_profile"), owner);
            assertEquals("fixture", profile.at("/result/structuredContent/username").asString());
            assertEquals(2, send(null, owner, null).statusCode() / 100);
            assertEquals(404, send(list, owner, null).statusCode());
            session = secondId;
            assertEquals(2, send(null, owner, null).statusCode() / 100);
        }
    }
}
