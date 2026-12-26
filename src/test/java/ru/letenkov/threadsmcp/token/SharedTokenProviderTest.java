package ru.letenkov.threadsmcp.token;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ManagedFixture;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.token.RenewalCoordinatorTest.Child;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.test.web.client.ExpectedCount.manyTimes;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.NOT_AUTHORIZED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PERMISSION_DENIED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_ERROR;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.BLOCKED;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.PENDING;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.READY;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.REAUTHORIZE;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.RETRY_AT;

@EnabledOnOs({OS.LINUX, OS.MAC})
@Timeout(30)
class SharedTokenProviderTest {
    private static final String OLD = "synthetic-store-token";
    private static final String NEXT = "synthetic-next";
    private static final Instant NOW = Instant.parse("2026-02-26T00:00:00Z");
    private static final RenewalSnapshot.Policy POLICY = new RenewalSnapshot.Policy(7, Duration.ofHours(6));
    private static final String ME = "https://graph.threads.net/v1.0/me?fields=id";
    private static final ResponseCreator OWNER = withSuccess("{\"id\":\"42\"}", MediaType.APPLICATION_JSON);
    private static final ResponseCreator REVOKED = withStatus(HttpStatus.BAD_REQUEST)
            .body("{\"error\":{\"code\":190}}")
            .contentType(MediaType.APPLICATION_JSON);

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer mock =
            MockRestServiceServer.bindTo(builder).build();
    private Instant now = NOW;
    private final Clock clock = new Clock() {
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        public Instant instant() {
            return now;
        }
    };
    private Path file;
    private RenewalCoordinator session;
    private ManagedTokenProvider.Shared tokens;
    private ThreadsApiClient client;

    @BeforeEach
    void setup(@TempDir Path temp) throws IOException {
        var dir = Files.createDirectory(
                temp.toRealPath().resolve("private"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        file = Files.createFile(dir.resolve("token.json"), TokenFile.privateMode());
        Files.createFile(dir.resolve("token.json.lock"), TokenFile.privateMode());
        Files.createFile(dir.resolve("token.json.maintenance.lock"), TokenFile.privateMode());
        try (var in = getClass().getResourceAsStream("/fixtures/store-v2.json")) {
            Files.write(file, in.readAllBytes());
        }
        session = RenewalCoordinator.open(file, "42", POLICY, clock);
        tokens = session.tokens();
        client = ManagedFixture.sharedClient("42", clock, tokens, builder.build());
    }

    @AfterEach
    void close() throws IOException {
        if (session != null) {
            session.close();
        }
        mock.verify();
    }

    private void verifyOwner(String value, ResponseCreator response) {
        mock.expect(requestTo(ME))
                .andExpect(header("Authorization", "Bearer " + value))
                .andRespond(response);
    }

    private void profile(String value, ResponseCreator response) {
        mock.expect(queryParam("fields", "id,username,name,threads_biography,threads_profile_picture_url"))
                .andExpect(header("Authorization", "Bearer " + value))
                .andRespond(response);
    }

    private void rotate(String value) throws IOException {
        session.update(s -> new RenewalSnapshot(s.token(), s.generation(), POLICY, PENDING, null, 0));
        session.update(s -> new RenewalSnapshot(
                new TokenState(
                        value,
                        TokenState.Kind.LONG,
                        NOW,
                        NOW.plus(Duration.ofDays(60)),
                        NOW,
                        s.token().scopes()),
                s.generation() + 1,
                POLICY,
                READY,
                null,
                0));
    }

    private void denied() {
        var failure = assertThrows(Failure.class, client::profile);
        assertEquals(NOT_AUTHORIZED, failure.problem.code());
        assertNull(failure.getCause());
        assertFalse(failure.toString().contains(OLD));
    }

    @Test
    void concurrentRequestsShareOwnerCheckAndSnapshot() throws Exception {
        var checking = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        verifyOwner(OLD, request -> {
            checking.countDown();
            waitFor(release);
            return OWNER.createResponse(request);
        });
        tokens.start(client);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<TokenState>> results = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                results.add(pool.submit(tokens::current));
            }
            try {
                waitFor(checking);
            } finally {
                release.countDown();
            }
            var expected = tokens.current();
            for (var result : results) {
                assertSame(expected, result.get(5, TimeUnit.SECONDS));
            }
            session.update(s -> new RenewalSnapshot(s.token(), 1, POLICY, PENDING, null, 0));
            assertSame(expected, tokens.current());
        }
    }

