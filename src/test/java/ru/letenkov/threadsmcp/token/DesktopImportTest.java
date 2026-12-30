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
import ru.letenkov.threadsmcp.client.ImageConnectionCheck.ImageConnection;
import ru.letenkov.threadsmcp.client.ImageDiagnostic;
import ru.letenkov.threadsmcp.client.ImagePublication.Stage;
import ru.letenkov.threadsmcp.client.ManagedFixture;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static ru.letenkov.threadsmcp.token.DesktopImport.Operation.POST;
import static ru.letenkov.threadsmcp.token.DesktopImport.Operation.REPLY;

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

    @BeforeEach
    void setup(@TempDir Path temp) throws IOException {
        var dir = Files.createDirectory(
                temp.toRealPath().resolve(".threads-mcp"),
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

    private void expectScopes() {
        mock.expect(requestTo("https://graph.threads.net/debug_token?input_token=synthetic-store-token"))
                .andExpect(header("Authorization", "Bearer synthetic-store-token"))
                .andRespond(withSuccess(
                        """
                        {"data":{"is_valid":true,"user_id":"42","expires_at":1900000000,"scopes":["threads_basic"]}}
                        """,
                        MediaType.APPLICATION_JSON));
    }

    private void expect(String owner) {
        mock.expect(requestTo("https://graph.threads.net/v1.0/me?fields=id"))
                .andExpect(header("Authorization", "Bearer synthetic-store-token"))
                .andRespond(withSuccess("{\"id\":\"" + owner + "\"}", MediaType.APPLICATION_JSON));
        if (owner.equals("42")) {
            expectScopes();
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "threads.trending-enabled=true",
                "threads.trending-enabled=false",
                "threads.publish-enabled=true",
                "threads.publish-enabled=false",
                "threads.reply-enabled=false",
                "threads.publish-enabled=true\nthreads.reply-enabled=true"
            })
    void preservesExplicitPermissions(String flags) throws Exception {
        Files.writeString(config, INPUT + flags + "\n");
        expect("42");
        run();
        assertEquals(OWNER + flags + "\n", Files.readString(config));
        run();
        mock.verify();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "threads.reply-enabled=true",
                "threads.publish-enabled=false\nthreads.reply-enabled=true",
                "threads.publish-enabled=true\nthreads.publish-enabled=true",
                "threads.reply-enabled=false\nthreads.reply-enabled=true",
                "threads.publish-enabled=True",
                "threads.publish-enabled=1",
                "threads.reply-enabled=on",
                "threads.reply-enabled=false ",
                "threads.publish-enabled=",
                "threads.trending-enabled=on",
                "threads.trending-enabled=false\nthreads.trending-enabled=true",
                "threads.write-enabled=true"
            })
    void invalidPermissionsFailBeforeVerification(String flags) throws Exception {
        var input = INPUT + flags + "\n";
        Files.writeString(config, input);
        assertThrows(IOException.class, this::run);
        assertEquals(input, Files.readString(config));
        assertFalse(Files.exists(file));
        mock.verify();
    }

    @Test
    void disablingTrendingRevokesOnlyTrendingUntilRestart() throws Exception {
        var enabled = OWNER + "threads.publish-enabled=true\nthreads.trending-enabled=true\n";
        Files.writeString(config, enabled);
        var permissions = DesktopImport.permissions(config.getParent(), "42");
        assertTrue(permissions.allowsTrending());
        Files.writeString(config, OWNER + "threads.publish-enabled=true\n");
        assertFalse(permissions.allowsTrending());
        assertTrue(permissions.allows(POST));
        Files.writeString(config, enabled);
        assertFalse(permissions.allowsTrending());
    }

    @Test
    void revocationWhileWaitingRequiresRestartToReenable() throws Exception {
        var postOnly = OWNER + "threads.publish-enabled=true\n";
        var both = postOnly + "threads.reply-enabled=true\n";
        Files.writeString(config, both);
        var permissions = DesktopImport.permissions(config.getParent(), "42");
        var waiting = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var allowed = executor.submit(() -> {
                assertTrue(permissions.allows(REPLY));
                waiting.countDown();
                assertTrue(resume.await(5, TimeUnit.SECONDS));
                return permissions.allows(REPLY);
            });
            assertTrue(waiting.await(5, TimeUnit.SECONDS));
            Files.writeString(config, postOnly);
            resume.countDown();
            assertFalse(allowed.get());
        }
        assertTrue(permissions.allows(POST));
        Files.writeString(config, both);
        assertFalse(permissions.allows(REPLY));
        assertTrue(DesktopImport.permissions(config.getParent(), "42").allows(REPLY));
    }

    @ParameterizedTest
    @ValueSource(strings = {"owner", "token", "mode", "directory", "missing", "malformed", "link"})
    void unsafeChangesDisableBothOperations(String change) throws Exception {
        String flags = "threads.publish-enabled=true\nthreads.reply-enabled=true\n";
        Files.writeString(config, OWNER + flags);
        var permissions = DesktopImport.permissions(config.getParent(), "42");
        switch (change) {
            case "owner" -> Files.writeString(config, "threads.user-id=43\n" + flags);
            case "token" -> Files.writeString(config, INPUT + flags);
            case "mode" -> Files.setPosixFilePermissions(config, PosixFilePermissions.fromString("rw-r--r--"));
            case "directory" -> Files.setPosixFilePermissions(
                    config.getParent(), PosixFilePermissions.fromString("rwxr-xr-x"));
            case "missing" -> Files.delete(config);
            case "malformed" -> Files.writeString(config, OWNER + flags + flags);
            case "link" -> Files.createSymbolicLink(config, Files.move(config, config.resolveSibling("original")));
        }
        assertFalse(permissions.allows(POST));
        assertFalse(permissions.allows(REPLY));
    }

    @Test
    void failedInspectionStillImportsAnOwnerVerifiedReader() throws Exception {
        mock.expect(requestTo("https://graph.threads.net/v1.0/me?fields=id"))
                .andRespond(withSuccess(
                        """
                        {"id":"42"}
                        """,
                        MediaType.APPLICATION_JSON));
        mock.expect(requestTo("https://graph.threads.net/debug_token?input_token=synthetic-store-token"))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withServerError());
        run();
        assertNull(new RenewalReader(file, "42", POLICY).load().token().scopes());
        assertEquals(OWNER, Files.readString(config));
        mock.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"CHECK", "deny", "eof", "revoked", "bad", "offline", "mismatch"})
    void ownerImageDiagnostic(String scenario) throws Exception {
        Files.writeString(config, INPUT + "threads.publish-enabled=true\n");
        mock.expect(requestTo("https://graph.threads.net/v1.0/me?fields=id"))
                .andRespond(withSuccess("{\"id\":\"42\"}", MediaType.APPLICATION_JSON));
        mock.expect(requestTo("https://graph.threads.net/debug_token?input_token=synthetic-store-token"))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withServerError());
        run();
        mock.verify();
        var dir = config.getParent();
        var images = Files.createFile(dir.resolve("images.properties"), TokenFile.privateMode());
        Files.writeString(
                images,
                "images.enabled=true\nimages.directory=" + dir.getParent().resolve("Missing")
                        + "\nimages.mode=live\nfacebook.page-id=73"
                        + "\nfacebook.page-access-token=private-fixture-token-123\n");
        if (scenario.equals("bad")) {
            Files.writeString(images, "invalid");
        }
        var before = Files.readAllBytes(file);
        var bytes = new java.io.ByteArrayOutputStream();
        var consent = new java.util.concurrent.atomic.AtomicBoolean();
        int exit = ImageConnectionCommand.check(
                dir,
                () -> {
                    assertNotEquals("bad", scenario);
                    assertTrue(bytes.toString().contains("Threads ID 42 and Facebook Page ID 73"));
                    if (scenario.equals("revoked")) {
                        assertDoesNotThrow(() -> {
                            Files.writeString(config, OWNER);
                        });
                    }
                    if (scenario.equals("eof")) {
                        return null;
                    }
                    if (scenario.equals("deny")) {
                        return "no";
                    }
                    consent.set(true);
                    return "CHECK";
                },
                new java.io.PrintStream(bytes),
                (settings, guard) -> {
                    assertTrue(consent.get());
                    assertNotEquals("revoked", scenario);
                    guard.run();
                    if (scenario.equals("offline")) {
                        throw new IllegalStateException("raw-secret");
                    }
                    if (scenario.equals("mismatch")) {
                        return new ImageConnection(
                                "IDENTITY_CHECK_FAILED",
                                Stage.FACEBOOK_PAGE,
                                true,
                                false,
                                new ImageDiagnostic(ImageDiagnostic.Reason.IDENTITY_MISMATCH, 200, null));
                    }
                    return new ImageConnection("IDENTITIES_VERIFIED", Stage.COMPLETE, true, true, null);
                });
        int expected =
                switch (scenario) {
                    case "CHECK" -> 0;
                    case "deny", "eof" -> 1;
                    case "bad" -> 2;
                    default -> 3;
                };
        assertEquals(expected, exit);
        if (scenario.equals("mismatch")) {
            assertTrue(bytes.toString()
                    .contains("IDENTITY_CHECK_FAILED stage=FACEBOOK_PAGE threadsVerified=true pageVerified=false"));
            assertTrue(bytes.toString().contains("reason=IDENTITY_MISMATCH"));
        }
        assertTrue(bytes.toString().contains(exit == 0 ? "IDENTITIES_VERIFIED stage=COMPLETE" : "stage="));
        assertFalse(bytes.toString().contains("token") || bytes.toString().contains("raw-secret"));
        assertArrayEquals(before, Files.readAllBytes(file));
        assertFalse(Files.exists(dir.resolve("image-publication.json")));
    }

    @Test
    void firstStartAndRestart() throws Exception {
        expect("42");
        run();
        var original = Files.readAllBytes(file);
        assertEquals(OWNER, Files.readString(config));
        for (var path : new Path[] {
            file, config, file.resolveSibling("token.json.lock"), file.resolveSibling("token.json.maintenance.lock")
        }) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(path)));
        }
        run();
        assertArrayEquals(original, Files.readAllBytes(file));
        try (var session = RenewalCoordinator.open(file, "42", POLICY, CLOCK)) {
            var state = session.snapshot();
            assertEquals(CLOCK.instant(), state.importedAt());
            assertEquals(1, state.generation());
            assertNull(state.token().expiresAt());
            assertEquals(java.util.Set.of("threads_basic"), state.token().scopes());
            assertEquals("synthetic-store-token", state.token().accessToken());
        }
        mock.verify();
    }

    @Test
    void wrongOwnerPreservesInputAndAllowsRetry() throws Exception {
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

    @Test
    void rejectsUnsafeFiles() throws Exception {
        Files.setPosixFilePermissions(config, PosixFilePermissions.fromString("rw-r--r--"));
        assertThrows(IOException.class, this::run);
        Files.setPosixFilePermissions(config, PosixFilePermissions.fromString("rw-------"));
        Files.createSymbolicLink(config, Files.move(config, config.resolveSibling("original")));
        assertThrows(IOException.class, this::run);
        assertFalse(Files.exists(file));
    }

    @Test
    void noOverwriteIfConfigurationChangesDuringVerification() throws Exception {
        mock.expect(anything()).andRespond(request -> {
            Files.writeString(config, OWNER);
            return withSuccess("{\"id\":\"42\"}", MediaType.APPLICATION_JSON).createResponse(request);
        });
        expectScopes();
        assertThrows(IOException.class, this::run);
        assertFalse(Files.exists(file));
        assertEquals(OWNER, Files.readString(config));
        mock.verify();
    }

    @Test
    void onlyOneImporter() throws Exception {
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
        expectScopes();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var first = pool.submit(() -> {
                run();
                return true;
            });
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
