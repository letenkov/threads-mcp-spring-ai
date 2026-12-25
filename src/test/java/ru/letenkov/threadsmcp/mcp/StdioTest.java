package ru.letenkov.threadsmcp.mcp;

import java.io.BufferedReader;
import java.io.PrintWriter;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import fixture.FixtureServer;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import ru.letenkov.threadsmcp.client.ManagedFixture;
import static org.awaitility.Awaitility.await;
import java.util.HashMap;
import java.util.HashSet;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class StdioTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private BufferedReader out;
    private PrintWriter in;
    private int id;

    JsonNode rpc(String method, Object params) throws Exception {
        in.println(JSON.writeValueAsString(Map.of("jsonrpc","2.0","id",++id,"method",method,"params",params)));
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
    @ValueSource(ints = {6, 7, 8})
    @EnabledOnOs({OS.MAC, OS.LINUX})
    @Timeout(75)
    void managedSession(int count, @TempDir Path temp) throws Exception {
        Path file = ManagedFixture.seed(temp);
        managedProcess(file, count, false, Map.of());
        var expected = new java.util.ArrayList<>(List.of("verify-old", "refresh", "verify-new"));
        if (count == 8) expected.add("post");
        if (count == 6) {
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
            var tools = rpc("tools/list", Map.of()).get("tools");
            var names = tools.valueStream().map(t -> t.get("name").asString()).collect(Collectors.toSet());
            assertEquals(count, tools.size());
            assertEquals(count == 7, names.contains("threads_bootstrap_ping"));
            assertEquals(count == 8, names.contains("threads_create_thread"));
            assertEquals(count == 8, names.contains("threads_reply_to_thread"));
            if (!restart) {
                assertEquals("before", call("profile", Map.of(), false).path("username").asString());
                await().until(() -> call("profile", Map.of(), false).path("username").asString().equals("after"));
            } else {
                assertEquals("after", call("profile", Map.of(), false).path("username").asString());
            }
            if (count == 8) {
                assertEquals("PUBLISH_OUTCOME_UNKNOWN",
                        invoke("threads_create_thread", Map.of("text", "test"), true).path("code").asString());
            }
            finish(child);
        } finally {
            stop(child, log);
        }
    }

    private static final Map<String, String> SHARED = Map.of("THREADS_TOKEN_SHARED_ENABLED", "true");

    @ParameterizedTest
    @ValueSource(ints = {6, 7, 8, 0})
    @EnabledOnOs({OS.MAC, OS.LINUX})
    @Timeout(75)
    void desktopCatalog(int count, @TempDir Path temp) throws Exception {
        var home = temp.toRealPath();
        var dir = Files.move(ManagedFixture.seedShared(home).getParent(), home.resolve(".threads-mcp"));
        var config = Files.createFile(dir.resolve("config.properties"),
                java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
                        java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
        String owner = "threads.user-id=42\n";
        Files.writeString(config, owner + (count >= 7 ? "threads.publish-enabled=true\n" : "")
                + (count == 8 || count == 0 ? "threads.reply-enabled=true\n" : ""));
        try (var channel = FileChannel.open(dir.resolve("token.json.lock"), StandardOpenOption.WRITE);
             var writer = channel.lock()) {
            desktopSession(home, count, true);
            if (count == 8) {
                desktopSession(home, 8, false);
                assertEquals(owner, Files.readString(config));
                desktopSession(home, 6, true);
            }
        }
        var events = dir.resolve("events");
        if (count == 0) assertFalse(Files.exists(events));
        else assertEquals(java.util.Collections.nCopies(count == 8 ? 3 : 1, "verify-old"), Files.readAllLines(events));
    }

    private void absentTool(String name, Map<String, String> arguments) throws Exception {
        in.println(JSON.writeValueAsString(Map.of("jsonrpc", "2.0", "id", ++id, "method", "tools/call",
                "params", Map.of("name", name, "arguments", arguments))));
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
            var tools = rpc("tools/list", Map.of()).get("tools");
            var expected = new HashSet<>(List.of("threads_get_profile", "threads_get_thread", "threads_get_threads",
                    "threads_get_insights", "threads_get_replies", "threads_get_conversation"));
            String post = "threads_create_thread";
            String reply = "threads_reply_to_thread";
            if (count >= 7) expected.add(post);
            if (count == 8) expected.add(reply);
            assertEquals(count, tools.size());
            assertEquals(expected, tools.valueStream().map(t -> t.get("name").asString()).collect(Collectors.toSet()));
            assertEquals("before", call("profile", Map.of(), false).path("username").asString());
            if (count < 7) absentTool(post, Map.of("text", "test"));
            if (count < 8) absentTool(reply, Map.of("text", "test", "threadId", "73"));
            String code = forms ? "WRITE_DISABLED" : "FORM_UNAVAILABLE";
            if (count >= 7) {
                invalidSchema(post, Map.of("text", "test", "confirmed", true));
                assertEquals(code, invoke(post, Map.of("text", "test"), true).path("code").asString());
            }
            if (count == 8) {
                var args = Map.of("text", "test", "threadId", "73");
                assertEquals(code, invoke(reply, args, true).path("code").asString());
                if (!forms) {
                    Files.writeString(home.resolve(".threads-mcp/config.properties"), "threads.user-id=42\n");
                    assertEquals("WRITE_DISABLED", invoke(reply, args, true).path("code").asString());
                    assertEquals("WRITE_DISABLED", invoke(post, Map.of("text", "test"), true).path("code").asString());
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
        managedProcess(file, 6, false, SHARED);
        var saved = JSON.readTree(Files.readAllBytes(file));
        assertEquals(2, saved.path("generation").asInt());
        assertEquals("READY", saved.path("phase").asString());
        managedProcess(file, 6, true, SHARED);
        assertEquals(List.of("verify-old", "refresh", "verify-new", "verify-new"),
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
            var child = ManagedFixture.startStdio(file, log, 42, true, 6, SHARED);
            try {
                initialize(child);
                var tools = rpc("tools/list", Map.of()).get("tools");
                assertEquals(6, tools.size());
                assertEquals(Set.of("threads_get_profile", "threads_get_thread", "threads_get_threads",
                                "threads_get_insights", "threads_get_replies", "threads_get_conversation"),
                        tools.valueStream().map(t -> t.get("name").asString()).collect(Collectors.toSet()));
                for (var tool : tools) {
                    assertTrue(tool.at("/annotations/readOnlyHint").booleanValue());
                    assertEquals(JSON.readTree("false"), tool.at("/inputSchema/additionalProperties"));
                }
                assertEquals("before", call("profile", Map.of(), false).path("username").asString());
                Files.writeString(file, "{}");
                assertEquals("NOT_AUTHORIZED", call("profile", Map.of(), true).path("code").asString());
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
        int count = reason.equals("ping") ? 7 : reason.equals("write") ? 8 : 6;
        var options = new HashMap<>(SHARED);
        if (reason.equals("policy")) options.put("THREADS_TOKEN_REFRESH_THRESHOLD_DAYS", "5");
        if (reason.equals("manual")) options.put("THREADS_ACCESS_TOKEN", "fixture-secret");
        if (reason.equals("http")) {
            options.put("SPRING_PROFILES_ACTIVE", "streamable-http");
            options.put("SPRING_MAIN_WEB_APPLICATION_TYPE", "none");
        }
        var log = file.resolveSibling("refused.log");
        var child = ManagedFixture.startStdio(file, log, reason.equals("owner") ? 43 : 42, true,
                count, options);
        try {
            assertTrue(child.waitFor(15, TimeUnit.SECONDS));
            assertNotEquals(0, child.exitValue());
            assertEquals(-1, child.getInputStream().read());
            var message = Files.readString(log);
            assertTrue(message.contains(count != 6 || reason.equals("manual") || reason.equals("http")
                    ? "Shared tokens require read-only STDIO" : "Check existing v2 storage"));
            assertArrayEquals(original, Files.readAllBytes(file));
            assertFalse(Files.exists(file.resolveSibling("events")));
        } finally {
            stop(child, log);
        }
    }

    private static final Map<String, ?> INIT = Map.of("protocolVersion", "2025-11-25",
            "capabilities", Map.of(), "clientInfo", Map.of("name", "test", "version", "1"));

    void initialize(Process child) throws Exception {
        initialize(child, false);
    }

    private void initialize(Process child, boolean forms) throws Exception {
        out = child.inputReader();
        in = new PrintWriter(child.outputWriter(), true);
        var params = new HashMap<String, Object>(INIT);
        if (forms) params.put("capabilities", Map.of("elicitation", Map.of("form", Map.of())));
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
        if (child.isAlive()) child.destroyForcibly();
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
        var holder = ManagedFixture.startStdio(file, log, 42, refresh, 6);
        String expected = refresh ? "after" : "before";
        try {
            initialize(holder);
            assertEquals("before", call("profile", Map.of(), false).path("username").asString());
            if (refresh) {
                await().until(() -> call("profile", Map.of(), false).path("username").asString().equals(expected));
            }
            assertRejected(file, 42, refresh, "Check token file location, private permissions and exclusive access");
            assertEquals(expected, call("profile", Map.of(), false).path("username").asString());
            finish(holder);
        } finally {
            stop(holder, log);
        }

        // Test account binding only after the lock is free.
        assertRejected(file, 43, refresh, "Check private token storage, format and account ID");
        var restartLog = file.resolveSibling("reopened.log");
        var reopened = ManagedFixture.startStdio(file, restartLog, 42, refresh, 6);
        try {
            initialize(reopened);
            assertEquals(expected, call("profile", Map.of(), false).path("username").asString());
            finish(reopened);
        } finally {
            stop(reopened, restartLog);
        }
        assertEquals(refresh ? List.of("verify-old", "refresh", "verify-new", "verify-new")
                             : List.of("verify-old", "verify-old"), Files.readAllLines(file.resolveSibling("events")));
    }

    private static void assertRejected(Path file, int owner, boolean refresh, String reason) throws Exception {
        var log = file.resolveSibling("rejected-" + owner + ".log");
        var child = ManagedFixture.startStdio(file, log, owner, refresh, 6);
        try {
            var input = child.outputWriter();
            input.write(JSON.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", "initialize", "params", INIT)));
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

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Timeout(40)
    void protocol(boolean writes, @TempDir Path temp) throws Exception {
        var log = temp.resolve("stderr");
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-cp", System.getProperty("java.class.path"), FixtureServer.class.getName(), "--spring.config.location=classpath:/application.yml");
        builder.environment().clear();
        builder.environment().put("THREADS_ACCESS_TOKEN", "fixture-secret");
        if (writes) builder.environment().put("THREADS_WRITE_ENABLED", "true");
        var child = builder.redirectError(log.toFile()).start();
        try {
            child.onExit().orTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                    .exceptionally(e -> child.destroyForcibly());
            initialize(child);
            var tools = rpc("tools/list", Map.of()).get("tools");
            var expected = new HashSet<>(Set.of("threads_get_profile","threads_get_thread","threads_get_threads",
                    "threads_get_insights","threads_get_replies","threads_get_conversation"));
            var writeNames = Set.of("threads_create_thread", "threads_reply_to_thread");
            if (writes) expected.addAll(writeNames);
            assertEquals(expected.size(), tools.size());
            assertEquals(expected, tools.valueStream().map(t -> t.get("name").asString()).collect(Collectors.toSet()));
            for (var tool : tools) {
                String name = tool.get("name").asString();
                boolean read = !writeNames.contains(name);
                assertEquals(Boolean.toString(read), tool.at("/annotations/readOnlyHint").toString(), name);
                assertEquals("false", tool.at("/annotations/destructiveHint").toString(), name);
                assertEquals(Boolean.toString(read), tool.at("/annotations/idempotentHint").toString(), name);
                assertEquals("true", tool.at("/annotations/openWorldHint").toString(), name);
                assertTrue(tool.path("title").asString().contains(" "), name);
                assertEquals(tool.path("title"), tool.at("/annotations/title"), name);
                assertEquals(JSON.readTree("false"), tool.at("/inputSchema/additionalProperties"), name);
                if (!read) {
                    var fields = name.equals("threads_create_thread") ? Set.of("text") : Set.of("threadId","text");
                    assertEquals(fields, tool.at("/inputSchema/properties").propertyNames());
                    assertEquals(fields, tool.at("/inputSchema/required").valueStream()
                            .map(JsonNode::asString).collect(Collectors.toSet()));
                }
            }
            // These must not consume any of the subsequent HTTP expectations.
            invalidSchema("threads_get_profile", Map.of("private-marker", "extra"));
            invalidSchema("threads_get_threads", Map.of("limit", 1.5));
            invalidSchema("threads_get_threads", Map.of("limit", "private-marker"));
            invalidSchema("threads_get_thread", Map.of());
            invalidSchema("threads_get_thread", Map.of("threadId","123","text","extra"));
            invalidSchema("threads_get_threads", Map.of("page",2));
            invalidSchema("threads_get_insights", Map.of("target","ACCOUNT","metrics",List.of("views"),"other",0));
            invalidSchema("threads_get_replies", Map.of("threadId","123","other",0));
            invalidSchema("threads_get_conversation", Map.of("threadId","123","other",0));
            assertEquals("INVALID_ARGUMENT", call("threads", Map.of("limit",0), true).get("code").asString());
            assertEquals("INVALID_ARGUMENT", call("threads", Map.of("limit",51), true).get("code").asString());
            assertEquals("fixture", call("profile",Map.of(),false).get("username").asString());
            var page = call("threads", Map.of(), false);
            assertEquals("a+/=", page.get("nextCursor").asString());
            assertFalse(page.at("/items/0").has("username"));
            var post = Map.of("threadId","123");
            var detail = call("thread", post, false);
            assertEquals("Привет", detail.get("text").asString());
            assertEquals("post_author", detail.get("username").asString());
            var account = call("insights", Map.of("target","ACCOUNT","metrics",List.of("views")), false);
            assertEquals(1, account.get("items").size());
            assertEquals(12, account.at("/items/0/values/0/value").asInt());
            var insights = call("insights", Map.of("target","POST","threadId","123","metrics",List.of("likes")), false);
            assertEquals(1, insights.get("items").size());
            assertEquals(7, insights.at("/items/0/values/0/value").asInt());
            assertEquals(1, call("replies",post,false).get("items").size());
            assertEquals(2, call("conversation",post,false).get("items").size());
            var mismatch = call("thread", Map.of("threadId","999"), true);
            assertEquals("UPSTREAM_ERROR", mismatch.get("code").asString());
            assertFalse(mismatch.toString().contains("Привет"));
            assertEquals("NOT_AUTHORIZED", call("profile",Map.of(),true).get("code").asString());
            if (writes) {
                invalidSchema("threads_create_thread", Map.of("threadId","123","text","test"));
                invalidSchema("threads_create_thread", Map.of("text",12));
                invalidSchema("threads_reply_to_thread", Map.of("threadId","123","text","test","private-marker",1));
                assertEquals("INVALID_ARGUMENT", invoke("threads_reply_to_thread",
                        Map.of("threadId","../me","text","test"),true).get("code").asString());
                var created = invoke("threads_create_thread", Map.of("text","test"),false);
                assertEquals("8001", created.get("postId").asString());
                assertEquals("7001", created.get("containerId").asString());
                var reply = invoke("threads_reply_to_thread", Map.of("threadId","123","text","test"),false);
                assertEquals("8001", reply.get("postId").asString());
                var failure = invoke("threads_create_thread", Map.of("text","test"),true);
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
            assertFalse(logs.contains("fixture-secret") || logs.contains("raw error") || logs.contains("private-marker"));
        }
    }
}
