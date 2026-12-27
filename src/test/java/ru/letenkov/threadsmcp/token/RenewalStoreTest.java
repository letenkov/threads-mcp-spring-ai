package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.BLOCKED;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.PENDING;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.READY;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.REAUTHORIZE;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.RETRY_AT;

@EnabledOnOs({OS.LINUX, OS.MAC})
class RenewalStoreTest {
    private static final RenewalSnapshot.Policy POLICY = new RenewalSnapshot.Policy(7, Duration.ofHours(6));
    private static final Instant NOW = Instant.parse("2026-02-26T00:00:00Z");
    private static final TokenState NEW = new TokenState(
            "synthetic-next", TokenState.Kind.LONG, NOW, NOW.plus(Duration.ofDays(60)), NOW, Set.of("threads_basic"));
    private static final RenewalSnapshot NEXT = new RenewalSnapshot(NEW, 2, POLICY, READY, null, 0);

    @TempDir
    Path temp;

    private Path file;
    private Path lock;
    private RenewalReader reader;
    private RenewalSnapshot initial;
    private RenewalSnapshot pending;
    private String fixture;

    private String fixture(int version) throws IOException {
        try (var in = getClass().getResourceAsStream("/fixtures/store-v" + version + ".json")) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static void mode(Path path, String mode) throws IOException {
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(mode));
    }

    @BeforeEach
    void setup() throws IOException {
        var dir = Files.createDirectory(temp.toRealPath().resolve("private"));
        mode(dir, "rwx------");
        file = dir.resolve("token.json");
        lock = dir.resolve("token.json.lock");
        fixture = fixture(2);
        Files.writeString(file, fixture);
        mode(file, "rw-------");
        reader = new RenewalReader(file, "42", POLICY);
        initial = reader.load();
        pending = state(PENDING, 0);
    }

    private RenewalSnapshot state(RenewalSnapshot.Phase phase, int failures) {
        return new RenewalSnapshot(
                initial.token(), 1, POLICY, phase, phase == RETRY_AT ? NOW.plusSeconds(45) : null, failures);
    }

    @Test
    void retryAndCommitAcrossReopens() throws IOException {
        assertFalse(Files.exists(lock));
        var retry = state(RETRY_AT, 1);
        try (var writer = new FileTokenStore(file, "42")) {
            writer.saveRenewal(initial, pending);
            assertEquals(pending, reader.load());
            writer.saveRenewal(pending, retry);
        }
        try (var writer = new FileTokenStore(file, "42")) {
            assertEquals(retry, reader.load());
            var attempt = state(PENDING, 1);
            writer.saveRenewal(retry, attempt);
            writer.saveRenewal(attempt, NEXT);
        }
        assertEquals(NEXT, new RenewalReader(file, "42", POLICY).load());
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        assertFalse(initial.toString().contains("synthetic"));
    }

    @Test
    void cannotEraseUnknownOutcomeOrRevocation() throws IOException {
        try (var writer = new FileTokenStore(file, "42")) {
            writer.saveRenewal(initial, pending);
            var blocked = state(BLOCKED, 0);
            writer.saveRenewal(pending, blocked);
            assertEquals(blocked, reader.load());
            assertThrows(IOException.class, () -> writer.saveRenewal(blocked, pending));
            var revoked = state(REAUTHORIZE, 0);
            writer.saveRenewal(blocked, revoked);
            assertEquals(revoked, reader.load());
            assertThrows(IOException.class, () -> writer.saveRenewal(revoked, NEXT));
        }
    }

    @Test
    void versionsAreMutuallyExclusive() throws IOException {
        try (var writer = new FileTokenStore(file, "42")) {
            assertThrows(IOException.class, writer::load);
            assertThrows(IOException.class, () -> writer.save(NEW));
            assertEquals(initial, reader.load());
            Files.writeString(file, fixture(1));
            assertEquals(initial.token(), writer.load().orElseThrow());
            assertThrows(IOException.class, reader::load);
            assertThrows(IOException.class, () -> writer.saveRenewal(initial, pending));
            assertEquals(initial.token(), writer.load().orElseThrow());
        }
    }

