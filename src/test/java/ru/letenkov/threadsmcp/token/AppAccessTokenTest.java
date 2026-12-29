package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

@EnabledOnOs({OS.LINUX, OS.MAC})
class AppAccessTokenTest {
    private static final AppAccessToken.Access ALLOWED = new AppAccessToken.Access(true, true, true);
    private static final String MARKER = "synthetic-app-marker";
    private Path file;

    @BeforeEach
    void setup(@TempDir Path temp) throws IOException {
        var dir = Files.createDirectory(temp.toRealPath().resolve("private"));
        mode(dir, "rwx------");
        file = Files.writeString(dir.resolve("synthetic-secret-path"), MARKER);
        mode(file, "rw-------");
    }

    @Test
    void requiresEveryGateBeforeInspectingPaths() {
        var path = mock(Path.class);
        for (var access : new AppAccessToken.Access[] {
            new AppAccessToken.Access(false, true, true),
            new AppAccessToken.Access(true, false, true),
            new AppAccessToken.Access(true, true, false)
        }) {
            assertTrue(AppAccessToken.load(access, path, path).isEmpty());
        }
        verifyNoInteractions(path);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\n", "\r\n"})
    void snapshotsOnceAndAcceptsOnlyOneOptionalTerminator(String end) throws IOException {
        Files.writeString(file, MARKER + end);
        var token = AppAccessToken.load(ALLOWED, file, file.resolveSibling("missing"))
                .orElseThrow();
        Files.writeString(file, "rotated");
        assertTrue(token.authorizationHeader().equals("Bearer " + MARKER));
        assertEquals("AppAccessToken[redacted]", token.toString());
        assertFalse(java.io.Serializable.class.isInstance(token));
        assertTrue(AppAccessToken.load(ALLOWED, file, null)
                .orElseThrow()
                .authorizationHeader()
                .equals("Bearer rotated"));
    }

    @Test
    void countsTerminatorInFileLimitAndKeepsUserStoreStrict() throws IOException {
        Files.writeString(file, "x".repeat(8191) + "\n");
        mode(file, "r--------");
        assertTrue(AppAccessToken.load(ALLOWED, file, null).isPresent());
        assertThrows(IOException.class, () -> new TokenFile(file, "42").read());
        mode(file, "rw-------");
        Files.writeString(file, "x".repeat(8192) + "\n");
        reject(file);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\n", "\r\n", "x\r", "x\ny", "x\n\n", " x", "x ", "x\ty", "x\0", "é", "x\177"})
    void rejectsMalformedInput(String text) throws IOException {
        Files.writeString(file, text);
        reject(file);
    }

    @Test
    void rejectsAliasesAndUnsafeLocations() throws IOException {
        reject(null);
        reject(file.getFileName());
        reject(file.getParent());
        reject(file.resolveSibling("missing"));
        reject(file.resolveSibling("../private/synthetic-secret-path"));
        assertTrue(AppAccessToken.load(ALLOWED, file, file).isEmpty());
        Path link = Files.createSymbolicLink(file.resolveSibling("alias"), file);
        reject(link);
        assertTrue(AppAccessToken.load(ALLOWED, file, link).isEmpty());
        Path parent = file.getParent();
        reject(Files.createSymbolicLink(parent.resolveSibling("alias"), parent).resolve(file.getFileName()));
        mode(file, "rw-r-----");
        reject(file);
        mode(file, "rw-------");
        mode(parent, "rwxr-x---");
        reject(file);
        mode(parent, "rwx------");
        Files.createLink(file.resolveSibling("hard"), file);
        reject(file);
    }

    @Test
    void rejectsSameSizeSubstituteEvenWhenOriginalNameIsRestored() throws IOException {
        var expected = TokenFile.unixAttributes(file);
        Path backup = Files.move(file, file.resolveSibling("original"));
        Files.writeString(file, "z".repeat(MARKER.length()));
        mode(file, "rw-------");
        try (var opened = AppTokenDescriptor.open(file, TokenFile.unixAttributes(file.getParent()))) {
            Files.move(file, file.resolveSibling("replacement"));
            Files.move(backup, file);
            byte[] result = new byte[128];
            assertThrows(IOException.class, () -> opened.readVerified(expected, result));
            assertTrue(Arrays.equals(result, new byte[result.length]));
        }
    }

    @Test
    void rejectsPermissionChangeOnOpenDescriptor() throws IOException {
        var expected = TokenFile.unixAttributes(file);
        try (var opened = AppTokenDescriptor.open(file, TokenFile.unixAttributes(file.getParent()))) {
            mode(file, "rw-r-----");
            byte[] result = new byte[128];
            assertThrows(IOException.class, () -> opened.readVerified(expected, result));
            assertTrue(Arrays.equals(result, new byte[result.length]));
        }
    }

    @Test
    void rejectsReplacedParentBeforeChildOpen() throws IOException {
        Path parent = file.getParent();
        var expected = TokenFile.unixAttributes(parent);
        Files.move(parent, parent.resolveSibling("original"));
        mode(Files.createDirectory(parent), "rwx------");
        mode(Files.writeString(file, MARKER), "rw-------");
        assertThrows(IOException.class, () -> AppTokenDescriptor.open(file, expected));
    }

    @Test
    void descriptorWalkRejectsLinksEvenWhenTargetMatches() throws IOException {
        Path parent = file.getParent();
        var expected = TokenFile.unixAttributes(parent);
        Path alias = Files.createSymbolicLink(parent.resolveSibling("alias"), parent);
        assertThrows(IOException.class, () -> AppTokenDescriptor.open(alias.resolve(file.getFileName()), expected));
        Path link = Files.createSymbolicLink(file.resolveSibling("link"), file);
        var current = TokenFile.unixAttributes(parent);
        assertThrows(IOException.class, () -> AppTokenDescriptor.open(link, current));
    }

    @Test
    void logsOnlyOneFixedReason() throws IOException {
        var logger = (Logger) LoggerFactory.getLogger(AppAccessToken.class);
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        try {
            Files.writeString(file, MARKER + "\nsecond");
            reject(file);
            assertEquals(1, events.list.size());
            var event = events.list.getFirst();
            assertTrue(event.getFormattedMessage().equals("Trending Topics unavailable: invalid app credential file"));
            assertNull(event.getThrowableProxy());
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
    }

    private static void reject(Path path) {
        assertTrue(AppAccessToken.load(ALLOWED, path, null).isEmpty());
    }

    private static void mode(Path path, String value) throws IOException {
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(value));
    }
}
