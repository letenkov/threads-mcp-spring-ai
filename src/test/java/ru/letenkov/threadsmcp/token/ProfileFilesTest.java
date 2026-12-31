package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledOnOs({OS.LINUX, OS.MAC})
class ProfileFilesTest {
    private static final String VALID = "{\"userId\":\"42\"}";
    private Path home;
    private Path config;

    @BeforeEach
    void prepare(@TempDir Path temp) throws IOException {
        home = temp.toRealPath();
        Path directory = home;
        for (String part : new String[] {".threads-mcp", "profiles", "work"}) {
            directory = Files.createDirectory(
                    directory.resolve(part),
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        }
        config = Files.createFile(directory.resolve("config.json"), TokenFile.privateMode());
        Files.writeString(config, VALID);
    }

    @Test
    void sharesSettingsContractWithPython() throws IOException {
        var mapper = JsonMapper.builder().build();
        try (var input = getClass().getResourceAsStream("/fixtures/local-profiles.json")) {
            for (var item : mapper.readTree(input)) {
                String label = item.get("case").stringValue();
                Files.writeString(config, item.get("json").stringValue());
                if (!item.has("expected")) {
                    assertThrows(IOException.class, () -> ProfileFiles.read(home, "work"), label);
                    continue;
                }
                var profile = ProfileFiles.read(home, "work");
                var expected = item.get("expected");
                assertEquals(expected.get(0).stringValue(), profile.userId(), label);
                assertEquals(expected.get(1).stringValue(), profile.tokenMode(), label);
                assertEquals(expected.get(2).stringValue(), profile.application(), label);
                assertEquals(expected.get(3).booleanValue(), profile.writeEnabled(), label);
                assertEquals(expected.get(4).booleanValue(), profile.autoRefresh(), label);
                assertEquals(expected.get(5).booleanValue(), profile.trendingEnabled(), label);
                assertEquals("LocalProfile[redacted]", profile.toString());
            }
        }
    }

    @Test
    void limitsBytesAndRejectsMalformedUtf8() throws IOException {
        Files.writeString(config, VALID + " ".repeat(8192 - VALID.length()));
        assertEquals("42", ProfileFiles.read(home, "work").userId());
        Files.writeString(config, VALID + " ".repeat(8193 - VALID.length()));
        reject();
        Files.write(config, new byte[] {(byte) 0xff});
        reject();
        Files.writeString(config, "{\"fixture-marker\":");
        reject();
    }

    @Test
    void acceptsManualProfileNamedTarget() throws IOException {
        Files.writeString(config, "{\"userId\":\"42\",\"tokenMode\":\"manual\"}");
        Files.move(config.getParent(), config.getParent().resolveSibling("target"));
        assertEquals("manual", ProfileFiles.read(home, "target").tokenMode());
    }

    @Test
    void validatesNamesAndAbsoluteHomes() {
        assertTrue(LocalProfile.validName("a"));
        assertTrue(LocalProfile.validName("a" + "_".repeat(31)));
        assertFalse(LocalProfile.validName("a".repeat(33)));
        assertFalse(LocalProfile.validName("Work"));
        assertFalse(LocalProfile.validName("1work"));
        assertFalse(LocalProfile.validName("wörk"));
        assertThrows(IOException.class, () -> ProfileFiles.read(home, "../work"));
        assertThrows(IOException.class, () -> ProfileFiles.read(home.resolve("."), "work"));
        assertThrows(IOException.class, () -> ProfileFiles.read(Path.of("home"), "work"));
    }

    @ParameterizedTest
    @ValueSource(strings = {".threads-mcp", ".threads-mcp/profiles", ".threads-mcp/profiles/work"})
    void rejectsNonPrivateOrLinkedDirectory(String relative) throws IOException {
        Path directory = home.resolve(relative);
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwxr-x---"));
        reject();
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        Path moved = Files.move(directory, directory.resolveSibling("other"));
        Files.createSymbolicLink(directory, moved);
        reject();
    }

    @ParameterizedTest
    @ValueSource(strings = {"config.json", "token.json"})
    void rejectsUnsafeFiles(String name) throws IOException {
        Path file = config.resolveSibling(name);
        if (!file.equals(config)) {
            Files.createFile(file, TokenFile.privateMode());
            assertEquals("42", ProfileFiles.read(home, "work").userId());
        }
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r-----"));
        reject();
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        Path other = Files.createLink(file.resolveSibling("other"), file);
        reject();
        Files.delete(file);
        Files.createSymbolicLink(file, other);
        reject();
        Files.delete(file);
        Files.createDirectory(file);
        reject();
    }

    @Test
    void missingProfileDoesNotCreateStorageOrFallBack() throws IOException {
        assertThrows(IOException.class, () -> ProfileFiles.read(home, "missing"));
        assertFalse(Files.exists(config.getParent().resolveSibling("missing")));
        Files.delete(config);
        reject();
    }

    private void reject() {
        IOException failure = assertThrows(IOException.class, () -> ProfileFiles.read(home, "work"));
        assertEquals("Cannot read local profile", failure.getMessage());
        assertNull(failure.getCause());
    }
}
