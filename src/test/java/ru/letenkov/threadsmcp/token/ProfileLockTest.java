package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledOnOs({OS.LINUX, OS.MAC})
class ProfileLockTest {
    private Path home;
    private Path file;

    @BeforeEach
    void prepare(@TempDir Path temp) throws IOException {
        home = temp.toRealPath();
        file = home.resolve(".threads-mcp/profile-locks/work.lock");
    }

    @ParameterizedTest
    @ValueSource(strings = {"manual", "managed"})
    void twoReadersBlockChangesUntilLastExit(String mode) throws Exception {
        try (var change = ProfileLock.forChange(home, "work")) {
            change.checkExclusive();
            Path profiles = change.base().resolve("profiles");
            var permissions = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"));
            Files.createDirectory(profiles, permissions);
            Path dir = Files.createDirectory(profiles.resolve("work"), permissions);
            var config = Files.createFile(dir.resolve("config.json"), TokenFile.privateMode());
            Files.writeString(config, "{\"userId\":\"42\",\"tokenMode\":\"" + mode + "\"}");
            assertFalse(Files.exists(dir.resolve("token.json")));
            probe("reader", 2);
            probe("writer", 2);
        }
        var original = TokenFile.unixAttributes(file).get("fileKey");
        Process child = start("hold");
        try {
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> child.getInputStream().available() > 0 || !child.isAlive());
            assertEquals(1, child.getInputStream().read());
            try (var reader = ProfileLock.forUse(home, "work")) {
                assertEquals(mode, reader.read().tokenMode());
                assertThrows(IOException.class, reader::checkExclusive);
                assertThrows(IOException.class, () -> ProfileLock.forUse(home, "work"));
                probe("writer", 2);
            }
            assertThrows(IOException.class, () -> ProfileLock.forChange(home, "work"));
            try (var other = ProfileLock.forChange(home, "personal")) {
                other.checkExclusive();
            }
        } finally {
            child.destroyForcibly();
            assertTrue(child.waitFor(10, TimeUnit.SECONDS));
        }
        probe("writer", 0);
        assertEquals(original, TokenFile.unixAttributes(file).get("fileKey"));
    }

    @Test
    void keepsGuardAcrossRecreationAndPreservesWriterExclusion() throws Exception {
        try (var change = ProfileLock.forChange(home, "work")) {
            change.checkExclusive();
            var original = TokenFile.unixAttributes(file).get("fileKey");
            var mode = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"));
            var profiles = Files.createDirectory(change.base().resolve("profiles"), mode);
            var dir = Files.createDirectory(profiles.resolve("work"), mode);
            Files.delete(dir);
            probe("reader", 2);
            Files.createDirectory(dir, mode);
            assertEquals(original, TokenFile.unixAttributes(file).get("fileKey"));
            var token = new TokenFile(dir.resolve("token.json"), "42");
            try (var writer = TokenLock.exclusiveWriter(token)) {
                writer.checkExclusive();
                assertThrows(IOException.class, () -> TokenLock.exclusiveWriter(token));
            }
            change.checkExclusive();
        }
        probe("reader", 0);
    }

    @Test
    void rejectReopenAndLostIdentity() throws Exception {
        try (var reader = ProfileLock.forUse(home, "work")) {
            assertThrows(IOException.class, () -> ProfileLock.forChange(home, "work"));
            probe("writer", 2);
            Files.move(file, file.resolveSibling("old"));
            Files.createFile(file, TokenFile.privateMode());
            assertThrows(IOException.class, reader::checkHeld);
        }
    }

    @Test
    void refusesUnsafeLocksAndDirectories() throws IOException {
        assertThrows(IOException.class, () -> ProfileLock.forChange(home, "../work"));
        assertFalse(Files.exists(home.resolve(".threads-mcp")));
        try (var change = ProfileLock.forChange(home, "work")) {
            change.checkExclusive();
        }
        Files.writeString(file, "bad");
        reject();
        Files.writeString(file, "");
        Path other = Files.createLink(file.resolveSibling("other"), file);
        reject();
        Files.delete(file);
        Files.createSymbolicLink(file, other);
        reject();
        Files.delete(file);
        Files.move(other, file);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r-----"));
        reject();
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        Files.setPosixFilePermissions(file.getParent(), PosixFilePermissions.fromString("rwxr-x---"));
        reject();
    }

    private void reject() {
        assertThrows(IOException.class, () -> ProfileLock.forUse(home, "work"));
        assertThrows(IOException.class, () -> ProfileLock.forChange(home, "work"));
    }

    private Process start(String action) throws IOException {
        return new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp",
                        System.getProperty("java.class.path"),
                        ProfileLockTest.class.getName(),
                        home.toString(),
                        action)
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
    }

    private void probe(String action, int expected) throws Exception {
        Process process = start(action);
        try {
            assertTrue(process.waitFor(10, TimeUnit.SECONDS));
            assertEquals(expected, process.exitValue());
        } finally {
            process.destroyForcibly();
        }
    }

    public static void main(String[] args) throws IOException {
        Path home = Path.of(args[0]);
        try (var lock =
                args[1].equals("writer") ? ProfileLock.forChange(home, "work") : ProfileLock.forUse(home, "work")) {
            lock.checkHeld();
            if (args[1].equals("hold")) {
                lock.read();
                System.out.write(1);
                System.out.flush();
                System.in.read();
            }
        } catch (IOException busy) {
            System.exit(2);
        }
    }
}
