package ru.letenkov.threadsmcp.mcp;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.ManagedFixture;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledOnOs({OS.LINUX, OS.MAC})
@Timeout(90)
class StdioHandoffTest {
    private final List<Session> sessions = new ArrayList<>();
    private Path file;
    private Path events;

    @BeforeEach
    void setup(@TempDir Path temp) throws IOException {
        file = ManagedFixture.seedShared(temp);
        events = Files.createFile(file.resolveSibling("events"));
    }

    private final class Session {
        final String id;
        final Path log;
        final Process child;
        final StdioTest protocol = new StdioTest();

        Session(String id, String mode, String edge) throws Exception {
            this.id = id;
            log = file.resolveSibling(id + ".log");
            child = ManagedFixture.startStdio(
                    file,
                    log,
                    42,
                    true,
                    8,
                    Map.of(
                            "THREADS_TOKEN_SHARED_ENABLED",
                            "true",
                            "FIXTURE_SESSION",
                            id,
                            "FIXTURE_MODE",
                            mode,
                            "FIXTURE_EDGE",
                            edge));
            sessions.add(this);
            protocol.initialize(child);
            ru.letenkov.threadsmcp.ToolCatalog.assertLocalCatalog(protocol.rpc("tools/list", Map.of()));
        }

        boolean read(int generation) throws Exception {
            var result = protocol.rpc("tools/call", Map.of("name", "threads_get_profile", "arguments", Map.of()));
            assertFalse(result.path("isError").asBoolean());
            assertTrue(
                    (generation == 1 ? "before" : "after")
                            .equals(result.at("/structuredContent/username").asString()),
                    "Profile does not match expected generation");
            var last = Files.readAllLines(events).stream()
                    .filter(line -> line.startsWith(id + " ") && line.contains(" read "))
                    .reduce((a, b) -> b)
                    .orElseThrow();
            assertTrue(last.endsWith(" read " + generation));
            return last.contains(" WRITER ");
        }

        void signal(String signal) throws Exception {
            assertTrue(child.isAlive());
            var command = new ProcessBuilder("/bin/kill", "-" + signal, Long.toString(child.pid()));
            command.environment().clear();
            var sender = command.start();
            assertTrue(sender.waitFor(5, TimeUnit.SECONDS));
            assertEquals(0, sender.exitValue());
        }

        void crash() throws Exception {
            assertTrue(child.isAlive());
            child.destroyForcibly();
            assertTrue(child.waitFor(5, TimeUnit.SECONDS));
            assertNotEquals(0, child.exitValue());
        }

        void eof() throws Exception {
            protocol.finish(child);
        }
    }

    private JsonNode state() throws IOException {
        return JsonMapper.shared().readTree(Files.readAllBytes(file));
    }

    private void expect(String phase, int generation) throws Exception {
        await().atMost(Duration.ofSeconds(15)).until(() -> {
            var record = state();
            return phase.equals(record.path("phase").asString())
                    && generation == record.path("generation").asInt();
        });
    }

    private void refreshes(int count) throws IOException {
        var calls = Files.readAllLines(events).stream()
                .filter(line -> line.contains(" refresh "))
                .toList();
        assertEquals(count, calls.size());
        for (var call : calls) {
            assertTrue(call.endsWith(" WRITER refresh 1"));
        }
    }

    private Session writer(List<Session> live, int generation) {
        return await().atMost(Duration.ofSeconds(12))
                .until(
                        () -> {
                            Session writer = null;
                            for (var session : live) {
                                if (session.read(generation)) {
                                    assertNull(writer, "Two writers observed");
                                    writer = session;
                                }
                            }
                            return writer;
                        },
                        java.util.Objects::nonNull);
    }

