package ru.letenkov.threadsmcp.token;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledOnOs({OS.LINUX, OS.MAC})
class ProfileCommandTest {
    private static final String CREATE = "{\"userId\":\"912345\",\"application\":\"shared_app\"}\n";
    private Path home;
    private Path dir;
    private Path config;

    @BeforeEach
    void prepare(@TempDir Path temp) throws IOException {
        home = temp.toRealPath();
        dir = home.resolve(".threads-mcp/profiles/work");
        config = dir.resolve("config.json");
        command(0, CREATE, "profile", "create", "work");
    }

    private String command(int expected, String data, String... args) {
        var result = new ByteArrayOutputStream();
        var input = new ByteArrayInputStream(data.getBytes(UTF_8));
        assertEquals(expected, ProfileCommand.run(args, home, input, new PrintStream(result)));
        String text = result.toString(UTF_8);
        assertFalse(text.contains("912345"));
        assertFalse(text.contains("shared_app"));
        assertFalse(text.contains("fixture-secret"));
        return text;
    }

    @Test
    void createsAndPatchesWithoutOverwriting() throws IOException {
        command(1, "{\"userId\":\"77\"}\n", "profile", "create", "work");
        command(0, CREATE, "profile", "create", "another");
        assertEquals("another\nwork\n", command(0, "", "profile", "list"));
        var old = TokenFile.unixAttributes(config).get("fileKey");
        command(0, "{\"trendingEnabled\":true}\n", "profile", "update", "work");
        var profile = ProfileFiles.read(home, "work");
        assertEquals("912345", profile.userId());
        assertEquals("shared_app", profile.application());
        assertTrue(profile.trendingEnabled());
        assertFalse(profile.writeEnabled());
        assertFalse(profile.autoRefresh());
        assertFalse(old.equals(TokenFile.unixAttributes(config).get("fileKey")));
        assertFalse(Files.exists(dir.resolve("token.json")));
    }

    @Test
    void refusesOwnerModeSecretsAndBadArguments() throws IOException {
        var original = Files.readString(config);
        Files.createFile(dir.resolve("token.json"), TokenFile.privateMode());
        for (String patch : new String[] {
            "{\"tokenMode\":\"manual\"}",
            "{\"userId\":\"7\"}",
            "{\"token\":\"fixture-secret\"}",
            "{\"writeEnabled\":true,\"writeEnabled\":false}",
            "{\"writeEnabled\":1}",
            "{}",
            " ".repeat(8193)
        }) {
            command(1, patch + "\n", "profile", "update", "work");
        }
        command(1, "", "profile", "delete", "work", "work");
        command(1, "", "profile", "unknown", "work");
        command(1, CREATE, "profile", "create", "../work");
        assertEquals(original, Files.readString(config));
    }

    @Test
    void interruptedUpdateKeepsSettingsAndCleansTemp() throws IOException {
        var original = Files.readString(config);
        try (var lock = ProfileLock.forChange(home, "work")) {
            var editor = new ProfileEditor(lock);
            try {
                Thread.currentThread().interrupt();
                assertThrows(IOException.class, () -> editor.update("{\"writeEnabled\":true}".getBytes(UTF_8)));
            } finally {
                Thread.interrupted();
            }
            assertEquals(1, editor.inventory().size());
        }
        assertEquals(original, Files.readString(config));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "work", "\n", "Work\n", "work \n", "no\n"})
    void cancellationPreservesProfile(String response) throws IOException {
        var original = Files.readString(config);
        assertTrue(command(0, response, "profile", "delete", "work").contains("Cancelled"));
        assertEquals(original, Files.readString(config));
    }

    @Test
    void activeAndUnexpectedEntriesBlockDeletion() throws IOException {
        try (var reader = ProfileLock.forUse(home, "work")) {
            reader.checkHeld();
            command(1, "work\n", "profile", "delete", "work");
            command(1, CREATE, "profile", "update", "work");
        }
        var unknown = Files.createFile(dir.resolve("fixture-secret"));
        command(1, "work\n", "profile", "delete", "work");
        Files.delete(unknown);
        var link = Files.createSymbolicLink(dir.resolve("token.json.lock"), config);
        command(1, "work\n", "profile", "delete", "work");
        Files.delete(link);
        try (var lock = ProfileLock.forChange(home, "work")) {
            var editor = new ProfileEditor(lock);
            var before = editor.inventory();
            Files.createFile(dir.resolve("token.json"), TokenFile.privateMode());
            assertThrows(IOException.class, () -> editor.delete(before));
        }
        assertTrue(Files.exists(config));
    }

    @Test
    void deletesOnlyConfirmedFiles() throws IOException {
        var app = Files.writeString(home.resolve("shared_app"), "fixture-secret");
        var token = Files.createFile(dir.resolve("token.json"), TokenFile.privateMode());
        Files.writeString(token, "fixture-secret");
        Files.createFile(dir.resolve("token.json.lock"), TokenFile.privateMode());
        Files.createFile(dir.resolve("token.json.maintenance.lock"), TokenFile.privateMode());
        String result = command(0, "work\n", "profile", "delete", "work");
        assertTrue(result.contains("token.json\n"));
        assertTrue(result.contains("config.json\n"));
        assertTrue(Files.exists(app));
        assertFalse(Files.exists(dir));
        assertTrue(Files.exists(home.resolve(".threads-mcp/profile-locks/work.lock")));
        assertEquals("", command(0, "", "profile", "list"));
    }
}
