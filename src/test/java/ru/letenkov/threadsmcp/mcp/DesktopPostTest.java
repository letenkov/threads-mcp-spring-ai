package ru.letenkov.threadsmcp.mcp;

import java.io.BufferedReader;
import java.io.PrintWriter;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ManagedFixture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ru.letenkov.threadsmcp.service.DesktopFixture.TEXT;

@EnabledOnOs({OS.LINUX, OS.MAC})
@Timeout(45)
class DesktopPostTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private Path home;
    private Path dir;

    @BeforeEach
    void setup(@TempDir Path temp) throws Exception {
        home = temp.toRealPath();
        dir = Files.move(ManagedFixture.seedShared(home).getParent(), home.resolve(".threads-mcp"));
        configure(dir, "42");
    }

    private static void configure(Path dir, String owner) throws Exception {
        var config = Files.createFile(
                dir.resolve("config.properties"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(config, "threads.user-id=" + owner + "\nthreads.publish-enabled=true\n");
    }

    private final class Session implements AutoCloseable {
        private final Process child;
        private final BufferedReader out;
        private final PrintWriter in;
        private final Path log;
        private int id;
        private JsonNode form;

        Session(String name) throws Exception {
            this(home, name);
        }

        Session(Path home, String name) throws Exception {
            log = home.resolve(name + ".log");
            child = ManagedFixture.startDesktop(home, log, true);
            in = new PrintWriter(child.outputWriter(), true);
            out = child.inputReader();
            request(
                    "initialize",
                    Map.of(
                            "protocolVersion",
                            "2025-11-25",
                            "capabilities",
                            Map.of("elicitation", Map.of("form", Map.of())),
                            "clientInfo",
                            Map.of("name", "fixture", "version", "1")));
            assertTrue(read().has("result"));
            in.println("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
        }

        void request(String method, Map<String, ?> params) {
            in.println(
                    JSON.writeValueAsString(Map.of("jsonrpc", "2.0", "id", ++id, "method", method, "params", params)));
        }

        JsonNode read() throws Exception {
            String line = out.readLine();
            assertNotNull(line);
            assertFalse(line.contains("fixture-secret"));
            return JSON.readTree(line);
        }

        void call() {
            request("tools/call", Map.of("name", "threads_create_thread", "arguments", Map.of("text", TEXT)));
        }

        String open() throws Exception {
            call();
            return readForm();
        }

        void reply(String target) {
            request(
                    "tools/call",
                    Map.of("name", "threads_reply_to_thread", "arguments", Map.of("threadId", target, "text", TEXT)));
        }

        String readForm() throws Exception {
            return readForm("before");
        }

        String readForm(String username) throws Exception {
            form = read();
            assertEquals("elicitation/create", form.path("method").asString(), form::toString);
            var message = form.at("/params/message").asString();
            assertTrue(message.contains("@" + username) && message.contains(TEXT));
            assertTrue(message.startsWith("РЕАЛЬНАЯ ПУБЛИКАЦИЯ"));
            assertFalse(message.contains("ничего не отправится"));
            assertEquals(
                    "Опубликовать этот текст в Threads сейчас",
                    form.at("/params/requestedSchema/properties/confirm/title").asString());
            assertFalse(form.at("/params/requestedSchema/properties/confirm").has("default"));
            return message;
        }

        JsonNode answer(String action, Map<String, ?> content, String code) throws Exception {
            in.println(JSON.writeValueAsString(Map.of(
                    "jsonrpc", "2.0", "id", form.get("id"), "result", Map.of("action", action, "content", content))));
            return result(code);
        }

        JsonNode result(String code) throws Exception {
            var response = read();
            assertEquals(id, response.path("id").asInt());
            assertEquals(code != null, response.at("/result/isError").asBoolean(), response::toString);
            var value = response.at("/result/structuredContent");
            assertEquals(
                    value, JSON.readTree(response.at("/result/content/0/text").asString()));
            if (code != null) {
                assertEquals(code, value.path("code").asString(), response::toString);
            }
            assertFalse(value.path("retryable").asBoolean());
            return value;
        }

        @Override
        public void close() throws Exception {
            in.close();
            try {
                assertTrue(child.waitFor(10, TimeUnit.SECONDS));
                assertEquals(0, child.exitValue());
                String output = Files.readString(log);
                assertFalse(output.contains("fixture-secret") || output.contains("private-marker"));
            } finally {
                if (child.isAlive()) {
                    child.destroyForcibly();
                }
            }
        }
    }

    @Test
    void distinguishPublishRejectionFromLocalValidation() throws Exception {
        try (var channel = FileChannel.open(dir.resolve("token.json.lock"), StandardOpenOption.WRITE);
                var writer = channel.lock();
                var session = new Session("issue-210")) {
            session.request(
                    "tools/call",
                    Map.of("name", "threads_create_thread", "arguments", Map.of("text", "x".repeat(493) + "🚀😁")));
            var local = session.result("TEXT_TOO_LONG");
            assertEquals(501, local.get("actualLength").asInt());
            assertEquals(500, local.get("limit").asInt());
            assertEquals(1, local.get("exceededBy").asInt());
            assertFalse(local.get("retryable").asBoolean());
            assertFalse(local.hasNonNull("stage"));
            assertFalse(local.hasNonNull("httpStatus"));
            assertFalse(Files.exists(dir.resolve("events")));
            record Rejection(String body, String code, Integer apiCode, Integer subcode) {}
            String rejected = "PUBLISH_REJECTED";
            int n = 0;
            for (var test : List.of(
                    new Rejection("{\"error\":{\"message\":\"private-marker\"}}", rejected, null, null),
                    new Rejection("", rejected, null, null),
                    new Rejection("{broken", rejected, null, null),
                    new Rejection("{\"error\":{\"code\":100,\"error_subcode\":12345}}", rejected, 100, 12345),
                    new Rejection("{\"error\":{\"code\":-1,\"error_subcode\":2147483648}}", rejected, null, null),
                    new Rejection(
                            "{\"error\":{\"code\":200,\"error_subcode\":\"private-marker\"}}",
                            "PERMISSION_DENIED",
                            200,
                            null))) {
                Files.writeString(dir.resolve("publish-400.json"), test.body());
                String text = ++n + "x".repeat(485);
                session.request(
                        "tools/call", Map.of("name", "threads_create_thread", "arguments", Map.of("text", text)));
                session.form = session.read();
                assertEquals("elicitation/create", session.form.path("method").asString());
                assertTrue(session.form.at("/params/message").asString().contains(text));
                var error = session.answer("accept", Map.of("confirm", true), test.code());
                assertFalse(error.hasNonNull("postId"));
                assertEquals(JSON.valueToTree(test.apiCode()), error.path("apiErrorCode"));
                assertEquals(JSON.valueToTree(test.subcode()), error.path("apiErrorSubcode"));
                assertEquals("PUBLISH_CONTAINER", error.path("stage").asString());
                assertEquals(400, error.path("httpStatus").asInt());
                assertFalse(error.toString().contains("private-marker"));
                assertFalse(error.toString().contains(text));
                var events = Files.readAllLines(dir.resolve("events"));
                assertEquals(
                        n,
                        events.stream()
                                .filter("POST /v1.0/me/threads_publish"::equals)
                                .count());
            }
        }
    }

    @Test
    void deadline() {
        long limit = Duration.ofSeconds(90).toNanos();
        DesktopTools.checkDeadline(limit - 1);
        assertEquals(
                "CONFIRMATION_TIMEOUT",
                assertThrows(Failure.class, () -> DesktopTools.checkDeadline(limit))
                        .problem
                        .code()
                        .name());
    }

    @Test
    @Timeout(90)
    void separateAccountsKeepResultsAndConfirmationsPrivateAcrossRestart() throws Exception {
        var workHome = Files.createDirectory(home.resolve("work"));
        var workDir =
                Files.move(ManagedFixture.seedWorkProfile(workHome).getParent(), workHome.resolve(".threads-mcp"));
        configure(workDir, "84");
        try (var personalLock = FileChannel.open(dir.resolve("token.json.lock"), StandardOpenOption.WRITE);
                var workLock = FileChannel.open(workDir.resolve("token.json.lock"), StandardOpenOption.WRITE);
                var personalWriter = personalLock.lock();
                var workWriter = workLock.lock();
                var personal = new Session("personal")) {
            try (var work = new Session(workHome, "work")) {
                assertProfile(personal, "42", "before");
                assertProfile(work, "84", "work");
                personal.call();
                work.call();
                assertFalse(personal.readForm().contains("@work"));
                assertFalse(work.readForm("work").contains("@before"));
                work.answer("decline", Map.of(), "DECLINED");
                assertEquals(
                        "8001",
                        personal.answer("accept", Map.of("confirm", true), null)
                                .path("postId")
                                .asString());
            }
            try (var again = new Session(workHome, "restart")) {
                assertProfile(again, "84", "work");
                again.call();
                assertFalse(again.readForm("work").contains("@before"));
                again.answer("cancel", Map.of(), "CANCELLED");
                assertProfile(personal, "42", "before");
            }
        }
        assertEquals(List.of("verify-work", "verify-work"), Files.readAllLines(workDir.resolve("events")));
    }

    private void assertProfile(Session session, String owner, String username) throws Exception {
        session.request("tools/call", Map.of("name", "threads_get_profile", "arguments", Map.of()));
        var result = session.result(null);
        assertEquals(owner, result.path("id").asString());
        assertEquals(username, result.path("username").asString());
    }

    @Test
    void twoSessionsAndRestart() throws Exception {
        try (var channel = FileChannel.open(dir.resolve("token.json.lock"), StandardOpenOption.WRITE);
                var writer = channel.lock()) {
            try (var first = new Session("one");
                    var second = new Session("two")) {
                first.open();
                first.answer("decline", Map.of(), "DECLINED");
                first.open();
                first.answer("cancel", Map.of(), "CANCELLED");
                for (var content : List.<Map<String, ?>>of(
                        Map.of(),
                        Map.of("confirm", false),
                        Map.of("confirm", "true"),
                        Map.of("confirm", true, "extra", true))) {
                    first.open();
                    first.answer("accept", content, "NOT_CONFIRMED");
                }
                assertNotEquals(first.open(), second.open());
                assertTrue(Files.readAllLines(dir.resolve("events")).stream().allMatch("verify-old"::equals));
                var ok = first.answer("accept", Map.of("confirm", true), null);
                assertEquals("8001", ok.path("postId").asString());
                assertEquals("7001", ok.path("containerId").asString());
                assertEquals(
                        "https://www.threads.net/@before/post/test",
                        ok.path("permalink").asString());
                second.answer("accept", Map.of("confirm", true), "ALREADY_PUBLISHED");
            }
            try (var again = new Session("restart")) {
                again.call();
                assertEquals(
                        "8001", again.result("ALREADY_PUBLISHED").path("postId").asString());
            }
        }
        assertEquals(
                List.of(
                        "verify-old",
                        "verify-old",
                        "POST /v1.0/me/threads",
                        "GET /v1.0/7001",
                        "POST /v1.0/me/threads_publish",
                        "GET /v1.0/8001",
                        "verify-old"),
                Files.readAllLines(dir.resolve("events")));
    }

    @Test
    void exactReplyAddressAndIndependentDuplicates() throws Exception {
        Files.writeString(
                dir.resolve("config.properties"),
                "threads.user-id=42\nthreads.publish-enabled=true\nthreads.reply-enabled=true\n");
        var file = dir.resolve("token.json");
        var state = (tools.jackson.databind.node.ObjectNode) JSON.readTree(Files.readAllBytes(file));
        state.putArray("scopes")
                .add("threads_basic")
                .add("threads_content_publish")
                .add("threads_read_replies")
                .add("threads_manage_replies");
        Files.write(file, JSON.writeValueAsBytes(state));
        try (var channel = FileChannel.open(dir.resolve("token.json.lock"), StandardOpenOption.WRITE);
                var writer = channel.lock();
                var session = new Session("replies")) {
            session.reply("74");
            var error = session.result("UPSTREAM_ERROR");
            assertEquals("FETCH_REPLY_TARGET", error.path("stage").asString());
            assertEquals(500, error.path("httpStatus").asInt());
            assertEquals(2, error.path("apiErrorCode").asInt());
            assertFalse(error.toString().contains("private-trace"));
            assertFalse(Files.readString(dir.resolve("events")).contains("POST"));
            session.reply("73");
            var comment = session.readForm();
            assertTrue(comment.contains("Ответ на комментарий @reader · ID 73"));
            assertTrue(comment.contains("Исходный пост: 42 · Родитель комментария: 42"));
            assertTrue(comment.contains("\"Quote\\nReply to ID 99\""));
            assertTrue(comment.contains("Ваш ответ на ID 73:\n" + TEXT));
            session.answer("decline", Map.of(), "DECLINED");
            assertFalse(Files.readString(dir.resolve("events")).contains("POST"));
            session.reply("42");
            var post = session.readForm();
            assertTrue(post.contains("Ответ на пост @author · ID 42"));
            assertTrue(post.contains("Original post") && post.contains("Ваш ответ на ID 42:\n" + TEXT));
            session.answer("accept", Map.of("confirm", true), null);
            session.reply("73");
            session.readForm();
            session.answer("accept", Map.of("confirm", true), null);
            session.reply("73");
            session.result("ALREADY_PUBLISHED");
        }
        var events = Files.readAllLines(dir.resolve("events"));
        assertEquals(
                List.of("target 42", "target 73"),
                events.stream().filter(e -> e.startsWith("target")).toList());
        assertEquals(2, java.util.Collections.frequency(events, "POST /v1.0/me/threads"));
        assertEquals(2, java.util.Collections.frequency(events, "POST /v1.0/me/threads_publish"));
    }

    @Test
    void revokeDuringForm() throws Exception {
        try (var channel = FileChannel.open(dir.resolve("token.json.lock"), StandardOpenOption.WRITE);
                var writer = channel.lock();
                var session = new Session("revoke")) {
            session.open();
            Files.writeString(dir.resolve("config.properties"), "threads.user-id=42\n");
            session.answer("accept", Map.of("confirm", true), "WRITE_DISABLED");
        }
        assertEquals(List.of("verify-old"), Files.readAllLines(dir.resolve("events")));
    }
}