    @Test
    void requiresExistingRecordAndMatchingOwnerAndPolicy() throws IOException {
        assertThrows(IOException.class, new RenewalReader(file, "43", POLICY)::load);
        var other = new RenewalSnapshot.Policy(7, Duration.ofHours(1));
        assertThrows(IOException.class, new RenewalReader(file, "42", other)::load);
        Files.delete(file);
        assertThrows(IOException.class, reader::load);
        try (var writer = new FileTokenStore(file, "42")) {
            assertThrows(IOException.class, () -> writer.saveRenewal(initial, pending));
            assertFalse(Files.exists(file));
        }
    }

    @Test
    void checksLockAndCompleteSourceSnapshot() throws IOException {
        var writer = new FileTokenStore(file, "42");
        try (writer) {
            assertThrows(IOException.class, () -> writer.saveRenewal(initial, NEXT));
            writer.saveRenewal(initial, pending);
            assertThrows(IOException.class, () -> writer.saveRenewal(initial, pending));
            var skipped = new RenewalSnapshot(NEW, 3, POLICY, READY, null, 0);
            assertThrows(IOException.class, () -> writer.saveRenewal(pending, skipped));
            var reused = new RenewalSnapshot(initial.token(), 2, POLICY, READY, null, 0);
            assertThrows(IOException.class, () -> writer.saveRenewal(pending, reused));
            Files.move(lock, lock.resolveSibling("original"));
            mode(Files.createFile(lock), "rw-------");
            assertThrows(IOException.class, () -> writer.saveRenewal(pending, NEXT));
        }
        assertThrows(IOException.class, () -> writer.saveRenewal(pending, NEXT));
        assertEquals(pending, reader.load());
    }

    @Test
    void rejectsStaleGenerationPolicyChangesAndOversizedReplacement() throws IOException {
        try (var writer = new FileTokenStore(file, "42")) {
            writer.saveRenewal(initial, pending);
            var changed =
                    new RenewalSnapshot(NEW, 2, new RenewalSnapshot.Policy(7, Duration.ofHours(2)), READY, null, 0);
            assertThrows(IOException.class, () -> writer.saveRenewal(pending, changed));
            var large = new TokenState("x".repeat(65536), TokenState.Kind.LONG, NOW, NEW.expiresAt(), NOW, null);
            var oversized = new RenewalSnapshot(large, 2, POLICY, READY, null, 0);
            assertThrows(IOException.class, () -> writer.saveRenewal(pending, oversized));
            assertEquals(pending, reader.load());
            writer.saveRenewal(pending, NEXT);
            assertThrows(IOException.class, () -> writer.saveRenewal(pending, state(BLOCKED, 0)));
            assertEquals(NEXT, reader.load());
        }
    }

    @Test
    void refusesUnsafeFilesEvenAfterFirstRead() throws IOException {
        mode(file, "rw-r-----");
        assertThrows(IOException.class, reader::load);
        mode(file, "rw-------");
        mode(file.getParent(), "rwxr-x---");
        assertThrows(IOException.class, reader::load);
        mode(file.getParent(), "rwx------");
        var copy = file.resolveSibling("copy");
        Files.createLink(copy, file);
        assertThrows(IOException.class, reader::load);
        Files.delete(file);
        Files.createSymbolicLink(file, copy);
        assertThrows(IOException.class, reader::load);
        Files.delete(file);
        Files.createDirectory(file);
        assertThrows(IOException.class, reader::load);
    }

