package ru.letenkov.threadsmcp.mcp;

import java.io.BufferedReader;
import java.io.PrintWriter;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import fixture.CombinedReads;
import fixture.FixtureServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.ManagedFixture;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ru.letenkov.threadsmcp.ToolCatalog.assertLocalCatalog;

class StdioTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private BufferedReader out;
    private PrintWriter in;
    private int id;

    JsonNode rpc(String method, Object params) throws Exception {
        in.println(JSON.writeValueAsString(Map.of("jsonrpc", "2.0", "id", ++id, "method", method, "params", params)));
        String line = out.readLine();
        assertNotNull(line);
        assertFalse(line.contains("fixture-secret") || line.contains("raw error") || line.contains("example.org/page"));
        JsonNode msg = JSON.readTree(line);
        assertEquals("2.0", msg.path("jsonrpc").asString());
        assertEquals(id, msg.path("id").asInt());
        assertFalse(msg.has("error"), line);
        return msg.get("result");
    }

    private JsonNode call(String name, Object args, boolean error) throws Exception {
        return invoke("threads_get_" + name, args, error);
    }

    private JsonNode invoke(String name, Object args, boolean error) throws Exception {
        var result = rpc("tools/call", Map.of("name", name, "arguments", args));
        assertEquals(error, result.path("isError").asBoolean(), result::toString);
        var body = result.get("structuredContent");
        assertEquals(body, JSON.readTree(result.at("/content/0/text").asString()));
        System.out.println(name + " " + body);
        return body;
    }

    private void invalidSchema(String name, Map<String, ?> args) throws Exception {
        var result = rpc("tools/call", Map.of("name", name, "arguments", args));
        assertTrue(result.path("isError").asBoolean());
        assertTrue(result.at("/content/0/text").asString().contains("INVALID_ARGUMENT"), result::toString);
        assertFalse(result.toString().contains("private-marker"));
    }

    @ParameterizedTest
    @ValueSource(ints = {8, 9, 10})
    @EnabledOnOs({OS.MAC, OS.LINUX})
    @Timeout(75)
    void managedSession(int count, @TempDir Path temp) throws Exception {
        Path file = ManagedFixture.seed(temp);
        managedProcess(file, count, false, Map.of());
        var expected = new java.util.ArrayList<>(List.of("verify-old", "refresh", "verify-new"));
        if (count == 10) {
            expected.add("post");
        }
        if (count == 8) {
            managedProcess(file, count, true, Map.of());
            expected.add("verify-new");
        }
        assertEquals(expected, Files.readAllLines(file.resolveSibling("events")));
    }

    private void managedProcess(Path file, int count, boolean restart, Map<String, String> options) throws Exception {
        var log = file.resolveSibling(restart ? "restart.log" : "startup.log");
        var child = ManagedFixture.startStdio(file, log, 42, true, count, options);
        try {
            initialize(child);
            assertLocalCatalog(
                    rpc("tools/list", Map.of()),
                    switch (count) {
                        case 8 -> new String[0];
                        case 9 -> new String[] {"threads_bootstrap_ping"};
                        case 10 -> new String[] {"threads_create_thread", "threads_reply_to_thread"};
                        default -> throw new AssertionError(count);
                    });
            if (!restart) {
                assertEquals(
                        "before",
                        call("profile", Map.of(), false).path("username").asString());
                await().until(() -> call("profile", Map.of(), false)
                        .path("username")
                        .asString()
                        .equals("after"));
            } else {
                assertEquals(
                        "after",
                        call("profile", Map.of(), false).path("username").asString());
            }
            if (count == 10) {
                assertEquals(
                        "PUBLISH_OUTCOME_UNKNOWN",
                        invoke("threads_create_thread", Map.of("text", "test"), true)
                                .path("code")
                                .asString());
            }
            finish(child);
        } finally {
            stop(child, log);
        }
    }

    private static final Map<String, String> SHARED = Map.of("THREADS_TOKEN_SHARED_ENABLED", "true");

    @ParameterizedTest
    @ValueSource(ints = {8, 9, 10, 0})
    @EnabledOnOs({OS.MAC, OS.LINUX})
    @Timeout(75)
    void desktopCatalog(int count, @TempDir Path temp) throws Exception {
        var home = temp.toRealPath();
        var dir = Files.move(ManagedFixture.seedShared(home).getParent(), home.resolve(".threads-mcp"));
        var config = Files.createFile(
                dir.resolve("config.properties"),
                java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
                        java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
        String owner = "threads.user-id=42\n";
        Files.writeString(
                config,
                owner
                        + (count >= 9 ? "threads.publish-enabled=true\n" : "")
                        + (count == 10 || count == 0 ? "threads.reply-enabled=true\n" : ""));
        try (var channel = FileChannel.open(dir.resolve("token.json.lock"), StandardOpenOption.WRITE);
                var writer = channel.lock()) {
            desktopSession(home, count, true);
            if (count == 10) {
                desktopSession(home, 10, false);
                assertEquals(owner, Files.readString(config));
                desktopSession(home, 8, true);
            }
        }
        var events = dir.resolve("events");
        if (count == 0) {
            assertFalse(Files.exists(events));
        } else {
            assertEquals(java.util.Collections.nCopies(count == 10 ? 3 : 1, "verify-old"), Files.readAllLines(events));
        }
    }

    private void absentTool(String name, Map<String, String> arguments) throws Exception {
        in.println(JSON.writeValueAsString(Map.of(
                "jsonrpc",
                "2.0",
                "id",
                ++id,
                "method",
                "tools/call",
                "params",
                Map.of("name", name, "arguments", arguments))));
        var response = JSON.readTree(out.readLine());
        assertEquals(id, response.path("id").asInt());
        assertTrue(response.has("error") || response.at("/result/isError").asBoolean(), response::toString);
    }

    private void desktopSession(Path home, int count, boolean forms) throws Exception {
        var log = home.resolve("desktop.log");
        var child = ManagedFixture.startDesktop(home, log);
        try {
            if (count == 0) {
                assertTrue(child.waitFor(15, TimeUnit.SECONDS));
                assertNotEquals(0, child.exitValue());
                assertTrue(Files.readString(log).contains("Check private config.properties"));
                return;
            }
            initialize(child, forms);
            String post = "threads_create_thread";
            String reply = "threads_reply_to_thread";
            assertLocalCatalog(
                    rpc("tools/list", Map.of()),
                    switch (count) {
                        case 8 -> new String[0];
                        case 9 -> new String[] {post};
                        case 10 -> new String[] {post, reply};
                        default -> throw new AssertionError(count);
                    });
            assertEquals(
                    "before", call("profile", Map.of(), false).path("username").asString());
            var found = invoke(
                    "threads_search_posts", Map.of("query", "Java", "searchMode", "TAG", "searchType", "TOP"), false);
            assertEquals("fixture_author", found.at("/items/0/username").asString());
            assertTrue(call("mentions", Map.of(), false).get("items").isEmpty());
            var mine = call("my_replies", Map.of(), false);
            assertEquals("101", mine.at("/items/0/rootPostId").asString());
            assertEquals("102", mine.at("/items/0/repliedToId").asString());
            assertTrue(mine.path("nextCursor").isNull());
            if (count < 9) {
                absentTool(post, Map.of("text", "test"));
            }
            if (count < 10) {
                absentTool(reply, Map.of("text", "test", "threadId", "73"));
            }
            String code = forms ? "WRITE_DISABLED" : "FORM_UNAVAILABLE";
            if (count >= 9) {
                invalidSchema(post, Map.of("text", "test", "confirmed", true));
                assertEquals(
                        code,
                        invoke(post, Map.of("text", "test"), true).path("code").asString());
            }
            if (count == 10) {
                var args = Map.of("text", "test", "threadId", "73");
                assertEquals(code, invoke(reply, args, true).path("code").asString());
                if (!forms) {
                    Files.writeString(home.resolve(".threads-mcp/config.properties"), "threads.user-id=42\n");
                    assertEquals(
                            "WRITE_DISABLED",
                            invoke(reply, args, true).path("code").asString());
                    assertEquals(
                            "WRITE_DISABLED",
                            invoke(post, Map.of("text", "test"), true)
                                    .path("code")
                                    .asString());
                }
            }
            finish(child);
        } finally {
            stop(child, log);
        }
    }

    @Test
    @EnabledOnOs({OS.MAC, OS.LINUX})
    @Timeout(75)
    void sharedWriterRenewsAndRestarts(@TempDir Path temp) throws Exception {
        var file = ManagedFixture.seedShared(temp);
        managedProcess(file, 8, false, SHARED);
        var saved = JSON.readTree(Files.readAllBytes(file));
        assertEquals(2, saved.path("generation").asInt());
        assertEquals("READY", saved.path("phase").asString());
        managedProcess(file, 8, true, SHARED);
        assertEquals(
                List.of("verify-old", "refresh", "verify-new", "verify-new"),
                Files.readAllLines(file.resolveSibling("events")));
    }

    @Test
    @EnabledOnOs({OS.MAC, OS.LINUX})
    @Timeout(30)
    void sharedReaderFailsClosedAfterCorruption(@TempDir Path temp) throws Exception {
        var file = ManagedFixture.seedShared(temp);
        var log = file.resolveSibling("reader.log");
        try (var channel = FileChannel.open(file.resolveSibling("token.json.lock"), StandardOpenOption.WRITE);
                var writer = channel.lock()) {
            var child = ManagedFixture.startStdio(file, log, 42, true, 8, SHARED);
            try {
                initialize(child);
                assertLocalCatalog(rpc("tools/list", Map.of()));
                assertEquals(
                        "before",
                        call("profile", Map.of(), false).path("username").asString());
                Files.writeString(file, "{}");
                assertEquals(
                        "NOT_AUTHORIZED",
                        call("profile", Map.of(), true).path("code").asString());
                finish(child);
            } finally {
                stop(child, log);
            }
        }
        assertEquals(List.of("verify-old"), Files.readAllLines(file.resolveSibling("events")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"v1", "owner", "policy", "ping", "write", "manual", "http"})
    @EnabledOnOs({OS.MAC, OS.LINUX})
    @Timeout(30)
    void sharedStartupFailsClosed(String reason, @TempDir Path temp) throws Exception {
        var file = reason.equals("v1") ? ManagedFixture.seed(temp) : ManagedFixture.seedShared(temp);
        var original = Files.readAllBytes(file);
        int count = reason.equals("ping") ? 9 : reason.equals("write") ? 10 : 8;
        var options = new HashMap<>(SHARED);
        if (reason.equals("policy")) {
            options.put("THREADS_TOKEN_REFRESH_THRESHOLD_DAYS", "5");
        }
        if (reason.equals("manual")) {
            options.put("THREADS_ACCESS_TOKEN", "fixture-secret");
        }
        if (reason.equals("http")) {
            options.put("SPRING_PROFILES_ACTIVE", "streamable-http");
            options.put("SPRING_MAIN_WEB_APPLICATION_TYPE", "none");
        }
        var log = file.resolveSibling("refused.log");
        var child = ManagedFixture.startStdio(file, log, reason.equals("owner") ? 43 : 42, true, count, options);
        try {
            assertTrue(child.waitFor(15, TimeUnit.SECONDS));
            assertNotEquals(0, child.exitValue());
            assertEquals(-1, child.getInputStream().read());
            var message = Files.readString(log);
            assertTrue(message.contains(
                    count != 8 || reason.equals("manual") || reason.equals("http")
                            ? "Shared tokens require read-only STDIO"
                            : "Check existing v2 storage"));
            assertArrayEquals(original, Files.readAllBytes(file));
            assertFalse(Files.exists(file.resolveSibling("events")));
        } finally {
            stop(child, log);
        }
    }

    private static final Map<String, ?> INIT = Map.of(
            "protocolVersion",
            "2025-11-25",
            "capabilities",
            Map.of(),
            "clientInfo",
            Map.of("name", "test", "version", "1"));

    void initialize(Process child) throws Exception {
        initialize(child, false);
    }

    private void initialize(Process child, boolean forms) throws Exception {
        out = child.inputReader();
        in = new PrintWriter(child.outputWriter(), true);
        var params = new HashMap<String, Object>(INIT);
        if (forms) {
            params.put("capabilities", Map.of("elicitation", Map.of("form", Map.of())));
        }
        rpc("initialize", params);
        in.println("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
    }

    void finish(Process child) throws Exception {
        in.close();
        assertTrue(child.waitFor(10, TimeUnit.SECONDS), "Expected shutdown after EOF");
        assertEquals(0, child.exitValue());
        assertNull(out.readLine());
    }

    private static void stop(Process child, Path log) throws Exception {
        if (child.isAlive()) {
            child.destroyForcibly();
        }
        assertTrue(child.waitFor(5, TimeUnit.SECONDS));
        assertFalse(Files.readString(log).contains("fixture-secret"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @EnabledOnOs({OS.MAC, OS.LINUX})
    @Timeout(90)
    void exclusiveV1Store(boolean refresh, @TempDir Path temp) throws Exception {
        var file = ManagedFixture.seed(temp);
        var log = file.resolveSibling("holder.log");
        var holder = ManagedFixture.startStdio(file, log, 42, refresh, 8);
        String expected = refresh ? "after" : "before";
        try {
            initialize(holder);
            assertEquals(
                    "before", call("profile", Map.of(), false).path("username").asString());
            if (refresh) {
                await().until(() -> call("profile", Map.of(), false)
                        .path("username")
                        .asString()
                        .equals(expected));
            }
            assertRejected(file, 42, refresh, "Check token file location, private permissions and exclusive access");
            assertEquals(
                    expected, call("profile", Map.of(), false).path("username").asString());
            finish(holder);
        } finally {
            stop(holder, log);
        }

        // Test account binding only after the lock is free.
        assertRejected(file, 43, refresh, "Check private token storage, format and account ID");
        var restartLog = file.resolveSibling("reopened.log");
        var reopened = ManagedFixture.startStdio(file, restartLog, 42, refresh, 8);
        try {
            initialize(reopened);
            assertEquals(
                    expected, call("profile", Map.of(), false).path("username").asString());
            finish(reopened);
        } finally {
            stop(reopened, restartLog);
        }
        assertEquals(
                refresh
                        ? List.of("verify-old", "refresh", "verify-new", "verify-new")
                        : List.of("verify-old", "verify-old"),
                Files.readAllLines(file.resolveSibling("events")));
    }

    private static void assertRejected(Path file, int owner, boolean refresh, String reason) throws Exception {
        var log = file.resolveSibling("rejected-" + owner + ".log");
        var child = ManagedFixture.startStdio(file, log, owner, refresh, 8);
        try {
            var input = child.outputWriter();
            input.write(
                    JSON.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", "initialize", "params", INIT)));
            input.newLine();
            input.flush();
            assertTrue(child.waitFor(15, TimeUnit.SECONDS), "Expected startup failure before initialize");
            assertNotEquals(0, child.exitValue());
            assertEquals(-1, child.getInputStream().read(), "Unexpected STDIO response");
            assertTrue(Files.readString(log).contains(reason), "Unexpected startup failure");
        } finally {
            stop(child, log);
        }
    }

    @Test
    @Timeout(40)
    void combinedReadProtections(@TempDir Path temp) throws Exception {
        var log = temp.resolve("stderr");
        var builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                CombinedReads.class.getName(),
                "--spring.config.location=classpath:/application.yml",
                "--threads.resilience.single-flight.enabled=true");
        builder.environment().clear();
        builder.environment().put("THREADS_ACCESS_TOKEN", "fixture-secret");
        builder.environment().put("THREADS_USER_ID", "42");
        var child = builder.redirectError(log.toFile()).start();
        try {
            child.onExit().orTimeout(30, TimeUnit.SECONDS).exceptionally(e -> child.destroyForcibly());
            initialize(child);
            assertLocalCatalog(rpc("tools/list", Map.of()));
            CombinedReads.verifyReads((requestId, tool, args, error) -> invoke(tool, args, error));
            finish(child);
        } finally {
            stop(child, log);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Timeout(40)
    void protocol(boolean writes, @TempDir Path temp) throws Exception {
        var log = temp.resolve("stderr");
        var builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                FixtureServer.class.getName(),
                "--spring.config.location=classpath:/application.yml");
        builder.environment().clear();
        builder.environment().put("THREADS_ACCESS_TOKEN", "fixture-secret");
        if (writes) {
            builder.environment().put("THREADS_WRITE_ENABLED", "true");
            builder.command().add("--threads.resilience.single-flight.enabled=true");
        }
        var child = builder.redirectError(log.toFile()).start();
        try {
            child.onExit()
                    .orTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                    .exceptionally(e -> child.destroyForcibly());
            initialize(child);
            var listing = rpc("tools/list", Map.of());
            var writeNames = Set.of("threads_create_thread", "threads_reply_to_thread");
            if (writes) {
                assertLocalCatalog(listing, "threads_create_thread", "threads_reply_to_thread");
            } else {
                assertLocalCatalog(listing);
            }
            for (var tool : listing.get("tools")) {
                String name = tool.get("name").asString();
                if (writeNames.contains(name)) {
                    var fields = name.equals("threads_create_thread") ? Set.of("text") : Set.of("threadId", "text");
                    assertEquals(fields, tool.at("/inputSchema/properties").propertyNames());
                    assertEquals(
                            fields,
                            tool.at("/inputSchema/required")
                                    .valueStream()
                                    .map(JsonNode::asString)
                                    .collect(Collectors.toSet()));
                }
            }
            invalidSchema("threads_search_posts", Map.of());
            invalidSchema("threads_search_posts", java.util.Collections.singletonMap("query", null));
            invalidSchema("threads_search_posts", Map.of("query", "test", "access_token", "private-marker"));
            invalidSchema("threads_get_mentions", Map.of("username", "private-marker"));
            invalidSchema("threads_get_mentions", Map.of("until", "private-marker"));
            assertEquals(
                    "INVALID_ARGUMENT",
                    invoke("threads_search_posts", Map.of("query", " "), true)
                            .get("code")
                            .asString());
            assertEquals(
                    "INVALID_ARGUMENT",
                    call("mentions", Map.of("since", 1), true).get("code").asString());
            // These must not consume any of the subsequent HTTP expectations.
            invalidSchema("threads_get_profile", Map.of("private-marker", "extra"));
            invalidSchema("threads_get_threads", Map.of("limit", 1.5));
            invalidSchema("threads_get_threads", Map.of("limit", "private-marker"));
            invalidSchema("threads_get_thread", Map.of());
            invalidSchema("threads_get_thread", Map.of("threadId", "123", "text", "extra"));
            invalidSchema("threads_get_threads", Map.of("page", 2));
            invalidSchema("threads_get_insights", Map.of("target", "ACCOUNT", "metrics", List.of("views"), "other", 0));
            invalidSchema(
                    "threads_get_insights",
                    Map.of(
                            "target",
                            "ACCOUNT",
                            "metrics",
                            List.of("follower_demographics"),
                            "breakdown",
                            List.of("age")));
            invalidSchema(
                    "threads_get_insights",
                    Map.of("target", "ACCOUNT", "metrics", List.of("follower_demographics"), "breakdown", "language"));
            invalidSchema("threads_get_my_replies", Map.of("userId", "123"));
            invalidSchema("threads_get_my_replies", Map.of("token", "private-marker"));
            invalidSchema("threads_get_replies", Map.of("threadId", "123", "other", 0));
            invalidSchema("threads_get_conversation", Map.of("threadId", "123", "other", 0));
            assertEquals(
                    "INVALID_ARGUMENT",
                    call("threads", Map.of("limit", 0), true).get("code").asString());
            assertEquals(
                    "INVALID_ARGUMENT",
                    call("threads", Map.of("limit", 51), true).get("code").asString());
            assertEquals(
                    "fixture", call("profile", Map.of(), false).get("username").asString());
            var search = invoke("threads_search_posts", Map.of("query", "Spring AI"), false);
            assertEquals("post_author", search.at("/items/0/username").asString());
            assertEquals("a+/=", search.path("nextCursor").asString());
            // The SDK drops null map entries before validation. An optional null uses the default.
            var interval = new java.util.HashMap<String, Object>(Map.of("since", 1, "until", 2));
            interval.put("limit", null);
            assertTrue(call("mentions", interval, false).get("items").isEmpty());
            var page = call("threads", Map.of(), false);
            assertEquals("a+/=", page.get("nextCursor").asString());
            assertFalse(page.at("/items/0").has("username"));
            var post = Map.of("threadId", "123");
            var detail = call("thread", post, false);
            assertEquals("Привет", detail.get("text").asString());
            assertEquals("post_author", detail.get("username").asString());
            assertEquals(
                    "INVALID_ARGUMENT",
                    call(
                                    "insights",
                                    Map.of(
                                            "target",
                                            "ACCOUNT",
                                            "metrics",
                                            List.of("views", "followers_count"),
                                            "since",
                                            1726358400,
                                            "until",
                                            1726444800),
                                    true)
                            .get("code")
                            .asString());
            var account = call("insights", Map.of("target", "ACCOUNT", "metrics", List.of("views", "clicks")), false);
            assertEquals(2, account.get("items").size());
            assertFalse(account.at("/items/0").has("linkTotalValues"));
            var links = account.at("/items/1/linkTotalValues");
            assertEquals(2, links.size());
            assertEquals("https://example.org/a", links.at("/0/linkUrl").asString());
            assertEquals(0, links.at("/0/value").asInt(-1));
            assertEquals("https://example.org/b", links.at("/1/linkUrl").asString());
            assertEquals(7, links.at("/1/value").asInt());
            assertEquals(12, account.at("/items/0/values/0/value").asInt());
            assertFalse(account.at("/items/0").has("breakdowns"));
            var demographics = call(
                    "insights",
                    Map.of("target", "ACCOUNT", "metrics", List.of("follower_demographics"), "breakdown", "city"),
                    false);
            var group = demographics.at("/items/0/breakdowns/0");
            assertEquals("city", group.at("/dimensionKeys/0").asString());
            assertEquals(
                    "Example City", group.at("/results/0/dimensionValues/0").asString());
            assertEquals(0, group.at("/results/0/value").asInt(-1));
            assertEquals(
                    "INVALID_ARGUMENT",
                    call("insights", Map.of("target", "ACCOUNT", "metrics", List.of("shares")), true)
                            .get("code")
                            .asString());
            var insights = call(
                    "insights",
                    Map.of("target", "POST", "threadId", "123", "metrics", List.of("likes", "shares", "reposts")),
                    false);
            assertEquals(3, insights.get("items").size());
            assertEquals("shares", insights.at("/items/1/metric").asString());
            assertEquals(0, insights.at("/items/1/values/0/value").asInt(-1));
            assertEquals("reposts", insights.at("/items/2/metric").asString());
            assertEquals(4, insights.at("/items/2/values/0/value").asInt());
            assertEquals(7, insights.at("/items/0/values/0/value").asInt());
            assertEquals(1, call("replies", post, false).get("items").size());
            assertEquals(2, call("conversation", post, false).get("items").size());
            var mismatch = call("thread", Map.of("threadId", "999"), true);
            assertEquals("UPSTREAM_ERROR", mismatch.get("code").asString());
            assertFalse(mismatch.toString().contains("Привет"));
            assertEquals(
                    "NOT_AUTHORIZED",
                    call("profile", Map.of(), true).get("code").asString());
            for (int i = 0; i < 12; i++) {
                var error = call("profile", Map.of(), true);
                assertEquals(
                        i < 2 ? "NOT_FOUND" : "AGENT_LOOP_DETECTED",
                        error.path("code").asString());
                assertFalse(error.path("retryable").asBoolean(true));
            }
            if (writes) {
                invalidSchema("threads_create_thread", Map.of("threadId", "123", "text", "test"));
                invalidSchema("threads_create_thread", Map.of("text", 12));
                invalidSchema(
                        "threads_reply_to_thread", Map.of("threadId", "123", "text", "test", "private-marker", 1));
                assertEquals(
                        "INVALID_ARGUMENT",
                        invoke("threads_reply_to_thread", Map.of("threadId", "../me", "text", "test"), true)
                                .get("code")
                                .asString());
                var created = invoke("threads_create_thread", Map.of("text", "test"), false);
                assertEquals("8001", created.get("postId").asString());
                assertEquals("7001", created.get("containerId").asString());
                var reply = invoke("threads_reply_to_thread", Map.of("threadId", "123", "text", "test"), false);
                assertEquals("8001", reply.get("postId").asString());
                var failure = invoke("threads_create_thread", Map.of("text", "test"), true);
                assertEquals("PUBLISH_OUTCOME_UNKNOWN", failure.get("code").asString());
                assertEquals("7001", failure.get("containerId").asString());
                assertFalse(failure.get("retryable").asBoolean());
            }
            in.close();
            assertTrue(child.waitFor(5, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(0, child.exitValue());
            assertNull(out.readLine());
        } finally {
            child.destroyForcibly();
            var logs = Files.readString(log);
            assertFalse(
                    logs.contains("fixture-secret") || logs.contains("raw error") || logs.contains("private-marker"));
        }
    }
}
