package ru.letenkov.threadsmcp.token;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_BUSY;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_STATE_UNAVAILABLE;
import static ru.letenkov.threadsmcp.token.PublishJournal.State.CREATING;

@EnabledOnOs({OS.LINUX, OS.MAC})
class PublishJournalTest {
    private static final Clock NOW = Clock.fixed(Instant.parse("2026-01-02T00:00:00Z"), ZoneOffset.UTC);
    private static final String KEY = PublishJournal.fingerprint("42", "post");
    private Path dir;
    private Path file;
    private Path lock;
    private PublishJournal journal;

    @BeforeEach
    void setup(@TempDir Path temp) throws Exception {
        dir = Files.createDirectory(
                temp.toRealPath().resolve("private"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        file = dir.resolve("publish.json");
        lock = dir.resolve("publish.lock");
        journal = new PublishJournal(dir, NOW);
    }

    @Test
    void missingGuardNeverReinitializesAnExistingJournal() throws Exception {
        journal.locked(true, session -> null);
        byte[] before = Files.readAllBytes(file);
        Path guard = dir.resolve("publish.lock");
        Files.delete(guard);

        var failure = assertThrows(Failure.class, () -> journal.locked(true, session -> fail()));
        assertEquals(PUBLISH_STATE_UNAVAILABLE, failure.problem.code());
        assertTrue(Files.notExists(guard));
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void independentLocksAndFingerprints() throws Exception {
        assertNotEquals(KEY, PublishJournal.fingerprint("43", "post"));
        assertNotEquals(KEY, PublishJournal.fingerprint("42", "post\n"));
        assertNotEquals(KEY, PublishJournal.fingerprint("4", "2post"));
        journal.locked(s -> {
            assertEquals(
                    PUBLISH_BUSY,
                    assertThrows(Failure.class, () -> journal.locked(other -> fail()))
                            .problem
                            .code());
            s.check();
            return null;
        });
        for (var path : new Path[] {file, lock}) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(path)));
        }
    }

    // A separate JVM holds the real lock at a persisted boundary until killed by the test.
    public static void main(String[] args) {
        var journal = new PublishJournal(Path.of(args[0]), NOW);
        var state = PublishJournal.State.valueOf(args[1]);
        journal.locked(s -> {
            var first = s.begin(KEY);
            if (state != CREATING) {
                s.update(first, state, "7", null);
            }
            System.out.println("ready");
            System.out.flush();
            try {
                System.in.read();
            } catch (java.io.IOException error) {
                throw new IllegalStateException(error);
            }
            return null;
        });
    }

    @ParameterizedTest
    @EnumSource(
            value = PublishJournal.State.class,
            names = {"CREATING", "CREATED", "PUBLISHING", "UNKNOWN"})
    void interruptedOperationsRequireExplicitDecision(PublishJournal.State state) throws Exception {
        var builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                PublishJournalTest.class.getName(),
                dir.toString(),
                state.name());
        builder.environment().clear();
        var child = builder.start();
        child.onExit().orTimeout(15, TimeUnit.SECONDS).exceptionally(error -> child.destroyForcibly());
        try {
            assertEquals("ready", child.inputReader().readLine());
            assertEquals(
                    PUBLISH_BUSY,
                    assertThrows(Failure.class, () -> journal.locked(s -> s.begin(KEY)))
                            .problem
                            .code());
        } finally {
            child.destroyForcibly();
            assertTrue(child.waitFor(5, TimeUnit.SECONDS));
        }
        var entry = journal.locked(s -> s.find(KEY));
        assertEquals(state, entry.state());
        var reopened = new PublishJournal(dir, Clock.offset(NOW, java.time.Duration.ofDays(7)));
        assertEquals(entry, reopened.locked(s -> s.find(KEY)));
        assertThrows(Failure.class, () -> reopened.locked(s -> s.begin(KEY)));
        PublishMaintenance.reconcile(reopened, entry, "NOT_SENT");
        assertNull(reopened.locked(s -> s.find(KEY)));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"missing", "no-lock", "symlink", "link", "wide", "oversize", "duplicate", "version", "invalid"})
    void unsafeFilesBlockChanges(String mode) throws Exception {
        journal.locked(s -> s.begin(KEY));
        switch (mode) {
            case "missing" -> Files.delete(file);
            case "no-lock" -> Files.delete(lock);
            case "symlink" -> Files.createSymbolicLink(file, Files.move(file, dir.resolve("old")));
            case "link" -> Files.createLink(dir.resolve("other"), file);
            case "wide" -> Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
            case "oversize" -> Files.writeString(file, " ".repeat(1 << 20) + "{\"version\":1,\"operations\":[]}");
            case "duplicate" -> Files.writeString(file, "{\"version\":1,\"version\":1,\"operations\":[]}");
            case "version" -> Files.writeString(file, "{\"version\":2,\"operations\":[]}");
            case "invalid" -> Files.writeString(file, "{");
        }
        assertEquals(
                PUBLISH_STATE_UNAVAILABLE,
                assertThrows(Failure.class, () -> journal.locked(s -> fail()))
                        .problem
                        .code());
    }

    @Test
    void fullJournalNeverEvictsUnresolvedOperations() throws Exception {
        journal.locked(s -> null);
        var data = IntStream.range(0, 1000)
                .mapToObj(i -> "{\"operationId\":\"" + UUID.randomUUID() + "\",\"fingerprint\":\""
                        + PublishJournal.fingerprint("42", "post" + i) + "\",\"state\":\"UNKNOWN\","
                        + "\"updatedAt\":\"2025-01-01T00:00:00Z\",\"containerId\":null,\"postId\":null}")
                .collect(Collectors.joining(",", "{\"version\":1,\"operations\":[", "]}"));
        Files.writeString(file, data);
        assertNotNull(journal.locked(s -> s.find(PublishJournal.fingerprint("42", "post0"))));
        assertEquals(
                PUBLISH_STATE_UNAVAILABLE,
                assertThrows(Failure.class, () -> journal.locked(s -> s.begin(KEY)))
                        .problem
                        .code());
        assertEquals(data, Files.readString(file));
    }
}
