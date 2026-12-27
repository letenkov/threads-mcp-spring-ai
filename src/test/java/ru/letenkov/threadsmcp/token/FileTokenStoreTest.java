package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledOnOs({OS.LINUX, OS.MAC})
class FileTokenStoreTest {
    private static final String OWNER = "42";
    private static final Instant NOW = Instant.parse("2026-01-03T00:00:00Z");
    private static final TokenState FIRST = new TokenState(
            "synthetic-one",
            TokenState.Kind.LONG,
            NOW.minusSeconds(100),
            NOW,
            NOW.minusSeconds(50),
            Set.of("threads_basic"));
    private static final TokenState NEXT =
            new TokenState("synthetic-two", TokenState.Kind.LONG, null, null, null, null);

    @TempDir
    Path temp;

    private Path dir;
    private Path file;
    private Path lock;

    @BeforeEach
    void setup() throws IOException {
        temp = temp.toRealPath();
        dir = Files.createDirectory(
                temp.resolve("private"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        file = dir.resolve("state.json");
        lock = dir.resolve("state.json.lock");
    }

    private FileTokenStore open() throws IOException {
        return new FileTokenStore(file, OWNER);
    }

    private static void mode(Path path, String value) throws IOException {
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(value));
    }

    private static void assertPrivate(Path path) throws IOException {
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(path)));
    }

    @Test
    void restartPreservesMetadataAndUnknownDates() throws IOException {
        try (var store = open()) {
            assertTrue(store.load().isEmpty());
            store.save(FIRST);
            assertPrivate(file);
            assertPrivate(lock);
        }
        try (var store = open()) {
            var loaded = store.load().orElseThrow();
            assertEquals(FIRST, loaded);
            assertEquals(TokenState.Status.EXPIRED, loaded.status(Clock.fixed(NOW, ZoneOffset.UTC)));
            store.save(NEXT);
            assertPrivate(file);
        }
        try (var store = open()) {
            assertEquals(NEXT, store.load().orElseThrow());
        }
    }

    @Test
    void wrongAccountCannotLoadOrOverwrite() throws IOException {
        try (var store = open()) {
            store.save(FIRST);
        }
        try (var other = new FileTokenStore(file, "43")) {
            assertThrows(IOException.class, other::load);
            assertThrows(IOException.class, () -> other.save(NEXT));
        }
        try (var store = open()) {
            assertEquals(FIRST, store.load().orElseThrow());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "synthetic-one", "null", "{}", "{\"version\":2}", "{\"token\":\"synthetic-one\"}"})
    void corruptFileIsNotTreatedAsMissing(String contents) throws IOException {
        Files.writeString(file, contents);
        mode(file, "rw-------");
        try (var store = open()) {
            var error = assertThrows(IOException.class, store::load);
            assertNull(error.getCause());
            assertFalse(error.toString().contains("synthetic-one"));
            assertThrows(IOException.class, () -> store.save(NEXT));
            assertEquals(contents, Files.readString(file));
        }
    }

    @Test
    void rejectsUnsupportedFormatAndTrailingContent() throws IOException {
        try (var store = open()) {
            store.save(FIRST);
            String original = Files.readString(file);
            for (String invalid : new String[] {
                original.replace("\"version\":1", "\"version\":2"),
                original + "{}",
                original.replace("bearer", "other"),
                original.replaceFirst("\\{", "{\"version\":1,"),
                "x".repeat(65537)
            }) {
                Files.writeString(file, invalid);
                assertThrows(IOException.class, store::load);
            }
        }
    }

    @Test
    void refusesInvalidTokenAndNeverPersistsShortToken() throws IOException {
        try (var store = open()) {
            for (var kind : TokenState.Kind.values()) {
                var state = new TokenState(
                        kind == TokenState.Kind.LONG ? "bad value" : "test", kind, null, null, null, null);
                assertThrows(IOException.class, () -> store.save(state));
            }
            assertFalse(Files.exists(file));
        }
    }

    @Test
    void rejectsUnsafeLocations() throws IOException {
        assertThrows(IOException.class, () -> new FileTokenStore(Path.of("token"), OWNER));
        assertThrows(IOException.class, () -> new FileTokenStore(dir.resolve(".env"), OWNER));
        assertThrows(IOException.class, () -> new FileTokenStore(lock, OWNER));
        assertThrows(IOException.class, () -> new FileTokenStore(file, ""));
        mode(dir, "rwxr-xr-x");
        assertThrows(IOException.class, this::open);
        mode(dir, "rwx------");
        mode(temp, "rwxrwx---");
        assertThrows(IOException.class, this::open);
        mode(temp, "rwx------");
        Files.createDirectory(temp.resolve(".git"));
        assertThrows(IOException.class, this::open);
    }

    @Test
    void fileOwnerMustMatchProcessUid() throws IOException {
        Files.createFile(file);
        mode(file, "rw-------");
        long owner = ((Number) Files.getAttribute(file, "unix:uid")).longValue();
        assertNotNull(TokenFile.checkFile(file, owner));
        assertThrows(IOException.class, () -> TokenFile.checkFile(file, owner + 1));
    }

    @Test
    void rejectsExposedLockAndBuildDirectory() throws IOException {
        Files.createFile(lock);
        mode(lock, "rw-r--r--");
        assertThrows(IOException.class, this::open);
        Path build = Files.createDirectory(dir.resolve("target"));
        mode(build, "rwx------");
        assertThrows(IOException.class, () -> new FileTokenStore(build.resolve("state"), OWNER));
        assertFalse(Files.exists(build.resolve("state.lock")));
    }

    @Test
    void refusesChangedPermissionsAndReplacedLock() throws IOException {
        try (var store = open()) {
            store.save(FIRST);
            mode(file, "rw-r-----");
            assertThrows(IOException.class, store::load);
            assertThrows(IOException.class, () -> store.save(NEXT));
            mode(file, "rw-------");
            Files.move(lock, dir.resolve("former"));
            Files.createFile(lock);
            mode(lock, "rw-------");
            assertThrows(IOException.class, () -> store.save(NEXT));
        }
    }

    @Test
    void refusesSymlinksHardLinksAndDirectories() throws IOException {
        Path other = Files.writeString(temp.resolve("other"), "unchanged");
        mode(other, "rw-------");
        Path alias = Files.createSymbolicLink(temp.resolve("alias"), dir);
        assertThrows(IOException.class, () -> new FileTokenStore(alias.resolve("state"), OWNER));
        Files.createSymbolicLink(lock, other);
        assertThrows(IOException.class, this::open);
        Files.delete(lock);
        try (var store = open()) {
            Files.createSymbolicLink(file, other);
            assertThrows(IOException.class, store::load);
            assertThrows(IOException.class, () -> store.save(NEXT));
            Files.delete(file);
            Files.createLink(file, other);
            assertThrows(IOException.class, store::load);
            Files.delete(file);
            Files.createDirectory(file);
            assertThrows(IOException.class, store::load);
            assertEquals("unchanged", Files.readString(other));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void failureBeforeReplacementLeavesPreviousFile(boolean unsupported) throws IOException {
        try (var store = open()) {
            store.save(FIRST);
        }
        try (var store = new FileTokenStore(file, OWNER, (from, to) -> {
            assertEquals(dir, from.getParent());
            assertPrivate(from);
            assertEquals(file, to);
            if (unsupported) {
                throw new AtomicMoveNotSupportedException("test", "test", "fixture");
            }
            throw new java.io.InterruptedIOException();
        })) {
            var failure = assertThrows(IOException.class, () -> store.save(NEXT));
            if (unsupported) {
                assertInstanceOf(AtomicMoveNotSupportedException.class, failure);
            } else {
                assertInstanceOf(java.io.InterruptedIOException.class, failure);
            }
            assertEquals(FIRST, store.load().orElseThrow());
            try (var entries = Files.list(dir)) {
                assertEquals(Set.of(file, lock), Set.copyOf(entries.toList()));
            }
        }
    }

    @Test
    void contentionWithinJvmAndAcrossProcesses() throws Exception {
        var store = open();
        try (store) {
            store.save(FIRST);
            assertThrows(IOException.class, this::open);
            assertEquals(23, child());
        }
        assertThrows(IOException.class, store::load);
        assertThrows(IOException.class, () -> store.save(NEXT));
        assertEquals(0, child());
    }

    private int child() throws Exception {
        var process = new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp",
                        System.getProperty("java.class.path"),
                        FileTokenStoreTest.class.getName(),
                        file.toString())
                .directory(temp.toFile())
                .redirectErrorStream(true)
                .start();
        try {
            assertTrue(process.waitFor(15, TimeUnit.SECONDS));
            return process.exitValue();
        } finally {
            process.destroyForcibly();
        }
    }

    public static void main(String[] args) throws Exception {
        try (var store = new FileTokenStore(Path.of(args[0]), OWNER)) {
            if (!FIRST.equals(store.load().orElseThrow())) {
                System.exit(2);
            }
        } catch (IOException e) {
            if (!e.getMessage().contains("already in use")) {
                throw e;
            }
            System.exit(23);
        }
    }
}