    private static void waitFor(CountDownLatch latch) throws IOException {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IOException("Fixture timeout");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        }
    }

    @Test
    void replacementDuringOwnerCheckCannotPublishOldToken() {
        verifyOwner(OLD, request -> {
            rotate(NEXT);
            return OWNER.createResponse(request);
        });
        verifyOwner(NEXT, OWNER);
        profile(NEXT, withSuccess("{\"id\":\"42\",\"username\":\"after\"}", MediaType.APPLICATION_JSON));
        tokens.start(client);
        assertEquals("after", client.profile().username());
    }

    @ParameterizedTest
    @ValueSource(strings = {"expired", "revoked", "closed"})
    void successfulOwnerCheckCannotOverrideLaterInvalidation(String reason) {
        verifyOwner(OLD, request -> {
            switch (reason) {
                case "expired" -> now = NOW.plus(Duration.ofDays(10));
                case "revoked" -> session.update(s -> new RenewalSnapshot(s.token(), 1, POLICY, REAUTHORIZE, null, 0));
                case "closed" -> session.close();
                default -> fail();
            }
            return OWNER.createResponse(request);
        });
        tokens.start(client);
        denied();
    }

    @Test
    void renewalDecisionsDoNotInvalidateUsableToken() throws IOException {
        verifyOwner(OLD, OWNER);
        tokens.start(client);
        var original = tokens.current();
        session.update(s -> new RenewalSnapshot(s.token(), 1, POLICY, PENDING, null, 0));
        session.update(s -> new RenewalSnapshot(s.token(), 1, POLICY, RETRY_AT, NOW.plusSeconds(60), 1));
        assertSame(original, tokens.current());
        session.update(s -> new RenewalSnapshot(s.token(), 1, POLICY, PENDING, null, 1));
        session.update(s -> new RenewalSnapshot(s.token(), 1, POLICY, BLOCKED, null, 0));
        assertSame(original, tokens.current());
    }

    @Test
    void continuousChangesBoundOwnerChecksAndNeverSendProfile() {
        for (String token : List.of(OLD, "synthetic-2", "synthetic-3")) {
            verifyOwner(token, request -> {
                rotate("synthetic-" + (session.snapshot().generation() + 1));
                return OWNER.createResponse(request);
            });
        }
        tokens.start(client);
        denied();
    }

    @Test
    void lateRejectionDoesNotPoisonVerifiedReplacement() throws Exception {
        var sent = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        verifyOwner(OLD, OWNER);
        profile(OLD, request -> {
            sent.countDown();
            waitFor(release);
            return REVOKED.createResponse(request);
        });
        verifyOwner(NEXT, OWNER);
        tokens.start(client);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var late = pool.submit(this::denied);
            TokenState replacement;
            try {
                waitFor(sent);
                rotate(NEXT);
                replacement = tokens.current();
            } finally {
                release.countDown();
            }
            late.get(5, TimeUnit.SECONDS);
            assertSame(replacement, tokens.current());
        }
    }

    @Test
    void rejectionIsLocalAndNeverReplaysTheRequest() throws IOException {
        verifyOwner(OLD, OWNER);
        profile(OLD, REVOKED);
        verifyOwner(NEXT, OWNER);
        tokens.start(client);
        var original = Files.readAllBytes(file);
        denied();
        denied();
        assertArrayEquals(original, Files.readAllBytes(file));
        rotate(NEXT);
        assertEquals(NEXT, tokens.current().accessToken());
    }

    @Test
    void configuredOwnerMustMatchStoreBeforeVerification() {
        tokens.start(ManagedFixture.sharedClient("43", clock, tokens, builder.build()));
        assertEquals(
                PERMISSION_DENIED,
                assertThrows(Failure.class, client::profile).problem.code());
    }

    @Test
    void wrongRemoteOwnerRejectsGeneration() {
        verifyOwner(OLD, withSuccess("{\"id\":\"43\"}", MediaType.APPLICATION_JSON));
        tokens.start(client);
        assertEquals(
                PERMISSION_DENIED,
                assertThrows(Failure.class, client::profile).problem.code());
        denied();
    }

    @Test
    void transientFailureRequiresAnotherCaller() {
        verifyOwner(OLD, withServerError());
        verifyOwner(OLD, OWNER);
        tokens.start(client);
        assertEquals(
                UPSTREAM_ERROR,
                assertThrows(Failure.class, client::profile).problem.code());
        assertEquals(OLD, tokens.current().accessToken());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "missing",
                "corrupt",
                "permissions",
                "owner",
                "substitution",
                "revoked",
                "expired",
                "rollback",
                "closed",
                "lock"
            })
    void cachedSnapshotCannotBypassValidation(String problem) throws IOException {
        verifyOwner(OLD, OWNER);
        if (problem.equals("rollback")) {
            verifyOwner(NEXT, OWNER);
        }
        tokens.start(client);
        tokens.current();
        var original = Files.readString(file);
        switch (problem) {
            case "missing" -> Files.delete(file);
            case "corrupt" -> Files.writeString(file, "{}");
            case "permissions" -> Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r-----"));
            case "owner" -> Files.writeString(file, original.replace("\"42\"", "\"43\""));
            case "substitution" -> Files.writeString(file, original.replace(OLD, NEXT));
            case "revoked" -> session.update(s -> new RenewalSnapshot(s.token(), 1, POLICY, REAUTHORIZE, null, 0));
            case "expired" -> now = NOW.plus(Duration.ofDays(10));
            case "rollback" -> {
                rotate(NEXT);
                tokens.current();
                Files.writeString(file, original);
            }
            case "closed" -> session.close();
            case "lock" -> Files.delete(file.resolveSibling("token.json.lock"));
            default -> fail();
        }
        denied();
    }

    @Test
    void twoReaderProcessesFollowOneWriter() throws Exception {
        try (var a = new Child(file, SharedTokenProviderTest.class);
                var b = new Child(file, SharedTokenProviderTest.class)) {
            var readers = List.of(a, b);
            for (var child : readers) {
                assertEquals("READER", child.receive());
            }
            for (var child : readers) {
                child.send("READ");
            }
            for (var child : readers) {
                assertEquals("before 1", child.receive());
            }
            rotate(NEXT);
            for (var child : readers) {
                child.send("READ");
            }
            for (var child : readers) {
                assertEquals("after 2", child.receive());
            }
            for (var child : readers) {
                child.send("READ");
            }
            for (var child : readers) {
                assertEquals("after 2", child.receive());
            }
            for (var child : readers) {
                child.exit();
            }
        }
    }

    public static void main(String[] args) throws Exception {
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        try (var session = RenewalCoordinator.open(Path.of(args[0]), "42", POLICY, clock)) {
            var builder = RestClient.builder();
            var upstream = MockRestServiceServer.bindTo(builder).build();
            var checks = new AtomicInteger();
            upstream.expect(manyTimes(), anything()).andRespond(request -> {
                String auth = request.getHeaders().getFirst("Authorization");
                boolean old = ("Bearer " + OLD).equals(auth);
                if (!old && !("Bearer " + NEXT).equals(auth)) {
                    throw new AssertionError("Unexpected token");
                }
                if (ME.equals(request.getURI().toString())) {
                    checks.incrementAndGet();
                }
                String body = "{\"id\":\"42\",\"username\":\"" + (old ? "before" : "after") + "\"}";
                return withSuccess(body, MediaType.APPLICATION_JSON).createResponse(request);
            });
            var client = ManagedFixture.sharedClient("42", clock, session.tokens(), builder.build());
            session.tokens().start(client);
            System.out.println(session.role());
            var in = new BufferedReader(new InputStreamReader(System.in));
            while ("READ".equals(in.readLine())) {
                System.out.println(client.profile().username() + " " + checks.get());
            }
            upstream.verify();
        }
    }
}