    private void readTogether(int generation) throws Exception {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var reads = sessions.stream()
                    .map(s -> pool.submit(() -> s.read(generation)))
                    .toList();
            for (int i = 0; i < reads.size(); i++) {
                assertEquals(i == 0, reads.get(i).get(10, TimeUnit.SECONDS));
            }
        }
    }

    // Election precedes the asynchronous first renewal check. Keep the survivor alive
    // long enough to observe a replay instead of racing it with immediate EOF.
    private void confirmHandoff(Session survivor, int generation, int sent) throws Exception {
        assertSame(survivor, writer(List.of(survivor), generation));
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(5)).until(() -> {
            refreshes(sent);
            return survivor.read(generation);
        });
        survivor.eof();
        refreshes(sent);
    }

    @Test
    void rotateOnceAndHandOffTwice() throws Exception {
        var first = new Session("A", "hold", "");
        var live = new ArrayList<>(List.of(new Session("B", "normal", ""), new Session("C", "normal", "")));
        expect("PENDING", 1);
        readTogether(1);
        Files.createFile(file.resolveSibling("release"));
        expect("READY", 2);
        readTogether(2);
        first.eof();
        var second = writer(live, 2);
        live.remove(second);
        second.crash();
        var last = writer(live, 2);
        last.eof();
        refreshes(1);
        expect("READY", 2);
    }

    @Test
    void pausedWriterKeepsTheLockPastAnElectionInterval() throws Exception {
        var first = new Session("A", "hold", "");
        var reader = new Session("B", "normal", "");
        expect("PENDING", 1);
        first.signal("STOP");
        try {
            await().during(Duration.ofMillis(5200))
                    .atMost(Duration.ofSeconds(10))
                    .until(() -> !reader.read(1));
            assertEquals("PENDING", state().path("phase").asString());
        } finally {
            first.signal("CONT");
        }
        Files.createFile(file.resolveSibling("release"));
        expect("READY", 2);
        readTogether(2);
        reader.eof();
        first.eof();
        refreshes(1);
    }

    @ParameterizedTest
    @CsvSource({
        "PENDING,before,READY,0,READY,2,1",
        "PENDING,after,PENDING,0,BLOCKED,1,0",
        "hold,sent,PENDING,1,BLOCKED,1,1",
        "READY,before,PENDING,1,BLOCKED,1,1",
        "READY,after,READY,1,READY,2,1"
    })
    void crashAtBoundary(
            String mode, String edge, String initial, int sent, String recovered, int generation, int total)
            throws Exception {
        var first = new Session("A", mode, edge);
        await().atMost(Duration.ofSeconds(10))
                .until(() -> edge.equals("sent")
                        ? Files.readAllLines(events).contains("A WRITER refresh 1")
                        : Files.exists(file.resolveSibling("at-boundary")));
        int oldGeneration = mode.equals("READY") && edge.equals("after") ? 2 : 1;
        expect(initial, oldGeneration);
        refreshes(sent);
        if (mode.equals("READY")) {
            assertTrue(Files.readAllLines(events).contains("A WRITER verify 2"));
        }
        var survivor = new Session("B", "normal", "");
        assertFalse(survivor.read(oldGeneration));
        first.crash();
        expect(recovered, generation);
        confirmHandoff(survivor, generation, total);
        expect(recovered, generation);
    }

    @Test
    void handoffPreservesRateLimit() throws Exception {
        var first = new Session("A", "limit", "");
        expect("RETRY_AT", 1);
        var saved = state();
        assertEquals(1, saved.path("failures").asInt());
        var deadline = Instant.parse(saved.path("retryAt").asString());
        var survivor = new Session("B", "normal", "");
        assertFalse(survivor.read(1));
        first.eof();
        confirmHandoff(survivor, 1, 1);
        assertTrue(deadline.isAfter(Instant.now()));
        assertTrue(saved.equals(state()));
    }

    @AfterEach
    void cleanup() throws Exception {
        for (var session : sessions) {
            if (session.child.isAlive()) {
                session.child.destroyForcibly();
            }
        }
        for (var session : sessions) {
            assertTrue(session.child.waitFor(5, TimeUnit.SECONDS));
            var log = Files.readString(session.log);
            assertFalse(log.contains("fixture-secret") || log.contains(file.toString()));
        }
        for (var line : Files.readAllLines(events)) {
            assertTrue(line.matches("[ABC] (WRITER|READER) (verify|refresh|read) [12]"));
        }
        for (String suffix : List.of(".lock", ".maintenance.lock")) {
            try (var channel = FileChannel.open(file.resolveSibling("token.json" + suffix), StandardOpenOption.WRITE);
                    var lock = channel.tryLock()) {
                assertNotNull(lock);
            }
        }
    }
}
