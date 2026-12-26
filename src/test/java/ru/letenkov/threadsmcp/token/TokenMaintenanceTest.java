package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.client.ManagedFixture;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.token.TokenMaintenance.Result;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.test.web.client.ExpectedCount.manyTimes;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.BLOCKED;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.PENDING;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.READY;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.REAUTHORIZE;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.RETRY_AT;
import static ru.letenkov.threadsmcp.token.TokenMaintenance.Result.DONE;
import static ru.letenkov.threadsmcp.token.TokenMaintenance.Result.INVALID_COMMAND;
import static ru.letenkov.threadsmcp.token.TokenMaintenance.Result.OWNER_CHECK_FAILED;
import static ru.letenkov.threadsmcp.token.TokenMaintenance.Result.STORE_UNAVAILABLE;
import static ru.letenkov.threadsmcp.token.TokenMaintenance.Result.WRITE_UNCONFIRMED;

@EnabledOnOs({OS.LINUX, OS.MAC})
@Timeout(30)
class TokenMaintenanceTest {
    private static final Instant NOW = Instant.parse("2026-02-26T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final RenewalSnapshot.Policy POLICY = new RenewalSnapshot.Policy(7, Duration.ofHours(6));
    private static final TokenState ORIGINAL = new TokenState(
            "synthetic-original",
            TokenState.Kind.LONG,
            NOW.minus(Duration.ofDays(54)),
            NOW.plus(Duration.ofDays(6)),
            NOW.minus(Duration.ofDays(52)),
            Set.of("threads_basic"));
    private static final TokenState NEW = new TokenState(
            "synthetic-replacement",
            TokenState.Kind.LONG,
            NOW.minusSeconds(30),
            NOW.plus(Duration.ofDays(59)),
            null,
            null);

    private final Map<String, String> env = new HashMap<>();
    private final AtomicInteger calls = new AtomicInteger();
    private Path file;
    private Path guard;
    private RenewalReader reader;
    private ThreadsApiClient client;
    private String owner = "42";
    private TokenState expected = ORIGINAL;
    private Runnable duringVerification = () -> {};

    @BeforeEach
    void setup(@TempDir Path temp) throws IOException {
        var dir = Files.createDirectory(
                temp.toRealPath().resolve("private"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        file = dir.resolve("token.json");
        guard = dir.resolve("token.json.maintenance.lock");
        env.put("THREADS_TOKEN_STORAGE_PATH", file.toString());
        env.put("THREADS_USER_ID", "42");
        try (var store = legacy()) {
            store.save(ORIGINAL);
        }
        reader = new RenewalReader(file, "42", POLICY);
        var builder = RestClient.builder();
        var mock = MockRestServiceServer.bindTo(builder).build();
        mock.expect(manyTimes(), requestTo("https://graph.threads.net/v1.0/me?fields=id"))
                .andRespond(request -> {
                    calls.incrementAndGet();
                    assertTrue(("Bearer " + expected.accessToken())
                            .equals(request.getHeaders().getFirst("Authorization")));
                    assertThrows(IOException.class, this::legacy);
                    assertThrows(IOException.class, () -> RenewalCoordinator.open(file, "42", POLICY, CLOCK));
                    duringVerification.run();
                    return withSuccess("{\"id\":\"" + owner + "\"}", MediaType.APPLICATION_JSON)
                            .createResponse(request);
                });
        client = ManagedFixture.sharedClient("42", CLOCK, () -> fail("No bootstrap"), builder.build());
    }

    private FileTokenStore legacy() throws IOException {
        return new FileTokenStore(file, "42");
    }

    private Result run(String... args) {
        return new TokenMaintenance(client, CLOCK).run(args, env);
    }

    private void replacement() {
        expected = NEW;
        env.put("THREADS_ACCESS_TOKEN", NEW.accessToken());
        env.put("THREADS_TOKEN_KIND", "long");
        env.put("THREADS_TOKEN_ISSUED_AT", NEW.issuedAt().toString());
        env.put("THREADS_TOKEN_EXPIRES_AT", NEW.expiresAt().toString());
    }

    private void phase(RenewalSnapshot.Phase phase) throws IOException {
        try (var writer = RenewalCoordinator.open(file, "42", POLICY, CLOCK)) {
            if (phase == REAUTHORIZE) {
                writer.update(s -> s.withPhase(REAUTHORIZE));
                return;
            }
            writer.update(s -> s.withPhase(PENDING));
            if (phase == RETRY_AT) {
                writer.update(s -> new RenewalSnapshot(s.token(), 1, POLICY, RETRY_AT, NOW.plusSeconds(60), 1));
            } else if (phase == BLOCKED) {
                writer.update(s -> s.withPhase(BLOCKED));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"migrate", "rollback", "recover"})
    void isolatedCommand(String command, @TempDir Path temp) throws Exception {
        var builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                TokenMaintenanceTest.class.getName(),
                command);
        builder.environment().clear();
        builder.directory(temp.toRealPath().toFile());
        var process = builder.start();
        try {
            assertTrue(process.waitFor(15, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue());
            assertEquals(-1, process.getInputStream().read());
            assertEquals("DONE", process.errorReader().readLine());
            assertNull(process.errorReader().readLine());
        } finally {
            process.destroyForcibly();
        }
    }

    // Test classpath only. Always create a fresh synthetic store and mock the owner endpoint.
    public static void main(String[] args) throws IOException {
        var fixture = new TokenMaintenanceTest();
        fixture.setup(Path.of(""));
        if (!args[0].equals("migrate")) {
            assertEquals(DONE, fixture.run("migrate"));
        }
        if (args[0].equals("recover")) {
            fixture.phase(BLOCKED);
            fixture.replacement();
        }
        System.err.println(fixture.run(args));
    }

    @Test
    void roundTripPreservesAllMetadataAndRejectsDuplicateCommands() throws IOException {
        var key = Files.getAttribute(file.resolveSibling("token.json.lock"), "unix:fileKey");
        assertFalse(Files.exists(guard));
        assertEquals(DONE, run("migrate"));
        assertEquals(new RenewalSnapshot(ORIGINAL, 1, POLICY, READY, null, 0), reader.load());
        assertEquals(0, Files.size(guard));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(guard)));
        assertEquals(STORE_UNAVAILABLE, run("migrate"));
        try (var old = legacy()) {
            assertThrows(IOException.class, old::load);
            assertThrows(IOException.class, () -> old.save(ORIGINAL));
        }
        assertEquals(DONE, run("rollback"));
        assertEquals(STORE_UNAVAILABLE, run("rollback"));
        try (var old = legacy()) {
            assertEquals(ORIGINAL, old.load().orElseThrow());
        }
        assertEquals(key, Files.getAttribute(file.resolveSibling("token.json.lock"), "unix:fileKey"));
        assertEquals(2, calls.get());
        assertEquals(DONE, run("migrate"));
        assertEquals(ORIGINAL, reader.load().token());
    }

    @Test
    void rollbackUsesLiveGenerationEvenWithOldBackupAndBootstrap() throws IOException {
        Files.copy(file, file.resolveSibling("token.json.bak"));
        assertEquals(DONE, run("migrate"));
        try (var writer = RenewalCoordinator.open(file, "42", POLICY, CLOCK)) {
            writer.update(s -> s.withPhase(PENDING));
            writer.update(s -> new RenewalSnapshot(NEW, 2, POLICY, READY, null, 0));
        }
        expected = NEW;
        env.put("THREADS_ACCESS_TOKEN", ORIGINAL.accessToken());
        assertEquals(DONE, run("rollback"));
        try (var old = legacy()) {
            assertEquals(NEW, old.load().orElseThrow());
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = RenewalSnapshot.Phase.class,
            names = {"PENDING", "BLOCKED", "REAUTHORIZE"})
    void unresolvedOperationsRequireFreshVerifiedRecovery(RenewalSnapshot.Phase state) throws IOException {
        assertEquals(DONE, run("migrate"));
        phase(state);
        var original = reader.load();
        assertEquals(STORE_UNAVAILABLE, run("rollback"));
        replacement();
        owner = "43";
        assertEquals(OWNER_CHECK_FAILED, run("recover"));
        assertEquals(original, reader.load());
        owner = "42";
        assertEquals(DONE, run("recover"));
        var ready = new RenewalSnapshot(NEW, 2, POLICY, READY, null, 0);
        assertEquals(ready, reader.load());
        assertEquals(STORE_UNAVAILABLE, run("recover"));
        assertEquals(ready, reader.load());
        assertEquals(DONE, run("rollback"));
        try (var old = legacy()) {
            assertEquals(NEW, old.load().orElseThrow());
        }
    }

    @Test
    void sharedGuardCannotAuthorizeRollbackEvenForWriter() throws IOException {
        assertEquals(DONE, run("migrate"));
        var source = new TokenFile(file, "42");
        var snapshot = reader.load();
        try (var shared = TokenLock.maintenance(source, true);
                var store = new FileTokenStore(source, shared, FileTokenStore.ATOMIC)) {
            assertTrue(store.tryWriter());
            assertThrows(IOException.class, () -> store.rollback(snapshot, CLOCK));
        }
        assertEquals(snapshot, reader.load());
    }

    @Test
    void migrationRequiresKnownOriginAndUnexpiredToken() throws IOException {
        for (var state : new TokenState[] {
            new TokenState("synthetic", TokenState.Kind.LONG, null, ORIGINAL.expiresAt(), null, null),
            new TokenState("synthetic", TokenState.Kind.LONG, ORIGINAL.issuedAt(), null, null, null),
            new TokenState("synthetic", TokenState.Kind.LONG, ORIGINAL.issuedAt(), NOW, null, null)
        }) {
            try (var store = legacy()) {
                store.save(state);
            }
            assertEquals(STORE_UNAVAILABLE, run("migrate"));
            try (var store = legacy()) {
                assertEquals(state, store.load().orElseThrow());
            }
        }
        assertEquals(0, calls.get());
    }

    @Test
    void refusesToClearARetryDeadline() throws IOException {
        assertEquals(DONE, run("migrate"));
        phase(RETRY_AT);
        var retry = reader.load();
        replacement();
        assertEquals(STORE_UNAVAILABLE, run("recover"));
        assertEquals(STORE_UNAVAILABLE, run("rollback"));
        assertEquals(retry, reader.load());
        assertEquals(1, calls.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "short", "same", "older", "future", "expired", "invalid", "offset"})
    void refusesUnsafeRecoveryBeforeContactingUpstream(String reason) throws IOException {
        assertEquals(DONE, run("migrate"));
        phase(BLOCKED);
        replacement();
        switch (reason) {
            case "missing" -> env.remove("THREADS_ACCESS_TOKEN");
            case "short" -> env.put("THREADS_TOKEN_KIND", "short");
            case "same" -> env.put("THREADS_ACCESS_TOKEN", ORIGINAL.accessToken());
            case "older" -> env.put(
                    "THREADS_TOKEN_ISSUED_AT", ORIGINAL.issuedAt().toString());
            case "future" -> env.put(
                    "THREADS_TOKEN_ISSUED_AT", NOW.plusSeconds(1).toString());
            case "expired" -> env.put("THREADS_TOKEN_EXPIRES_AT", NOW.toString());
            case "invalid" -> env.put("THREADS_TOKEN_ISSUED_AT", "private-markerZ");
            case "offset" -> env.put("THREADS_TOKEN_ISSUED_AT", "2026-02-25T00:00:00+01:00");
            default -> fail();
        }
        assertNotEquals(DONE, run("recover"));
        assertEquals(BLOCKED, reader.load().phase());
        assertEquals(1, calls.get());
    }

    @Test
    void mismatchesCannotOverwriteTheStore() throws IOException {
        var original = Files.readAllBytes(file);
        owner = "43";
        assertEquals(OWNER_CHECK_FAILED, run("migrate"));
        assertArrayEquals(original, Files.readAllBytes(file));
        owner = "42";
        assertEquals(DONE, run("migrate"));
        var migrated = reader.load();
        owner = "43";
        assertEquals(OWNER_CHECK_FAILED, run("rollback"));
        env.put("THREADS_TOKEN_REFRESH_CHECK_INTERVAL", "PT1H");
        assertEquals(STORE_UNAVAILABLE, run("rollback"));
        env.remove("THREADS_TOKEN_REFRESH_CHECK_INTERVAL");
        env.put("THREADS_USER_ID", "43");
        assertEquals(STORE_UNAVAILABLE, run("rollback"));
        assertEquals(migrated, reader.load());
        assertEquals(3, calls.get());
    }

    @Test
    void runningV1AndV2ProcessesPreventMaintenance() throws Exception {
        try (var old = legacy()) {
            assertEquals(STORE_UNAVAILABLE, run("migrate"));
            assertEquals(0, calls.get());
            assertEquals(ORIGINAL, old.load().orElseThrow());
        }
        assertEquals(DONE, run("migrate"));
        try (var active = new RenewalCoordinatorTest.Child(file)) {
            assertEquals("READY", active.receive());
            active.send("START");
            assertEquals(RenewalCoordinator.Role.WRITER, active.role());
            assertEquals(STORE_UNAVAILABLE, run("rollback"));
            assertEquals(1, calls.get());
            active.exit();
        }
        assertEquals(DONE, run("rollback"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"migrate", "rollback", "recover"})
    void interruptedReplacementNeverReplaysTheCommand(String command) throws IOException {
        if (!command.equals("migrate")) {
            assertEquals(DONE, run("migrate"));
        }
        if (command.equals("recover")) {
            phase(PENDING);
            replacement();
        }
        var original = Files.readAllBytes(file);
        var moves = new AtomicInteger();
        for (boolean after : new boolean[] {false, true}) {
            var maintenance = new TokenMaintenance(client, CLOCK, (from, to) -> {
                moves.incrementAndGet();
                if (after) {
                    FileTokenStore.ATOMIC.move(from, to);
                }
                throw new IOException("private-marker");
            });
            assertEquals(WRITE_UNCONFIRMED, maintenance.run(new String[] {command}, env));
            if (!after) {
                assertArrayEquals(original, Files.readAllBytes(file));
            }
        }
        assertEquals(2, moves.get());
        assertEquals(STORE_UNAVAILABLE, run(command));
        if (command.equals("rollback")) {
            try (var old = legacy()) {
                assertEquals(ORIGINAL, old.load().orElseThrow());
            }
        } else {
            assertEquals(expected, reader.load().token());
            assertEquals(READY, reader.load().phase());
        }
        try (var entries = Files.list(file.getParent())) {
            assertEquals(3, entries.count());
        }
    }

    @Test
    void replacementDuringOwnerCheckCannotBeOverwritten() throws IOException {
        duringVerification = () -> {
            try {
                Files.writeString(file, "{}");
            } catch (IOException error) {
                throw new AssertionError(error);
            }
        };
        assertEquals(WRITE_UNCONFIRMED, run("migrate"));
        assertEquals("{}", Files.readString(file));
    }

    @Test
    void corruptOrMissingV2GuardIsNeverRecreated() throws IOException {
        assertEquals(DONE, run("migrate"));
        Files.delete(guard);
        assertEquals(STORE_UNAVAILABLE, run("migrate"));
        assertEquals(STORE_UNAVAILABLE, run("rollback"));
        assertFalse(Files.exists(guard));
        Files.createSymbolicLink(guard, file);
        assertEquals(STORE_UNAVAILABLE, run("rollback"));
        assertEquals(1, calls.get());
    }

    @Test
    void rejectsArgumentsWithoutOpeningAStore() {
        assertEquals(INVALID_COMMAND, run());
        assertEquals(INVALID_COMMAND, run("recover", "private-marker"));
        assertEquals(INVALID_COMMAND, run("unknown"));
        assertEquals(0, calls.get());
        assertFalse(Files.exists(guard));
    }
}