    @Test
    void rejectsCoercedTypesAndInconsistentRetries() throws IOException {
        var retry = fixture.replace("READY", "RETRY_AT")
                .replace("\"failures\": 0", "\"failures\": 1")
                .replace("\"retryAt\": null", "\"retryAt\": \"2026-02-26T00:00:45Z\"");
        Files.writeString(file, retry);
        assertEquals(state(RETRY_AT, 1), reader.load());
        for (String bad : new String[] {
            fixture.replace("\"42\"", "42"),
            fixture.replace("\"synthetic-store-token\"", "123"),
            fixture.replace("\"threads_basic\"", "true"),
            fixture.replace("\"version\": 2", "\"version\": 2.5"),
            fixture.replace("\"generation\": 1", "\"generation\": \"1\""),
            retry.replace("\"failures\": 1", "\"failures\": 0"),
            retry.replace("45Z", "45+01:00"),
            retry.replace("RETRY_AT", "PENDING")
        }) {
            Files.writeString(file, bad);
            assertThrows(IOException.class, reader::load);
        }
    }

    @Test
    void rejectsCorruptionWithoutExposingInput() throws IOException {
        for (String bad : new String[] {
            fixture + "{}",
            fixture.replace("{", "{\"version\":2,"),
            fixture.replace("{", "{\"unknown\":0,"),
            fixture.replace("\"version\": 2", "\"version\": 3"),
            fixture.replace("\"generation\": 1", "\"generation\": 0"),
            fixture.replace("PT6H", "P7D"),
            fixture.replace("LONG", "SHORT"),
            fixture.replace("READY", "RETRY_AT"),
            fixture.replace("READY", "synthetic-store-token"),
            fixture.replace("bearer", "other"),
            fixture.replace("\"failures\": 0", "\"failures\": 1"),
            fixture.replace("2026-03", "2025-03"),
            fixture.replace("\"retryAt\": null,", ""),
            fixture.replace("null,", "\"2026-01-02T00:00:00Z\","),
            fixture.replace("synthetic-store-token", "bad token"),
            fixture.replace("42", "43"),
            fixture.replace("00Z", "00+00:00"),
            fixture.replace("READY", "BLOCKED").replace(": 0", ": -1"),
            fixture + " ".repeat(65536),
            "null",
            ""
        }) {
            Files.writeString(file, bad);
            var failure = assertThrows(IOException.class, reader::load);
            assertNull(failure.getCause());
            assertFalse(failure.toString().contains("synthetic"));
            assertFalse(failure.toString().contains(file.toString()));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void boundedRetryOnConcurrentReplacement(boolean continuous) throws IOException {
        var calls = new AtomicInteger();
        TokenFile.Read race = path -> {
            var bytes = TokenFile.readBytes(path);
            if (calls.incrementAndGet() == 1 || continuous) {
                var replacement = path.resolveSibling("replacement");
                Files.write(replacement, RenewalReader.encode("42", NEXT));
                mode(replacement, "rw-------");
                Files.move(replacement, path, ATOMIC_MOVE, REPLACE_EXISTING);
            }
            return bytes;
        };
        var source = new TokenFile(file, "42");
        if (continuous) {
            assertThrows(IOException.class, () -> source.read(race));
        } else {
            assertArrayEquals(RenewalReader.encode("42", NEXT), source.read(race));
        }
        assertEquals(continuous ? 3 : 2, calls.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void interruptedCommitExposesOnlyWholeSnapshots(boolean moved) throws IOException {
        try (var writer = new FileTokenStore(file, "42")) {
            writer.saveRenewal(initial, pending);
        }
        try (var writer = new FileTokenStore(file, "42", (from, to) -> {
            assertEquals(pending, reader.load());
            assertArrayEquals(RenewalReader.encode("42", NEXT), Files.readAllBytes(from));
            if (moved) {
                Files.move(from, to, ATOMIC_MOVE, REPLACE_EXISTING);
            }
            throw new IOException("synthetic-next");
        })) {
            var failure = assertThrows(IOException.class, () -> writer.saveRenewal(pending, NEXT));
            assertFalse(failure.toString().contains("synthetic-next"));
            assertNull(failure.getCause());
        }
        assertEquals(moved ? NEXT : pending, reader.load());
        try (var entries = Files.list(file.getParent())) {
            assertEquals(Set.of(file, lock), Set.copyOf(entries.toList()));
        }
    }
}
