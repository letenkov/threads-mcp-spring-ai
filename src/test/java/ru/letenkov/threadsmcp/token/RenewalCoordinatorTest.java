package ru.letenkov.threadsmcp.token;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static ru.letenkov.threadsmcp.token.RenewalCoordinator.Role.READER;
import static ru.letenkov.threadsmcp.token.RenewalCoordinator.Role.WRITER;

@EnabledOnOs({OS.LINUX, OS.MAC})
@Timeout(60)
class RenewalCoordinatorTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-02-26T00:00:00Z"), ZoneOffset.UTC);
    private static final RenewalSnapshot.Policy POLICY = new RenewalSnapshot.Policy(7, Duration.ofHours(6));
    private TokenFile source;
    private Path file;
    private Path writerLock;
    private Path maintenanceLock;

    @BeforeEach
    void setup(@TempDir Path temp) throws IOException {
        var dir = Files.createDirectory(
                temp.toRealPath().resolve("private"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        file = Files.createFile(dir.resolve("token.json"), TokenFile.privateMode());
        writerLock = dir.resolve("token.json.lock");
        maintenanceLock = dir.resolve("token.json.maintenance.lock");
        try (var in = getClass().getResourceAsStream("/fixtures/store-v2.json")) {
            Files.write(file, in.readAllBytes());
        }
        source = new TokenFile(file, "42");
        // A v1 installation already has the writer inode before maintenance provisions v2.
        try (var ignored = new FileTokenStore(file, "42")) {
            assertFalse(Files.exists(maintenanceLock));
        }
        Files.createFile(maintenanceLock, TokenFile.privateMode());
        RenewalCoordinator.maintain(source, store -> store.checkParticipant(true));
    }

    private static RenewalCoordinator open(Path file) throws IOException {
        return RenewalCoordinator.open(file, "42", POLICY, CLOCK);
    }

    private static RenewalSnapshot pending(RenewalSnapshot current) {
        return new RenewalSnapshot(
                current.token(), current.generation(), current.policy(), RenewalSnapshot.Phase.PENDING, null, 0);
    }

    @Test
    void sameJvmContentionIsNeverAReader() throws IOException {
        try (var v1 = new FileTokenStore(file, "42")) {
            assertThrows(IOException.class, () -> open(file));
            assertThrows(IOException.class, () -> RenewalCoordinator.maintain(source, s -> fail()));
        }
        try (var session = open(file)) {
            assertEquals(WRITER, session.role());
            assertThrows(IOException.class, () -> open(file));
            assertThrows(IOException.class, () -> new FileTokenStore(file, "42"));
            assertThrows(IOException.class, () -> RenewalCoordinator.maintain(source, s -> fail()));
            session.update(RenewalCoordinatorTest::pending);
        }
        RenewalCoordinator.maintain(source, store -> {
            assertThrows(IOException.class, () -> open(file));
            assertThrows(IOException.class, () -> new FileTokenStore(file, "42"));
        });
    }

    @Test
    void invalidStartupReleasesBothLocks() throws IOException {
        var expired = Clock.offset(CLOCK, Duration.ofDays(10));
        assertThrows(IOException.class, () -> RenewalCoordinator.open(file, "42", POLICY, expired));
        assertThrows(IOException.class, () -> RenewalCoordinator.open(file, "43", POLICY, CLOCK));
        Files.writeString(file, "synthetic-store-token");
        var error = assertThrows(IOException.class, () -> open(file));
        assertFalse(error.toString().contains("synthetic"));
        assertFalse(error.toString().contains(file.toString()));
        assertNull(error.getCause());
        RenewalCoordinator.maintain(source, store -> store.checkParticipant(true));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void lockReplacementOrUnsafeModeStopsAccess(boolean maintenance) throws IOException {
        Path path = maintenance ? maintenanceLock : writerLock;
        try (var session = open(file)) {
            Files.move(path, path.resolveSibling("original"));
            assertThrows(IOException.class, session::role);
            Files.createFile(path, TokenFile.privateMode());
            assertThrows(IOException.class, () -> session.update(s -> fail()));
        }
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-r-----"));
        assertThrows(IOException.class, () -> open(file));
        Files.delete(path);
        assertThrows(IOException.class, () -> open(file));
        assertThrows(IOException.class, () -> RenewalCoordinator.maintain(source, s -> fail()));
        assertFalse(Files.exists(path));
    }

    @Test
    void closeDrainsWriterAndRejectsLateTasks() throws Exception {
        var entered = new CountDownLatch(1);
        var proceed = new CountDownLatch(1);
        try (var session = open(file);
                var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var active = pool.submit(() -> {
                session.update(snapshot -> {
                    entered.countDown();
                    try {
                        assertTrue(proceed.await(10, TimeUnit.SECONDS));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IOException(interrupted);
                    }
                    return pending(snapshot);
                });
                return null;
            });
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            var shutdown = pool.submit(() -> {
                session.close();
                return null;
            });
            try {
                assertThrows(
                        java.util.concurrent.TimeoutException.class, () -> shutdown.get(200, TimeUnit.MILLISECONDS));
                assertThrows(IOException.class, () -> RenewalCoordinator.maintain(source, s -> fail()));
            } finally {
                proceed.countDown();
            }
            active.get(5, TimeUnit.SECONDS);
            shutdown.get(5, TimeUnit.SECONDS);
            assertThrows(IOException.class, () -> session.update(s -> fail()));
        }
        assertEquals(
                RenewalSnapshot.Phase.PENDING,
                new RenewalReader(source, POLICY).load().phase());
        RenewalCoordinator.maintain(source, store -> store.checkParticipant(true));
    }

    @Test
    void invalidSnapshotOnHandoffStopsReaderAndReleasesBothLocks() throws Exception {
        try (var writer = new Child(file)) {
            assertEquals("READY", writer.receive());
            writer.send("START");
            assertEquals(WRITER, writer.role());
            try (var reader = open(file)) {
                assertEquals(READER, reader.role());
                assertThrows(IOException.class, () -> reader.update(s -> fail()));
                Files.writeString(file, "corrupt");
                writer.exit();
                await().atMost(Duration.ofSeconds(9)).until(() -> {
                    try {
                        assertEquals(READER, reader.role());
                        return false;
                    } catch (IOException stopped) {
                        return true;
                    }
                });
                RenewalCoordinator.maintain(source, store -> store.checkParticipant(true));
            }
        }
    }

    @Test
    void threeJvmsHandOffTwiceWithoutRestart() throws Exception {
        var key = TokenFile.checkFile(writerLock, source.uid);
        try (var a = new Child(file);
                var b = new Child(file);
                var c = new Child(file)) {
            var live = new ArrayList<>(List.of(a, b, c));
            for (var child : live) {
                assertEquals("READY", child.receive());
            }
            for (var child : live) {
                child.send("START");
            }
            var first = singleWriter(live);
            live.remove(first);
            first.signal("STOP");
            try {
                // Observe both readers for longer than the longest election interval.
                await().during(Duration.ofMillis(5200))
                        .atMost(Duration.ofSeconds(9))
                        .until(() -> live.stream().allMatch(child -> child.role() == READER));
            } finally {
                first.signal("CONT");
            }
            assertEquals(WRITER, first.role());
            first.exit();
            var second = awaitWriter(live);
            live.remove(second);
            var last = live.getFirst();
            last.signal("STOP");
            try {
                second.exit();
                // Only a reader remains. Prove the writer lock alone is already free.
                try (var ignored = new FileTokenStore(file, "42")) {
                    assertTrue(Files.exists(writerLock));
                }
                assertThrows(IOException.class, () -> RenewalCoordinator.maintain(source, s -> fail()));
            } finally {
                last.signal("CONT");
            }
            assertSame(last, awaitWriter(live));
            last.exit();
        }
        RenewalCoordinator.maintain(source, store -> store.checkParticipant(true));
        assertEquals(key, TokenFile.checkFile(writerLock, source.uid));
        assertEquals(0, Files.size(maintenanceLock));
    }

    private static Child singleWriter(List<Child> live) {
        var writers = live.stream().filter(child -> child.role() == WRITER).toList();
        assertEquals(1, writers.size());
        return writers.getFirst();
    }

    private static Child awaitWriter(List<Child> live) {
        await().atMost(Duration.ofSeconds(10)).until(() -> live.stream().anyMatch(child -> child.role() == WRITER));
        return singleWriter(live);
    }

    static final class Child implements AutoCloseable {
        private final Process process;
        private final BufferedReader out;
        private final PrintWriter in;

        Child(Path file) throws IOException {
            this(file, RenewalCoordinatorTest.class);
        }

        Child(Path file, Class<?> main) throws IOException {
            var builder = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-cp",
                    System.getProperty("java.class.path"),
                    main.getName(),
                    file.toString());
            builder.environment().clear();
            process = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
            out = process.inputReader();
            in = new PrintWriter(process.outputWriter(), true);
        }

        void send(String command) {
            in.println(command);
        }

        String receive() {
            try {
                await().pollInterval(Duration.ofMillis(10))
                        .atMost(Duration.ofSeconds(5))
                        .until(() -> out.ready() || !process.isAlive());
                String line = out.readLine();
                assertNotNull(line, "Child exited before responding");
                return line;
            } catch (IOException error) {
                throw new AssertionError(error);
            }
        }

        RenewalCoordinator.Role role() {
            send("ROLE");
            return RenewalCoordinator.Role.valueOf(receive());
        }

        void signal(String signal) throws Exception {
            assertTrue(process.isAlive());
            var command = new ProcessBuilder("/bin/kill", "-" + signal, Long.toString(process.pid()));
            command.environment().clear();
            var sender = command.start();
            assertTrue(sender.waitFor(5, TimeUnit.SECONDS));
            assertEquals(0, sender.exitValue());
        }

        void exit() throws Exception {
            in.close();
            assertTrue(process.waitFor(5, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue());
        }

        @Override
        public void close() throws Exception {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
            assertTrue(process.waitFor(5, TimeUnit.SECONDS));
        }
    }

    public static void main(String[] args) throws Exception {
        var input = new BufferedReader(new java.io.InputStreamReader(System.in));
        System.out.println("READY");
        if (!"START".equals(input.readLine())) {
            return;
        }
        try (var session = open(Path.of(args[0]))) {
            while ("ROLE".equals(input.readLine())) {
                System.out.println(session.role());
            }
        }
    }
}
