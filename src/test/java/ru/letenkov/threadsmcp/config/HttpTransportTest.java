package ru.letenkov.threadsmcp.config;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import fixture.CombinedReads;
import fixture.FixtureServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.ThreadsMcpApplication;
import ru.letenkov.threadsmcp.client.ManagedFixture;
import ru.letenkov.threadsmcp.client.QuotaFixture;
import ru.letenkov.threadsmcp.mcp.ReadKeys;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ru.letenkov.threadsmcp.RedactionAssertions.assertClean;
import static ru.letenkov.threadsmcp.RedactionAssertions.assertCleanMeters;
import static ru.letenkov.threadsmcp.ToolCatalog.assertCatalog;

class HttpTransportTest {
    private static final String RESOURCE = "https://mcp.example.org/mcp";
    private static final String ISSUER = "https://issuer.example.org";
    private static final String INIT =
            """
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

        @Bean
        @Primary
        JwtDecoder fixtureDecoder(HttpSettings settings, KeyPair keys) {
            return HttpSecurityConfiguration.validate(
                    NimbusJwtDecoder.withPublicKey((RSAPublicKey) keys.getPublic())
                            .build(),
                    settings);
        }
    }

    private String token(KeyPair keys, String subject, String scope, String audience, long lifetime) throws Exception {
        var jwt = new SignedJWT(
                new JWSHeader(JWSAlgorithm.RS256),
                new JWTClaimsSet.Builder()
                        .issuer(ISSUER)
                        .audience(audience)
                        .subject(subject)
                        .claim("scope", scope)
                        .expirationTime(Date.from(Instant.now().plusSeconds(lifetime)))
                        .build());
        jwt.sign(new RSASSASigner((RSAPrivateKey) keys.getPrivate()));
        return jwt.serialize();
    }

    private HttpResponse<String> send(String body, String token, String origin) throws Exception {
        return sendWithHeaders(body, token, origin, session, session == null ? List.of() : List.of("2025-11-25"));
    }

    private HttpResponse<String> sendWithHeaders(
            String body, String token, String origin, String sessionId, List<String> versions) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + "/mcp"))
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json, text/event-stream")
                .header("Content-Type", "application/json");
        if (sessionId != null) {
            request.header("Mcp-Session-Id", sessionId);
        }
        versions.forEach(version -> request.header("MCP-Protocol-Version", version));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (origin != null) {
            request.header("Origin", origin);
        }
        if (body == null) {
            request.DELETE();
        } else {
            request.POST(HttpRequest.BodyPublishers.ofString(body));
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode rpc(String body, String token) throws Exception {
        return message(send(body, token, null));
    }

    private JsonNode readTool(String owner, int id, String name, Map<String, ?> arguments, boolean error)
            throws Exception {
        var json = JsonMapper.shared();
        var request = Map.of(
                "jsonrpc",
                "2.0",
                "id",
                id,
                "method",
                "tools/call",
                "params",
                Map.of("name", name, "arguments", arguments));
        var result = rpc(json.writeValueAsString(request), owner).get("result");
        assertNotNull(result, "Missing MCP tool result for " + name);
        assertEquals(error, result.path("isError").asBoolean());
        var body = result.get("structuredContent");
        assertNotNull(body);
        assertEquals(body, json.readTree(result.at("/content/0/text").asString()));
        return body;
    }

    private JsonNode message(HttpResponse<String> response) {
        assertEquals(200, response.statusCode(), response::body);
        String json = response.body()
                .lines()
                .filter(line -> line.startsWith("data:"))
                .map(line -> line.substring(5))
                .findFirst()
                .orElse(response.body());
        return JsonMapper.shared().readTree(json);
    }

    @Test
    void requiresSecureConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new HttpSettings(null, null, null, null, null));
        assertThrows(
                IllegalArgumentException.class,
                () -> new HttpSettings(ISSUER, ISSUER + "/keys", "http://example.org/mcp", "owner", null));
        assertThrows(
                IllegalArgumentException.class,
                () -> new HttpSettings(ISSUER, ISSUER + "/keys", RESOURCE, "owner", "*"));
        assertThrows(
                IllegalArgumentException.class, () -> new HttpSettings(ISSUER, ISSUER + "/keys", RESOURCE, "", null));
    }

    @Test
    void rejectsUnsafeOverrides() {
        var env = new MockEnvironment()
                .withProperty("server.address", "127.0.0.1")
                .withProperty("spring.ai.mcp.server.streamable-http.mcp-endpoint", "/mcp")
                .withProperty("spring.ai.mcp.server.stdio", "false")
                .withProperty("spring.ai.mcp.server.protocol", "STREAMABLE");
        assertThrows(IllegalStateException.class, () -> new HttpSecurityConfiguration(env));
        env.setActiveProfiles("streamable-http");
        assertDoesNotThrow(() -> new HttpSecurityConfiguration(env));
        for (String property :
                List.of("threads.write-enabled", "threads.bootstrap.smoke-enabled", "spring.ai.mcp.server.stdio")) {
            env.setProperty(property, "true");
            assertThrows(IllegalStateException.class, () -> new HttpSecurityConfiguration(env));
            env.setProperty(property, "false");
        }
        env.setProperty("server.address", "0.0.0.0");
        assertThrows(IllegalStateException.class, () -> new HttpSecurityConfiguration(env));
    }

    private ConfigurableApplicationContext start(String idleTimeout) {
        return start(idleTimeout, null);
    }

    private ConfigurableApplicationContext start(String idleTimeout, Path file) {
        return start(idleTimeout, file, file == null ? FixtureServer.class : ManagedFixture.class);
    }

    private ConfigurableApplicationContext start(String idleTimeout, Path file, Class<?> fixture) {
        return start(idleTimeout, file, fixture, 50, false);
    }

    private ConfigurableApplicationContext start(
            String idleTimeout, Path file, Class<?> fixture, int failureRate, boolean sharing) {
        var app = new SpringApplication(ThreadsMcpApplication.class, fixture, Keys.class)
                .run(
                        "--spring.config.location=classpath:/application.yml",
                        "--spring.profiles.active=streamable-http",
                        "--threads.resilience.circuit.failure-rate-percent=" + failureRate,
                        "--threads.resilience.single-flight.enabled=" + sharing,
                        "--server.port=0",
                        "--server.address=127.0.0.1",
                        "--threads.api.access-token=" + (file == null ? "fixture-secret" : ""),
                        "--threads.api.expected-user-id=" + (file == null ? "" : "42"),
                        "--threads.token.management-enabled=" + (file != null),
                        "--threads.token.auto-refresh-enabled=" + (file != null),
                        "--threads.token.storage-type=" + (file == null ? "environment" : "file"),
                        "--threads.token.storage-path=" + (file == null ? "" : file),
                        "--threads.write-enabled=false",
                        "--threads.trending-enabled=true",
                        "--threads.http.issuer=" + ISSUER,
                        "--threads.http.subject=owner",
                        "--threads.http.jwks=" + ISSUER + "/keys",
                        "--threads.http.resource=" + RESOURCE,
                        "--spring.ai.mcp.server.streamable-http.session-idle-timeout=" + idleTimeout,
                        "--threads.http.origin=https://allowed.example.org");
        base = "http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.server.port");
        return app;
    }

    @Test
    @Timeout(35)
    void searchCircuitStopsBeforeOwnerAcrossSessionsAndLeavesProfileAvailable() throws Exception {
        try (var app = start("5m", null, QuotaFixture.class)) {
            var upstream = app.getBean(QuotaFixture.class);
            String owner = token(app.getBean(KeyPair.class), "owner", "threads.read", RESOURCE, 300);
            session = openSession(owner);
            String tool = "threads_search_posts";
            var args = Map.of("query", "fixture");
            for (int i = 0; i < 10; i++) {
                upstream.expectOwnerFailure();
                assertEquals(
                        "UPSTREAM_ERROR",
                        readTool(owner, i + 2, tool, args, true).path("code").asString());
                upstream.verifyAndReset();
            }
            session = openSession(owner);
            var blocked = readTool(owner, 2, tool, args, true);
            assertEquals("CIRCUIT_OPEN", blocked.path("code").asString());
            assertEquals(false, blocked.required("retryable").asBoolean());
            assertTrue(blocked.required("retryAfterSeconds").asInt() > 0);
            upstream.verifyAndReset();
            upstream.expectOwner();
            readTool(owner, 3, "threads_get_profile", Map.of(), false);
            upstream.verifyAndReset();
            upstream.expectProfileRateLimit();
            readTool(owner, 4, "threads_get_profile", Map.of(), true);
            upstream.verifyAndReset();
            assertEquals(
                    "RATE_LIMITED",
                    readTool(owner, 5, tool, args, true).path("code").asString());
            assertEquals(
                    1,
                    app.getBean(SimpleMeterRegistry.class)
                            .get("threads.read.rejected")
                            .tag("reason", "circuit")
                            .counter()
                            .count());
            upstream.verifyAndReset();
        }
    }

    void measureReads(HttpReadBaseline baseline) throws Exception {
        measureReads(baseline, false);
    }

    @Test
    @Timeout(35)
    void combinedReadProtections() throws Exception {
        try (var app = start("5m", null, CombinedReads.class, 50, true)) {
            String owner = token(app.getBean(KeyPair.class), "owner", "threads.read", RESOURCE, 300);
            session = openSession(owner);
            assertCatalog(rpc(
                            """
                    {"jsonrpc":"2.0","id":2,"method":"tools/list"}
                    """,
                            owner)
                    .path("result"));
            CombinedReads.verifyReads((id, tool, args, error) -> readTool(owner, id, tool, args, error));
            app.getBean(CombinedReads.class).verifyAndReset();
            var meters = app.getBean(SimpleMeterRegistry.class);
            assertEquals(7, dispatches(meters, "threads_get_thread", "owner"));
            assertEquals(7, dispatches(meters, "threads_get_thread", "main"));
            assertEquals(1, dispatches(meters, "threads_get_thread", "retry"));
            assertEquals(0, meters.get("threads.read.active").gauge().value());
        }
    }

    @Test
    @Timeout(35)
    void fiveSessionsShareOnlyTheVerifiedMainGet() throws Exception {
        measureReads(new HttpReadBaseline(), true);
    }

    private void measureReads(HttpReadBaseline baseline, boolean sharing) throws Exception {
        // Keep the mixed R5 retry workload below the threshold so it can still measure all ten calls.
        try (var app = start("5m", null, QuotaFixture.class, sharing ? 50 : 100, sharing)) {
            var caller = readSessions(app);
            var upstream = app.getBean(QuotaFixture.class);
            var meters = app.getBean(SimpleMeterRegistry.class);
            if (sharing) {
                baseline.shared(upstream, meters, caller);
            } else {
                baseline.run(upstream, meters, caller);
            }
        }
    }

    void load(HttpReadLoad load) throws Exception {
        try (var app = start("5m", null, QuotaFixture.class, load.threshold(), load.sharing())) {
            load.run(app, readSessions(app));
        }
    }

    private HttpReadBaseline.Caller readSessions(ConfigurableApplicationContext app) throws Exception {
        String owner = token(app.getBean(KeyPair.class), "owner", "threads.read", RESOURCE, 300);
        var sessions = new ArrayList<String>();
        for (int i = 0; i < HttpReadBaseline.CLIENTS; i++) {
            sessions.add(openSession(owner));
        }
        return (index, request) -> {
            var response = sendWithHeaders(request, owner, null, sessions.get(index), List.of("2025-11-25"));
            return new HttpReadBaseline.Reply(message(response), response.body().getBytes(UTF_8).length);
        };
    }

    private String openSession(String owner) throws Exception {
        var init = sendWithHeaders(INIT, owner, null, null, List.of());
        assertEquals(200, init.statusCode());
        String id = init.headers().firstValue("Mcp-Session-Id").orElseThrow();
        assertEquals(
                202,
                sendWithHeaders(
                                """
                {"jsonrpc":"2.0","method":"notifications/initialized"}
                """,
                                owner,
                                null,
                                id,
                                List.of("2025-11-25"))
                        .statusCode());
        return id;
    }

    @Test
    @Timeout(35)
    void readHandlerReceivesOnlyAuthorizedSessionIdsAcrossTokenRenewal() throws Exception {
        try (var app = start("5m", null, QuotaFixture.class)) {
            var keys = app.getBean(KeyPair.class);
            String owner = token(keys, "owner", "threads.read", RESOURCE, 300);
            String renewed = token(keys, "owner", "threads.read", RESOURCE, 600);
            String other = token(keys, "other", "threads.read", RESOURCE, 300);
            var upstream = app.getBean(QuotaFixture.class);
            // Observe the SDK exchange without adding any session data to tool inputs or results.
            List<?> tools = app.getBean("threadsTools", List.class);
            var profile = tools.stream()
                    .map(SyncToolSpecification.class::cast)
                    .filter(spec -> spec.tool().name().equals("threads_get_profile"))
                    .findFirst()
                    .orElseThrow();
            var calls = app.getBean(ReadKeys.class);
            record ObservedRead(String sessionId, ReadKeys.Key key) {}
            var seen = new ConcurrentLinkedQueue<ObservedRead>();
            var server = app.getBean(McpSyncServer.class);
            server.removeTool(profile.tool().name());
            server.addTool(new SyncToolSpecification(profile.tool(), (exchange, request) -> {
                seen.add(new ObservedRead(exchange.sessionId(), calls.key(exchange, request)));
                return profile.callHandler().apply(exchange, request);
            }));

            String first = openSession(owner);
            String second = openSession(owner);
            assertFalse(first.equals(second));
            session = first;
            String call =
                    """
                    {"jsonrpc":"2.0","id":2,"method":"tools/call",
                     "params":{"name":"threads_get_profile","arguments":{}}}
                    """;
            assertEquals(403, send(call, other, null).statusCode());
            assertTrue(seen.isEmpty());
            var sessions = List.of(first, second, first);
            var results = new ArrayList<ReadKeys.Key>();
            for (int i = 0; i < sessions.size(); i++) {
                session = sessions.get(i);
                upstream.expectOwner();
                String bearer = i == 0 ? owner : renewed;
                var result = readTool(bearer, i + 3, "threads_get_profile", Map.of(), false);
                assertEquals("fixture", result.path("username").asString());
                var observed = seen.remove();
                assertTrue(session.equals(observed.sessionId()));
                results.add(observed.key());
                assertTrue(seen.isEmpty());
                upstream.verifyAndReset();
            }
            assertEquals(results.get(0), results.get(1));
            assertEquals(results.get(0), results.get(2));

            assertEquals(2, send(null, renewed, null).statusCode() / 100);
            session = openSession(renewed);
            upstream.expectOwner();
            readTool(renewed, 6, "threads_get_profile", Map.of(), false);
            var reconnected = seen.remove();
            assertTrue(session.equals(reconnected.sessionId()));
            assertEquals(results.get(0), reconnected.key());
            assertTrue(seen.isEmpty());
            upstream.verifyAndReset();
        }
    }

    @Test
    @Timeout(35)
    void disabledTrendingTopicsRejectsDirectCallsBeforeUpstreamReads() throws Exception {
        try (var app = start("5m", null, QuotaFixture.class)) {
            var reads = new AtomicInteger();
            app.getBean(QuotaFixture.class).expectReads(request -> {
                reads.incrementAndGet();
                throw new AssertionError("Unexpected upstream read for disabled tool");
            });
            String owner = token(app.getBean(KeyPair.class), "owner", "threads.read", RESOURCE, 300);
            session = openSession(owner);
            String list =
                    """
                    {"jsonrpc":"2.0","id":2,"method":"tools/list"}
                    """;
            assertCatalog(rpc(list, owner).path("result"));
            String call =
                    """
                    {"jsonrpc":"2.0","id":3,"method":"tools/call","params":{
                      "name":"threads_get_trending_topics","arguments":{"countryCode":"US"}}}
                    """;
            var outgoing = rpc(
                    """
                    {"jsonrpc":"2.0","id":4,"method":"tools/call","params":{
                      "name":"threads_get_my_replies","arguments":{}}}
                    """,
                    owner);
            assertFalse(outgoing.has("result"));
            assertEquals(-32602, outgoing.at("/error/code").asInt());
            assertTrue(outgoing.at("/error/message").asString().startsWith("Unknown tool:"));
            var denied = rpc(call, owner);
            assertFalse(denied.has("result"));
            assertEquals(-32602, denied.at("/error/code").asInt());
            assertTrue(denied.at("/error/message").asString().startsWith("Unknown tool:"));
            assertEquals(0, reads.get());
        }
    }

    @Test
    @Timeout(35)
    void keywordSearchPreservesMixedAuthorsAndEmptyPages() throws Exception {
        try (var app = start("5m", null, QuotaFixture.class)) {
            var upstream = app.getBean(QuotaFixture.class);
            String owner = token(app.getBean(KeyPair.class), "owner", "threads.read", RESOURCE, 300);
            session = openSession(owner);
            String tool = "threads_search_posts";
            var args = Map.of("query", "Example", "searchMode", "KEYWORD", "searchType", "RECENT", "limit", 5);

            upstream.expectOwner();
            upstream.expectKeywordSearch(
                    null,
                    """
                    {"data":[{"id":"101","username":"other"},{"id":"102","username":"fixture"},
                             {"id":"103","username":"another"}],
                     "paging":{"next":"https://example.org/next","cursors":{"after":"a+/="}}}
                    """);
            var page = readTool(owner, 2, tool, args, false);
            assertEquals(3, page.path("items").size());
            assertEquals("other", page.at("/items/0/username").asString());
            assertEquals("fixture", page.at("/items/1/username").asString());
            assertEquals("another", page.at("/items/2/username").asString());
            String cursor = page.path("nextCursor").asString();
            assertEquals("a+/=", cursor);
            upstream.verifyAndReset();

            upstream.expectOwner();
            upstream.expectKeywordSearch("a%2B%2F%3D", "{\"data\":[]}");
            var next = Map.of("query", "Example", "limit", 5, "after", cursor);
            var empty = readTool(owner, 3, tool, next, false);
            assertTrue(empty.path("items").isArray());
            assertTrue(empty.path("items").isEmpty());
            assertTrue(empty.path("nextCursor").isNull() || !empty.has("nextCursor"));
            upstream.verifyAndReset();
        }
    }

    @Test
    @Timeout(35)
    void samePublicErrorCanOriginateBeforeOrDuringTheMainRead() throws Exception {
        try (var app = start("5m", null, QuotaFixture.class)) {
            var upstream = app.getBean(QuotaFixture.class);
            String owner = token(app.getBean(KeyPair.class), "owner", "threads.read", RESOURCE, 300);
            session = openSession(owner);
            String tool = "threads_get_thread";
            var args = Map.of("threadId", "123");

            var local = readTool(owner, 2, tool, Map.of("threadId", "invalid"), true);
            assertEquals("INVALID_ARGUMENT", local.path("code").asString());
            upstream.verifyAndReset();

            upstream.expectOwnerBadRequest();
            var ownerFailure = readTool(owner, 3, tool, args, true);
            assertEquals(local, ownerFailure);
            upstream.verifyAndReset();

            upstream.expectOwner();
            upstream.expectPost(400);
            var mainFailure = readTool(owner, 4, tool, args, true);
            assertEquals(local, mainFailure);
            var meters = app.getBean(SimpleMeterRegistry.class);
            assertEquals(
                    3,
                    meters.get("threads.read.duration")
                            .tag("tool", tool)
                            .timer()
                            .count());
            assertEquals(
                    3,
                    meters.get("threads.read.calls")
                            .tags("tool", tool, "outcome", "error")
                            .counter()
                            .count());
            assertEquals(2, dispatches(meters, tool, "owner"));
            assertEquals(1, dispatches(meters, tool, "main"));
            assertEquals(0, dispatches(meters, tool, "retry"));
            assertEquals(0, meters.get("threads.read.active").gauge().value());
            upstream.verifyAndReset();
        }
    }

    @Test
    @Timeout(35)
    @ExtendWith(OutputCaptureExtension.class)
    void credentialsAndSessionStayOutOfReadAndDenialOutputs(CapturedOutput output) throws Exception {
        String[] markers;
        try (var app = start("5m", null, QuotaFixture.class)) {
            var keys = app.getBean(KeyPair.class);
            var upstream = app.getBean(QuotaFixture.class);
            var owner = token(keys, "owner", "threads.read", RESOURCE, 300);
            var expired = token(keys, "owner", "threads.read", RESOURCE, -300);
            var other = token(keys, "private-other-subject", "threads.read", RESOURCE, 300);
            session = openSession(owner);
            markers = new String[] {
                session, owner, expired, other, "private-other-subject", "fixture-secret", "private-upstream-marker"
            };
            String call =
                    """
                    {"jsonrpc":"2.0","id":%d,"method":"tools/call",
                     "params":{"name":"threads_get_profile","arguments":{}}}
                    """;
            var meters = app.getBean(SimpleMeterRegistry.class);
            for (var denial : Map.of(expired, 401, other, 403).entrySet()) {
                var response = send(call.formatted(7), denial.getKey(), null);
                assertClean("HTTP denial", response.body() + response.headers().map(), markers);
                assertEquals(denial.getValue(), response.statusCode());
                assertCleanMeters(meters, markers);
            }
            upstream.expectOwner();
            var success = send(call.formatted(9), owner, null);
            assertCleanResponse(success, markers);
            assertEquals(
                    "fixture",
                    message(success).at("/result/structuredContent/username").asString());
            upstream.verifyAndReset();
            assertCleanMeters(meters, markers);

            upstream.expectMissing("me");
            var failure = send(call.formatted(10), owner, null);
            assertCleanResponse(failure, markers);
            var result = message(failure).path("result");
            assertTrue(result.path("isError").asBoolean());
            assertEquals("NOT_FOUND", result.at("/structuredContent/code").asString());
            upstream.verifyAndReset();
            assertEquals(2, dispatches(meters, "threads_get_profile", "main"));
            assertCleanMeters(meters, markers);
        }
        assertClean("HTTP logs", output.getAll(), markers);
    }

    private void assertCleanResponse(HttpResponse<String> response, String[] markers) {
        assertEquals(200, response.statusCode());
        // The MCP transport includes the current session in the SSE event ID.
        response.body().lines().forEach(line -> {
            String value = line.startsWith("id:") ? line.replace(session, "") : line;
            assertClean("MCP response", value, markers);
        });
    }

    @Test
    @Timeout(35)
    @ExtendWith(OutputCaptureExtension.class)
    void allReadToolsBlockEquivalentCallsWithoutLeakingInputs(CapturedOutput output) throws Exception {
        try (var app = start("5m", null, QuotaFixture.class)) {
            var upstream = app.getBean(QuotaFixture.class);
            String owner = token(app.getBean(KeyPair.class), "owner", "threads.read", RESOURCE, 300);
            session = openSession(owner);
            var rejected = app.getBean(SimpleMeterRegistry.class)
                    .get("threads.loop.rejected")
                    .functionCounter();
            record Read(String tool, String path, Map<String, ?> args, Map<String, ?> equivalent) {
                Read(String tool, String path, Map<String, ?> args) {
                    this(tool, path, args, args);
                }
            }
            var post = Map.of("threadId", "123");
            var page = Map.of("limit", 25);
            var replies = Map.of("threadId", "123", "limit", 25);
            var insights = Map.of("target", "ACCOUNT", "metrics", List.of("followers_count"));
            var reads = List.of(
                    new Read("threads_get_profile", "me", Map.of()),
                    new Read("threads_get_threads", "me/threads", Map.of(), page),
                    new Read("threads_get_thread", "123", post),
                    new Read("threads_get_replies", "123/replies", post, replies),
                    new Read("threads_get_conversation", "123/conversation", post, replies),
                    new Read("threads_get_mentions", "me/mentions", Map.of(), page),
                    new Read("threads_get_insights", "me/threads_insights", insights),
                    new Read(
                            "threads_search_posts",
                            "keyword_search",
                            Map.of("query", " private-search-marker "),
                            Map.of(
                                    "query",
                                    "private-search-marker",
                                    "searchMode",
                                    "KEYWORD",
                                    "searchType",
                                    "RECENT",
                                    "limit",
                                    25)));
            int id = 2;
            for (var read : reads) {
                for (var args : List.of(read.args(), read.equivalent())) {
                    if (!read.tool().equals("threads_get_profile")) {
                        upstream.expectOwner();
                    }
                    upstream.expectMissing(read.path());
                    var error = readTool(owner, id++, read.tool(), args, true);
                    assertEquals("NOT_FOUND", error.path("code").asString(), read.tool());
                    assertRedacted(error.toString(), owner);
                    upstream.verifyAndReset();
                }
                var denied = readTool(owner, id++, read.tool(), read.args(), true);
                assertEquals("AGENT_LOOP_DETECTED", denied.path("code").asString(), read.tool());
                assertFalse(denied.path("retryable").asBoolean(true));
                assertRedacted(denied.toString(), owner);
                upstream.verifyAndReset();
            }
            assertEquals(8.0, rejected.count());

            var meters = app.getBean(SimpleMeterRegistry.class);
            var labels = meters.getMeters().stream().map(meter -> meter.getId()).toList();
            assertEquals(
                    8,
                    meters.get("threads.read.rejected")
                            .tag("reason", "loop")
                            .counter()
                            .count());
            for (var read : reads) {
                assertEquals(2, dispatches(meters, read.tool(), "main"));
                assertEquals(read.path().equals("me") ? 0 : 2, dispatches(meters, read.tool(), "owner"));
                assertEquals(
                        3,
                        meters.get("threads.read.calls")
                                .tags("tool", read.tool(), "outcome", "error")
                                .counter()
                                .count());
            }

            // Change one argument of a blocked call. Each new key must reach the main read.
            for (var read : List.of(
                    new Read("threads_get_thread", "456", Map.of("threadId", "456")),
                    new Read("threads_get_threads", "me/threads", Map.of("after", "private-cursor-marker")),
                    new Read("threads_search_posts", "keyword_search", Map.of("query", "different")))) {
                upstream.expectOwner();
                upstream.expectMissing(read.path());
                var error = readTool(owner, id++, read.tool(), read.args(), true);
                assertEquals("NOT_FOUND", error.path("code").asString(), read.tool());
                assertRedacted(error.toString(), owner);
                upstream.verifyAndReset();
            }
            assertEquals(8.0, rejected.count());
            assertEquals(
                    labels,
                    meters.getMeters().stream().map(meter -> meter.getId()).toList());
            assertRedacted(labels.toString(), owner);
            assertRedacted(output.getAll(), owner);
        }
    }

    static double dispatches(SimpleMeterRegistry meters, String tool, String phase) {
        return meters.get("threads.read.dispatches")
                .tags("tool", tool, "phase", phase)
                .counter()
                .count();
    }

    private void assertRedacted(String text, String owner) {
        for (String marker : List.of(
                "private-search-marker",
                "private-cursor-marker",
                "private-upstream-marker",
                "fixture-secret",
                session,
                owner,
                "ReadKey[")) {
            assertFalse(text.contains(marker), "Sensitive fixture value in output");
        }
    }

    @Test
    @Timeout(35)
    void successesChangedErrorsAndExhaustedRetriesDoNotCauseFalseBlocks() throws Exception {
        try (var app = start("5m", null, QuotaFixture.class)) {
            var upstream = app.getBean(QuotaFixture.class);
            String owner = token(app.getBean(KeyPair.class), "owner", "threads.read", RESOURCE, 300);
            session = openSession(owner);
            String tool = "threads_get_thread";
            var args = Map.of("threadId", "123");
            int id = 2;
            for (int status : new int[] {404, 200, 200, 404, 400, 502, 503, 504, 404, 404}) {
                upstream.expectOwner();
                upstream.expectPost(status);
                if (status >= 500) {
                    upstream.expectPost(status);
                }
                var result = readTool(owner, id++, tool, args, status != 200);
                if (status == 200) {
                    assertEquals("123", result.path("id").asString());
                } else {
                    assertEquals(
                            QuotaFixture.failure(status).problem.code().name(),
                            result.path("code").asString());
                }
                upstream.verifyAndReset();
            }
            assertEquals(
                    "AGENT_LOOP_DETECTED",
                    readTool(owner, id, tool, args, true).path("code").asString());
            upstream.verifyAndReset();
        }
    }

    @Test
    @Timeout(35)
    void repeatedPostLookupSurvivesFreshSessionsAndTokenRenewal() throws Exception {
        try (var app = start("5m", null, QuotaFixture.class)) {
            var upstream = app.getBean(QuotaFixture.class);
            var keys = app.getBean(KeyPair.class);
            String owner = token(keys, "owner", "threads.read", RESOURCE, 300);
            String renewed = token(keys, "owner", "threads.read", RESOURCE, 600);
            String tool = "threads_get_thread";
            var args = Map.of("threadId", "0");
            for (int i = 0; i < 2; i++) {
                session = openSession(owner);
                upstream.expectOwner();
                upstream.expectUnavailablePost();
                assertEquals(
                        "NOT_FOUND",
                        readTool(owner, 2, tool, args, true).path("code").asString());
                upstream.verifyAndReset();
                assertEquals(200, send(null, owner, null).statusCode());
                upstream.advance(Duration.ofSeconds(5));
            }
            session = openSession(renewed);
            // A fresh session must not spend any quota, including the owner check.
            var denied = readTool(renewed, 2, tool, args, true);
            assertEquals("AGENT_LOOP_DETECTED", denied.path("code").asString());
            assertFalse(denied.path("retryable").asBoolean(true));
            upstream.verifyAndReset();

            upstream.advance(Duration.ofSeconds(55));
            upstream.expectOwner();
            upstream.expectUnavailablePost();
            assertEquals(
                    "NOT_FOUND",
                    readTool(renewed, 3, tool, args, true).path("code").asString());
            upstream.verifyAndReset();
        }
    }

    @Test
    @Timeout(35)
    void repeatedReadsStopBeforeOwnerVerificationAndResumeAtExpiry() throws Exception {
        try (var app = start("5m", null, QuotaFixture.class)) {
            var upstream = app.getBean(QuotaFixture.class);
            String owner = token(app.getBean(KeyPair.class), "owner", "threads.read", RESOURCE, 300);
            session = openSession(owner);
            String tool = "threads_get_thread";
            var args = Map.of("threadId", "123");
            for (int i = 0; i < 2; i++) {
                upstream.expectOwner();
                upstream.expectPost(404);
                var result = readTool(owner, i + 2, tool, args, true);
                assertEquals("NOT_FOUND", result.path("code").asString());
                upstream.verifyAndReset();
            }

            var rejected = app.getBean(SimpleMeterRegistry.class)
                    .get("threads.loop.rejected")
                    .functionCounter();
            assertTrue(rejected.getId().getTags().isEmpty());
            assertEquals(0.0, rejected.count());
            // No HTTP requests are expected, even for GET /me.
            for (int i = 0; i < 10; i++) {
                if (i == 9) {
                    upstream.advance(Duration.ofMillis(59999));
                }
                var error = readTool(owner, i + 4, tool, args, true);
                assertEquals("AGENT_LOOP_DETECTED", error.path("code").asString());
                assertFalse(error.path("retryable").asBoolean(true));
                assertTrue(error.path("retryAfterSeconds").isNull());
            }
            upstream.verifyAndReset();
            assertEquals(10.0, rejected.count());
            upstream.advance(Duration.ofMillis(1));
            upstream.expectOwner();
            upstream.expectPost(200);
            assertEquals(
                    "123", readTool(owner, 14, tool, args, false).path("id").asString());
            assertEquals(10.0, rejected.count());
            upstream.verifyAndReset();
        }
    }

    @Test
    @Timeout(35)
    void ownerBlockCountsFinalReadOnceAndYieldsToSharedCooldown() throws Exception {
        try (var app = start("5m", null, QuotaFixture.class)) {
            var upstream = app.getBean(QuotaFixture.class);
            String owner = token(app.getBean(KeyPair.class), "owner", "threads.read", RESOURCE, 300);
            String first = openSession(owner);
            String second = openSession(owner);
            String tool = "threads_get_thread";
            var args = Map.of("threadId", "123");
            session = first;
            for (int i = 0; i < 2; i++) {
                upstream.expectOwner();
                upstream.expectPost(503);
                upstream.expectPost(400);
                var error = readTool(owner, i + 2, tool, args, true);
                assertEquals("INVALID_ARGUMENT", error.path("code").asString());
                upstream.verifyAndReset();
            }
            assertEquals(
                    "AGENT_LOOP_DETECTED",
                    readTool(owner, 4, tool, args, true).path("code").asString());
            upstream.verifyAndReset();

            session = second;
            assertEquals(
                    "AGENT_LOOP_DETECTED",
                    readTool(owner, 2, tool, args, true).path("code").asString());
            upstream.verifyAndReset();
            upstream.expectProfileRateLimit();
            assertEquals(
                    "RATE_LIMITED",
                    readTool(owner, 3, "threads_get_profile", Map.of(), true)
                            .path("code")
                            .asString());
            upstream.verifyAndReset();
            var meters = app.getBean(SimpleMeterRegistry.class);
            var quota =
                    meters.get("threads.read.rejected").tag("reason", "quota").counter();
            assertEquals(0, quota.count());
            assertEquals(1, dispatches(meters, "threads_get_profile", "main"));
            upstream.advance(Duration.ofSeconds(15));
            session = first;
            var limited = readTool(owner, 6, tool, args, true);
            assertEquals("RATE_LIMITED", limited.path("code").asString());
            assertEquals(45, limited.path("retryAfterSeconds").asInt());
            assertEquals(1, quota.count());
            assertEquals(2, dispatches(meters, tool, "owner"));
            assertEquals(2, dispatches(meters, tool, "main"));
            assertEquals(2, dispatches(meters, tool, "retry"));
            assertEquals(0, meters.get("threads.read.active").gauge().value());
            upstream.verifyAndReset();
        }
    }

    @Test
    @Timeout(35)
    void cooldownIsSharedBeforeOwnerChecksAndExpiresAcrossSessions() throws Exception {
        try (var app = start("5m", null, QuotaFixture.class)) {
            var upstream = app.getBean(QuotaFixture.class);
            String owner = token(app.getBean(KeyPair.class), "owner", "threads.read", RESOURCE, 300);
            var first = openSession(owner);
            var second = openSession(owner);
            assertNotEquals(first, second);
            var args = Map.of("threadId", "123");
            session = first;
            upstream.expectOwner();
            upstream.expectPost(429);
            var refused = readTool(owner, 1, "threads_get_thread", args, true);
            assertEquals(60, refused.path("retryAfterSeconds").asInt());
            upstream.verifyAndReset();

            // No upstream expectations during the pause, including GET /me.
            upstream.advance(Duration.ofSeconds(15));
            for (int i = 0; i < 10; i++) {
                session = i % 2 == 0 ? second : first;
                if (i == 9) {
                    upstream.advance(Duration.ofMillis(44500));
                }
                var error = readTool(owner, i + 2, "threads_get_thread", args, true);
                assertEquals("RATE_LIMITED", error.path("code").asString());
                assertEquals(i == 9 ? 1 : 45, error.path("retryAfterSeconds").asInt());
            }
            upstream.verifyAndReset();
            upstream.advance(Duration.ofMillis(500));
            upstream.expectOwner();
            upstream.expectPost(200);
            session = second;
            assertEquals(
                    "123",
                    readTool(owner, 12, "threads_get_thread", args, false)
                            .path("id")
                            .asString());
            upstream.verifyAndReset();

            // The retry spends its own slot. A 429 on that attempt also blocks the other session.
            upstream.expectOwner();
            upstream.expectPost(503);
            upstream.expectPost(429);
            var limited = readTool(owner, 13, "threads_get_thread", args, true);
            assertEquals("RATE_LIMITED", limited.path("code").asString());
            assertEquals(60, limited.path("retryAfterSeconds").asInt());
            upstream.verifyAndReset();

            upstream.advance(Duration.ofSeconds(15));
            session = first;
            var blocked = readTool(owner, 14, "threads_get_thread", args, true);
            assertEquals("RATE_LIMITED", blocked.path("code").asString());
            assertEquals(45, blocked.path("retryAfterSeconds").asInt());
            upstream.verifyAndReset();
        }
    }

    @Test
    @Timeout(35)
    void parallelSessionsExpireAndReconnect() throws Exception {
        try (var app = start("1s");
                var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            String owner = token(app.getBean(KeyPair.class), "owner", "threads.read", RESOURCE, 300);
            String first = openSession(owner);
            String second = openSession(owner);
            assertNotEquals(first, second);
            var versions = List.of("2025-11-25");
            String list =
                    """
                    {"jsonrpc":"2.0","id":11,"method":"tools/list"}
                    """;
            String ping = """
                    {"jsonrpc":"2.0","id":22,"method":"ping"}
                    """;
            var a = pool.submit(() -> sendWithHeaders(list, owner, null, first, versions));
            var b = pool.submit(() -> sendWithHeaders(ping, owner, null, second, versions));
            var listing = message(a.get());
            var pong = message(b.get());
            assertEquals(11, listing.path("id").asInt());
            assertCatalog(listing.path("result"));
            assertEquals(22, pong.path("id").asInt());
            assertTrue(pong.path("result").isEmpty());

            // The provider sweeps every idle interval. Polling a session would keep it alive.
            Thread.sleep(Duration.ofSeconds(3));
            assertEquals(
                    404, sendWithHeaders(list, owner, null, first, versions).statusCode());
            assertEquals(
                    404, sendWithHeaders(ping, owner, null, second, versions).statusCode());
            session = openSession(owner);
            assertNotEquals(first, session);
            assertCatalog(rpc(list, owner).path("result"));
        }
    }

    @Test
    @Timeout(35)
    void authenticatedSession() throws Exception {
        try (var app = start("15m")) {
            var keys = app.getBean(KeyPair.class);
            String owner = token(keys, "owner", "threads.read", RESOURCE, 300);
            var meta = client.send(
                    HttpRequest.newBuilder(URI.create(base + HttpSettings.METADATA))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, meta.statusCode());
            var metadata = JsonMapper.shared().readTree(meta.body());
            assertEquals(RESOURCE, metadata.path("resource").asString());
            assertEquals(ISSUER, metadata.at("/authorization_servers/0").asString());
            assertEquals("threads.read", metadata.at("/scopes_supported/0").asString());
            assertEquals(
                    "[\"header\"]", metadata.path("bearer_methods_supported").toString());
            assertFalse(
                    metadata.path("tls_client_certificate_bound_access_tokens").asBoolean());
            var get = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/mcp")).build(), HttpResponse.BodyHandlers.discarding());
            assertEquals(401, get.statusCode());
            var challenge = send(INIT, null, null);
            assertEquals(401, challenge.statusCode());
            assertTrue(challenge
                    .headers()
                    .firstValue("WWW-Authenticate")
                    .orElseThrow()
                    .contains(HttpSettings.METADATA));
            assertEquals(403, send(INIT, owner, "https://other.example.org").statusCode());
            assertEquals(401, send(INIT, "malformed", null).statusCode());
            var otherKey = KeyPairGenerator.getInstance("RSA").generateKeyPair();
            assertEquals(
                    401,
                    send(INIT, token(otherKey, "owner", "threads.read", RESOURCE, 300), null)
                            .statusCode());
            assertEquals(
                    401,
                    send(INIT, token(keys, "owner", "threads.read", ISSUER, 300), null)
                            .statusCode());
            assertEquals(
                    401,
                    send(INIT, token(keys, "owner", "threads.read", RESOURCE, -300), null)
                            .statusCode());
            assertEquals(
                    403,
                    send(INIT, token(keys, "owner", "other", RESOURCE, 300), null)
                            .statusCode());
            var init = send(INIT, owner, "https://allowed.example.org");
            assertEquals(200, init.statusCode(), init::body);
            assertTrue(init.body().contains("2025-11-25"));
            var second = send(INIT, owner, null);
            session = init.headers().firstValue("Mcp-Session-Id").orElseThrow();
            String secondId = second.headers().firstValue("Mcp-Session-Id").orElseThrow();
            assertNotEquals(session, secondId);
            assertEquals(
                    202,
                    send(
                                    """
                    {"jsonrpc":"2.0","method":"notifications/initialized"}
                    """,
                                    owner,
                                    null)
                            .statusCode());
            String list =
                    """
                    {"jsonrpc":"2.0","id":2,"method":"tools/list"}
                    """;
            assertEquals(401, send(list, null, null).statusCode());
            assertEquals(
                    403,
                    send(list, token(keys, "another", "threads.read", RESOURCE, 300), null)
                            .statusCode());
            for (var versions : List.of(
                    List.of("invalid"),
                    List.of("2099-01-01"),
                    List.of(""),
                    List.of("2025-11-25", "2025-11-25"),
                    List.of("2025-11-25, 2099-01-01"))) {
                var rejected = sendWithHeaders(list, owner, null, session, versions);
                assertEquals(400, rejected.statusCode(), versions::toString);
                assertTrue(rejected.body().isEmpty());
            }
            assertEquals(
                    401,
                    sendWithHeaders(list, null, null, session, List.of("invalid"))
                            .statusCode());
            assertEquals(
                    400,
                    sendWithHeaders(null, owner, null, session, List.of("invalid"))
                            .statusCode());
            assertEquals(
                    200, sendWithHeaders(list, owner, null, session, List.of()).statusCode());
            var catalog = rpc(list, owner).path("result");
            assertCatalog(catalog);
            // Only public names from the authenticated fixture, never the full response.
            Files.write(
                    Path.of("target", "http-tools.txt"),
                    catalog.path("tools")
                            .valueStream()
                            .map(tool -> tool.path("name").asString())
                            .sorted()
                            .toList());
            String call =
                    """
                    {"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"%s","arguments":{}}}
                    """;
            for (var name : List.of(
                    "threads_create_thread",
                    "threads_reply_to_thread",
                    "threads_prepare_image",
                    "threads_publish_image",
                    "threads_check_image_connection")) {
                var denied = rpc(call.formatted(name), owner);
                assertTrue(denied.has("error") || denied.at("/result/isError").asBoolean());
            }
            String read = call.formatted("threads_get_profile");
            // The first upstream fixture is the profile. Rejected calls must leave it untouched.
            assertEquals(401, send(read, null, null).statusCode());
            assertEquals(403, send(read, owner, "https://other.example.org").statusCode());
            assertEquals(
                    400,
                    sendWithHeaders(read, owner, null, session, List.of("invalid"))
                            .statusCode());
            var profile = rpc(read, owner);
            assertEquals(
                    "fixture", profile.at("/result/structuredContent/username").asString());
            var search = rpc(
                    """
                    {"jsonrpc":"2.0","id":4,"method":"tools/call","params":{
                      "name":"threads_search_posts","arguments":{"query":"Spring AI"}}}
                    """,
                    owner);
            assertEquals(
                    "post_author",
                    search.at("/result/structuredContent/items/0/username").asString());
            var mentions = rpc(call.formatted("threads_get_mentions"), owner);
            assertTrue(mentions.at("/result/structuredContent/items").isArray());
            assertTrue(mentions.at("/result/structuredContent/items").isEmpty());
            assertEquals(
                    "123",
                    readTool(owner, 5, "threads_get_threads", Map.of(), false)
                            .at("/items/0/id")
                            .asString());
            assertEquals(
                    "123",
                    readTool(owner, 6, "threads_get_thread", Map.of("threadId", "123"), false)
                            .get("id")
                            .asString());
            String insights = "threads_get_insights";
            var invalid = readTool(
                    owner, 7, insights, Map.of("target", "ACCOUNT", "metrics", List.of("follower_demographics")), true);
            assertEquals("INVALID_ARGUMENT", invalid.get("code").asString());
            var account = readTool(
                    owner, 8, insights, Map.of("target", "ACCOUNT", "metrics", List.of("views", "clicks")), false);
            assertEquals(12, account.at("/items/0/values/0/value").asInt());
            assertFalse(account.at("/items/0").has("breakdowns"));
            assertEquals(
                    "https://example.org/a",
                    account.at("/items/1/linkTotalValues/0/linkUrl").asString());
            assertEquals(0, account.at("/items/1/linkTotalValues/0/value").asInt(-1));
            var demographics = readTool(
                    owner,
                    9,
                    insights,
                    Map.of("target", "ACCOUNT", "metrics", List.of("follower_demographics"), "breakdown", "city"),
                    false);
            var group = demographics.at("/items/0/breakdowns/0");
            assertEquals("city", group.at("/dimensionKeys/0").asString());
            assertEquals(
                    "Example City", group.at("/results/0/dimensionValues/0").asString());
            assertEquals(0, group.at("/results/0/value").asInt(-1));
            var post = readTool(
                    owner,
                    10,
                    insights,
                    Map.of("target", "POST", "threadId", "123", "metrics", List.of("shares", "reposts")),
                    false);
            assertEquals("shares", post.at("/items/0/metric").asString());
            assertEquals(0, post.at("/items/0/values/0/value").asInt(-1));
            assertEquals("reposts", post.at("/items/1/metric").asString());
            assertEquals(4, post.at("/items/1/values/0/value").asInt());

            var replies = readTool(owner, 11, "threads_get_replies", Map.of("threadId", "123"), false);
            assertEquals(1, replies.path("items").size());
            assertEquals("456", replies.at("/items/0/id").asString());
            assertEquals("next1", replies.path("nextCursor").asString());

            var conversation = readTool(owner, 12, "threads_get_conversation", Map.of("threadId", "123"), false);
            assertEquals(2, conversation.path("items").size());
            assertEquals("789", conversation.at("/items/1/id").asString());
            assertEquals("next2", conversation.path("nextCursor").asString());
            assertEquals(2, send(null, owner, null).statusCode() / 100);
            assertEquals(404, send(list, owner, null).statusCode());
            session = secondId;
            assertEquals(2, send(null, owner, null).statusCode() / 100);
        }
    }

    @Test
    @EnabledOnOs({OS.MAC, OS.LINUX})
    @Timeout(40)
    void managedSession(@TempDir Path temp) throws Exception {
        var file = ManagedFixture.seed(temp);
        try (var app = start("15m", file)) {
            var keys = app.getBean(KeyPair.class);
            var owner = token(keys, "owner", "threads.read", RESOURCE, 300);
            session = openSession(owner);
            assertCatalog(rpc(
                            """
                    {"jsonrpc":"2.0","id":2,"method":"tools/list"}
                    """,
                            owner)
                    .path("result"));
            String call =
                    """
                    {"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"%s","arguments":{}}}
                    """;
            String read = call.formatted("threads_get_profile");
            assertEquals(401, send(read, "fixture-secret-old", null).statusCode());
            assertEquals(
                    403,
                    send(read, token(keys, "another", "threads.read", RESOURCE, 300), null)
                            .statusCode());
            assertEquals(List.of("verify-old"), Files.readAllLines(file.resolveSibling("events")));
            assertEquals("before", managedUsername(read, owner));
            await().until(() -> managedUsername(read, owner).equals("after"));
            assertEquals(401, send(read, "fixture-secret-new", null).statusCode());
            for (var name : List.of(
                    "threads_create_thread",
                    "threads_reply_to_thread",
                    "threads_prepare_image",
                    "threads_publish_image",
                    "threads_check_image_connection")) {
                var denied = rpc(call.formatted(name), owner);
                assertTrue(denied.has("error") || denied.at("/result/isError").asBoolean());
            }
            assertEquals(2, send(null, owner, null).statusCode() / 100);
        }
        assertEquals(List.of("verify-old", "refresh", "verify-new"), Files.readAllLines(file.resolveSibling("events")));
    }

    private String managedUsername(String read, String owner) throws Exception {
        var response = send(read, owner, null);
        assertFalse(
                response.body().contains("fixture-secret") || response.body().contains(owner));
        return message(response).at("/result/structuredContent/username").asString();
    }
}
