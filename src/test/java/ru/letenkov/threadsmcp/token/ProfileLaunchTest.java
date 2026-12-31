package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledOnOs({OS.LINUX, OS.MAC})
class ProfileLaunchTest {
    private static final Map<String, String> GLOBAL =
            Map.of("THREADS_ACCESS_TOKEN", "global", "THREADS_WRITE_ENABLED", "true", "THREADS_USER_ID", "99");
    private Path home;
    private Path config;

    @BeforeEach
    void prepare(@TempDir Path temp) throws IOException {
        home = temp.toRealPath();
        config = home.resolve(".threads-mcp/profiles/default/config.json");
    }

    @Test
    void firstLaunchCreatesOnlyPrivateDraftAndDoesNotOverwrite() throws IOException {
        assertThrows(ProfileLaunch.Incomplete.class, () -> ProfileLaunch.open(home, "default", GLOBAL));
        assertEquals(LocalProfile.DRAFT, ProfileFiles.read(home, "default"));
        assertEquals(0600, (int) TokenFile.unixAttributes(config).get("mode") & 07777);
        assertFalse(Files.exists(config.resolveSibling("token.json")));
        var original = TokenFile.unixAttributes(config).get("fileKey");
        assertThrows(ProfileLaunch.Incomplete.class, () -> ProfileLaunch.open(home, "default", GLOBAL));
        assertEquals(original, TokenFile.unixAttributes(config).get("fileKey"));
        Files.writeString(config, "invalid");
        assertThrows(IOException.class, () -> ProfileLaunch.open(home, "default", GLOBAL));
        assertEquals("invalid", Files.readString(config));
    }

    @Test
    void fillOnceAndRequireDedicatedCredential() throws IOException {
        assertThrows(ProfileLaunch.Incomplete.class, () -> ProfileLaunch.open(home, "default", GLOBAL));
        try (var lock = ProfileLock.forChange(home, "default")) {
            var editor = new ProfileEditor(lock);
            editor.update("{\"userId\":\"42\"}".getBytes(UTF_8));
            assertThrows(IOException.class, () -> editor.update("{\"userId\":\"43\"}".getBytes(UTF_8)));
        }
        assertThrows(IOException.class, () -> ProfileLaunch.open(home, "default", GLOBAL));
        var env = Map.of("THREADS_PROFILE_DEFAULT_ACCESS_TOKEN", "first", "THREADS_WRITE_ENABLED", "true");
        try (var launch = ProfileLaunch.open(home, "default", env)) {
            assertEquals("42", launch.settings().get("THREADS_USER_ID"));
            assertEquals("first", launch.settings().get("THREADS_ACCESS_TOKEN"));
            assertEquals("false", launch.settings().get("THREADS_WRITE_ENABLED"));
            assertThrows(IOException.class, () -> ProfileLock.forChange(home, "default"));
        }
        assertFalse(Files.readString(config).contains("first"));
    }

    @Test
    void explicitManagedSelectionNeverCreatesOrUsesDefault() throws IOException {
        assertThrows(IOException.class, () -> ProfileLaunch.open(home, "work", GLOBAL));
        assertFalse(Files.exists(config));
        try (var lock = ProfileLock.forChange(home, "work")) {
            new ProfileEditor(lock).create(LocalProfile.parse("{\"userId\":\"77\"}".getBytes(UTF_8)));
        }
        assertThrows(
                IOException.class,
                () -> ProfileLaunch.open(home, "work", Map.of("THREADS_PROFILE_DEFAULT_LONG_TOKEN", "wrong")));
        try (var launch = ProfileLaunch.open(home, "work", Map.of("THREADS_PROFILE_WORK_LONG_TOKEN", "second"))) {
            assertEquals("second", launch.settings().get("THREADS_ACCESS_TOKEN"));
            assertTrue(launch.settings()
                    .get("THREADS_TOKEN_STORAGE_PATH")
                    .toString()
                    .endsWith("/work/token.json"));
        }
        Files.createFile(config.getParent().resolveSibling("work").resolve("token.json"), TokenFile.privateMode());
        try (var launch = ProfileLaunch.open(home, "work", GLOBAL)) {
            assertFalse(launch.settings().containsKey("THREADS_ACCESS_TOKEN"));
        }
    }
}
