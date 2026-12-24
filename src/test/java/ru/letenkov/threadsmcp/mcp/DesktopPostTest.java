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
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ManagedFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs({OS.LINUX, OS.MAC})
@Timeout(45)
class DesktopPostTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String TEXT = "private-marker 👋\n**literal**";
    private Path home;
    private Path dir;

    @BeforeEach void setup(@TempDir Path temp) throws Exception {
        home = temp.toRealPath();
        dir = Files.move(ManagedFixture.seedShared(home).getParent(), home.resolve(".threads-mcp"));
        var config = Files.createFile(dir.resolve("config.properties"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(config, "threads.user-id=42\nthreads.publish-enabled=true\n");
    }

    private final class Session implements AutoCloseable {
        private final Process child;
        private final BufferedReader out;
        private final PrintWriter in;
        private final Path log;
        private int id;
        private JsonNode form;

        Session(String name) throws Exception {
            log = home.resolve(name + ".log");
            child = ManagedFixture.startDesktop(home, log, true);
            in = new PrintWriter(child.outputWriter(), true);
            out = child.inputReader();
            request("initialize", Map.of("protocolVersion", "2025-11-25",
                    "capabilities", Map.of("elicitation", Map.of("form", Map.of())),
                    "clientInfo", Map.of("name", "fixture", "version", "1")));
            assertTrue(read().has("result"));
            in.println("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
        }

        void request(String method, Map<String, ?> params) {
            in.println(JSON.writeValueAsString(Map.of("jsonrpc","2.0","id",++id,"method",method,"params",params)));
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
            form = read();
            assertEquals("elicitation/create", form.path("method").asString(), form::toString);
            var message = form.at("/params/message").asString();
            assertTrue(message.contains("@before") && message.contains(TEXT));
            assertFalse(form.at("/params/requestedSchema/properties/confirm").has("default"));
            return message;
        }

        JsonNode answer(String action, Map<String, ?> content, String code) throws Exception {
            in.println(JSON.writeValueAsString(Map.of("jsonrpc","2.0","id",form.get("id"),"result",
                    Map.of("action",action,"content",content))));
            return result(code);
        }

        JsonNode result(String code) throws Exception {
            var response = read();
            assertEquals(id, response.path("id").asInt());
            assertEquals(code != null, response.at("/result/isError").asBoolean(), response::toString);
            var value = response.at("/result/structuredContent");
            if (code != null) assertEquals(code, value.path("code").asString(), response::toString);
            assertFalse(value.path("retryable").asBoolean());
            return value;
        }

        @Override public void close() throws Exception {
            in.close();
            try {
                assertTrue(child.waitFor(10, TimeUnit.SECONDS));
                assertEquals(0, child.exitValue());
                String output = Files.readString(log);
                assertFalse(output.contains("fixture-secret") || output.contains("private-marker"));
            } finally {
                if (child.isAlive()) child.destroyForcibly();
            }
        }
    }

    @Test void deadline() {
        long limit = Duration.ofSeconds(90).toNanos();
        DesktopTools.Post.checkDeadline(limit - 1);
        assertEquals("CONFIRMATION_TIMEOUT", assertThrows(Failure.class,
                () -> DesktopTools.Post.checkDeadline(limit)).problem.code().name());
    }

    @Test void twoSessionsAndRestart() throws Exception {
        try (var channel = FileChannel.open(dir.resolve("token.json.lock"), StandardOpenOption.WRITE);
             var writer = channel.lock()) {
            try (var first = new Session("one"); var second = new Session("two")) {
                first.open();
                first.answer("decline", Map.of(), "DECLINED");
                first.open();
                first.answer("cancel", Map.of(), "CANCELLED");
                for (var content : List.<Map<String, ?>>of(Map.of(), Map.of("confirm", false), Map.of("confirm", "true"),
                        Map.of("confirm", true, "extra", true))) {
                    first.open();
                    first.answer("accept", content, "NOT_CONFIRMED");
                }
                assertNotEquals(first.open(), second.open());
                assertTrue(Files.readAllLines(dir.resolve("events")).stream().allMatch("verify-old"::equals));
                var ok = first.answer("accept", Map.of("confirm", true), null);
                assertEquals("8001", ok.path("postId").asString());
                assertEquals("7001", ok.path("containerId").asString());
                assertEquals("https://www.threads.net/@before/post/test", ok.path("permalink").asString());
                second.answer("accept", Map.of("confirm", true), "ALREADY_PUBLISHED");
            }
            try (var again = new Session("restart")) {
                again.call();
                assertEquals("8001", again.result("ALREADY_PUBLISHED").path("postId").asString());
            }
        }
        assertEquals(List.of("verify-old", "verify-old", "POST /v1.0/me/threads", "GET /v1.0/7001",
                "POST /v1.0/me/threads_publish", "GET /v1.0/8001", "verify-old"), Files.readAllLines(dir.resolve("events")));
    }

    @Test void revokeDuringForm() throws Exception {
        try (var channel = FileChannel.open(dir.resolve("token.json.lock"), StandardOpenOption.WRITE);
             var writer = channel.lock(); var session = new Session("revoke")) {
            session.open();
            Files.writeString(dir.resolve("config.properties"), "threads.user-id=42\n");
            session.answer("accept", Map.of("confirm", true), "WRITE_DISABLED");
        }
        assertEquals(List.of("verify-old"), Files.readAllLines(dir.resolve("events")));
    }
}
