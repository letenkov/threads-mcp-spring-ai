package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ManagedFixture;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@EnabledOnOs({OS.LINUX, OS.MAC})
@Timeout(20)
class DesktopImportTest {
    private static final String OWNER = "threads.user-id=42\n";
    private static final String INPUT = OWNER + "threads.access-token=synthetic-store-token\n";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final RenewalSnapshot.Policy POLICY = new RenewalSnapshot.Policy(7, Duration.ofHours(6));
    private Path config;
    private Path file;
    private MockRestServiceServer mock;
    private ThreadsApiClient client;

    @BeforeEach void setup(@TempDir Path temp) throws IOException {
        var dir = Files.createDirectory(temp.toRealPath().resolve(".threads-mcp"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        file = dir.resolve("token.json");
        config = Files.createFile(dir.resolve("config.properties"), TokenFile.privateMode());
        Files.writeString(config, INPUT);
        var builder = RestClient.builder();
        mock = MockRestServiceServer.bindTo(builder).build();
        client = ManagedFixture.sharedClient("42", CLOCK, () -> fail("No fallback"), builder.build());
    }

    private void run() throws IOException {
        DesktopImport.initialize(file, "42", POLICY, CLOCK, client);
    }

    private void expect(String owner) {
        mock.expect(requestTo("https://graph.threads.net/v1.0/me?fields=id"))
                .andExpect(header("Authorization", "Bearer synthetic-store-token"))
                .andRespond(withSuccess("{\"id\":\"" + owner + "\"}", MediaType.APPLICATION_JSON));
    }

    @Test void firstStartAndRestart() throws Exception {
        expect("42");
        run();
        var original = Files.readAllBytes(file);
        assertEquals(OWNER, Files.readString(config));
        for (var path : new Path[]{file, config, file.resolveSibling("token.json.lock"),
                file.resolveSibling("token.json.maintenance.lock")}) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(path)));
        }
        run();
        assertArrayEquals(original, Files.readAllBytes(file));
        try (var session = RenewalCoordinator.open(file, "42", POLICY, CLOCK)) {
            var state = session.snapshot();
            assertEquals(CLOCK.instant(), state.importedAt());
            assertEquals(1, state.generation());
            assertNull(state.token().expiresAt());
            assertEquals("synthetic-store-token", state.token().accessToken());
        }
        mock.verify();
    }

    @Test void wrongOwnerPreservesInputAndAllowsRetry() throws Exception {
        expect("43");
        var failure = assertThrows(Failure.class, this::run);
        assertFalse(failure.toString().contains("synthetic-store-token"));
        assertEquals(INPUT, Files.readString(config));
        assertFalse(Files.exists(file));
        mock.verify();
        mock.reset();
        expect("42");
        run();
        mock.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"token.json", "token.json.lock", "token.json.maintenance.lock"})
    void existingStateCannotBeProvisioned(String entry) throws Exception {
        var existing = Files.createFile(file.resolveSibling(entry), TokenFile.privateMode());
        Files.writeString(existing, "unchanged");
        assertThrows(IOException.class, this::run);
        assertEquals("unchanged", Files.readString(existing));
        assertEquals(INPUT, Files.readString(config));
    }

    @ParameterizedTest
    @ValueSource(strings = {"threads.user-id=42", "threads.access-token=other", "spring.test=1"})
    void cannotInjectSettings(String extra) throws Exception {
        Files.writeString(config, INPUT + extra);
        assertThrows(IOException.class, this::run);
        assertFalse(Files.exists(file));
    }

    @Test void rejectsUnsafeFiles() throws Exception {
        Files.setPosixFilePermissions(config, PosixFilePermissions.fromString("rw-r--r--"));
        assertThrows(IOException.class, this::run);
        Files.setPosixFilePermissions(config, PosixFilePermissions.fromString("rw-------"));
        Files.createSymbolicLink(config, Files.move(config, config.resolveSibling("original")));
        assertThrows(IOException.class, this::run);
        assertFalse(Files.exists(file));
    }

    @Test void noOverwriteIfConfigurationChangesDuringVerification() throws Exception {
        mock.expect(anything()).andRespond(request -> {
            Files.writeString(config, OWNER);
            return withSuccess("{\"id\":\"42\"}", MediaType.APPLICATION_JSON).createResponse(request);
        });
        assertThrows(IOException.class, this::run);
        assertFalse(Files.exists(file));
        assertEquals(OWNER, Files.readString(config));
        mock.verify();
    }

    @Test void onlyOneImporter() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        mock.expect(anything()).andRespond(request -> {
            started.countDown();
            try {
                assertTrue(release.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException interrupted) {
                throw new IOException(interrupted);
            }
            return withSuccess("{\"id\":\"42\"}", MediaType.APPLICATION_JSON).createResponse(request);
        });
        try (var pool = Executors.newSingleThreadExecutor()) {
            var first = pool.submit(() -> { run(); return true; });
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS));
                assertThrows(IOException.class, this::run);
            } finally {
                release.countDown();
            }
            assertTrue(first.get());
        }
        assertEquals(OWNER, Files.readString(config));
        mock.verify();
    }
}
