package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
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

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.test.web.client.ExpectedCount.manyTimes;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.BLOCKED;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.PENDING;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.READY;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.REAUTHORIZE;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.RETRY_AT;

@EnabledOnOs({OS.LINUX, OS.MAC})
@Timeout(30)
class SharedRenewalTest {
    private static final Instant START = Instant.parse("2026-02-26T00:00:00Z");
    private static final Duration INTERVAL = Duration.ofHours(6);
    private static final RenewalSnapshot.Policy POLICY = new RenewalSnapshot.Policy(7, INTERVAL);
    private static final String OLD = "synthetic-store-token";
    private static final String NEXT = "synthetic-rotated";
    private static final ResponseCreator SUCCESS = json(
            """
            {"access_token":"synthetic-rotated","token_type":"bearer","expires_in":5183944}
            """);
    private static final ResponseCreator DENIED = withStatus(HttpStatus.BAD_REQUEST)
            .body("{\"error\":{\"code\":190}}")
            .contentType(MediaType.APPLICATION_JSON);

    private final AtomicInteger refreshes = new AtomicInteger();
    private final AtomicInteger verifications = new AtomicInteger();
    private volatile Instant now = START;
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
    private RenewalReader reader;
    private RenewalCoordinator session;
    private ThreadsApiClient client;
    private ResponseCreator refresh = SUCCESS;
    private ResponseCreator candidate = json("{\"id\":\"42\"}");
    private ResponseCreator source = json("{\"id\":\"42\"}");
    private ResponseCreator inspection;
    private final AtomicInteger inspections = new AtomicInteger();
    private Instant deadline;
    private Runnable scheduled;

    private static ResponseCreator json(String body) {
        return withSuccess(body, MediaType.APPLICATION_JSON);
    }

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
        reader = new RenewalReader(file, "42", POLICY);
    }

    @AfterEach
    void close() throws IOException {
        if (session != null) {
            session.close();
        }
    }

    private void open(FileTokenStore.Replace replace) throws IOException {
        close();
        session = RenewalCoordinator.open(file, "42", POLICY, clock, replace);
        var builder = RestClient.builder();
        var mock = MockRestServiceServer.bindTo(builder).build();
        mock.expect(manyTimes(), anything()).andRespond(request -> {
            var uri = request.getURI();
            assertEquals("graph.threads.net", uri.getHost());
            if (uri.getPath().equals("/refresh_access_token")) {
                refreshes.incrementAndGet();
                assertEquals(PENDING, reader.load().phase());
                assertTrue(uri.getQuery().equals("grant_type=th_refresh_token&access_token=" + OLD));
                return refresh.createResponse(request);
            }
            if (uri.getPath().equals("/debug_token")) {
                assertNotNull(inspection, "Only Desktop should inspect grants");
                inspections.incrementAndGet();
                var expected = uri.getQuery().equals("input_token=" + OLD) ? OLD : NEXT;
                assertEquals("input_token=" + expected, uri.getQuery());
                assertEquals("Bearer " + expected, request.getHeaders().getFirst("Authorization"));
                return inspection.createResponse(request);
            }
            assertEquals("/v1.0/me", uri.getPath());
            if (!"fields=id".equals(uri.getQuery())) {
                return DENIED.createResponse(request);
            }
            verifications.incrementAndGet();
            var auth = request.getHeaders().getFirst("Authorization");
            if (("Bearer " + OLD).equals(auth)) {
                return source.createResponse(request);
            }
            assertTrue(("Bearer " + NEXT).equals(auth));
            return candidate.createResponse(request);
        });
        client = ManagedFixture.sharedClient("42", clock, session.tokens(), builder.build());
    }

    private static final String GRANTED =
            """
            {"data":{"user_id":"42","is_valid":true,"expires_at":1900000000,
            "scopes":["threads_basic","threads_content_publish"]}}
            """;

    @Test
    void desktopChecksExistingGenerationInMemoryOnly() throws Exception {
        var old = reader.load();
        var token = old.token();
        var unknown = new TokenState(OLD, token.kind(), token.issuedAt(), token.expiresAt(), null, null);
        Files.write(file, RenewalReader.encode("42", new RenewalSnapshot(unknown, 1, POLICY, READY, null, 0)));
        var before = Files.readAllBytes(file);
        try (var writer = new RenewalCoordinatorTest.Child(file)) {
            assertEquals("READY", writer.receive());
            writer.send("START");
            assertEquals(RenewalCoordinator.Role.WRITER, writer.role());
            open(FileTokenStore.ATOMIC);
            inspection = json(GRANTED);
            session.tokens().startRenewal(client, true);
            var active = session.tokens().current();
            assertTrue(active.scopes().contains("threads_content_publish"));
            assertSame(active, session.tokens().current());
            assertEquals(1, inspections.get());
            assertArrayEquals(before, Files.readAllBytes(file));
            session.tokens().authorizationRejected(active);
            assertThrows(Failure.class, () -> session.tokens().current());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void desktopRechecksReplacementAndNeverCarriesOldGrants(boolean unavailable) throws Exception {
        open(FileTokenStore.ATOMIC);
        inspection = request -> {
            if (request.getURI().getQuery().equals("input_token=" + OLD)) {
                return json(GRANTED).createResponse(request);
            }
            if (unavailable) {
                throw new HttpTimeoutException("fixture");
            }
            return json("""
                    {"data":{"user_id":42,"is_valid":true,"expires_at":1900000000,"scopes":["threads_basic"]}}
                    """)
                    .createResponse(request);
        };
        session.tokens().startRenewal(client, true);
        await().atMost(Duration.ofSeconds(5)).until(() -> reader.load().generation() == 2);
        var active = session.tokens().current();
        assertEquals(NEXT, active.accessToken());
        assertEquals(unavailable ? null : java.util.Set.of("threads_basic"), active.scopes());
        assertEquals(active, reader.load().token());
        assertThrows(Failure.class, () -> client.forDesktopWrite(() -> {}));
        assertEquals(2, inspections.get());
        assertEquals(1, refreshes.get());
    }

    private void start(FileTokenStore.Replace replace) throws IOException {
        open(replace);
        scheduled = null;
        session.startRenewal(client, (at, task) -> {
            assertNull(scheduled);
            deadline = at;
            scheduled = task;
        });
        assertEquals(now, deadline);
        tick();
    }

    private void start() throws IOException {
        start(FileTokenStore.ATOMIC);
    }

    private void tick() {
        var task = scheduled;
        assertNotNull(task);
        scheduled = null;
        deadline = null;
        task.run();
    }

    @Test
    void promotedReaderChecksImmediatelyWithoutWaitingForTheRefreshInterval() throws Exception {
        try (var writer = new RenewalCoordinatorTest.Child(file)) {
            assertEquals("READY", writer.receive());
            writer.send("START");
            assertEquals(RenewalCoordinator.Role.WRITER, writer.role());
            open(FileTokenStore.ATOMIC);
            assertEquals(RenewalCoordinator.Role.READER, session.role());
            session.startRenewal(client);
            assertEquals(0, refreshes.get());
            writer.exit();
            await().atMost(Duration.ofSeconds(12)).until(() -> reader.load().generation() == 2);
            assertEquals(1, refreshes.get());
            assertEquals(2, verifications.get());
            assertEquals(READY, reader.load().phase());
            assertEquals(NEXT, session.tokens().current().accessToken());
            assertEquals(2, verifications.get());
        }
    }

    @Test
    void crashDuringRefreshLeavesNoReplayForLiveReader() throws Exception {
        try (var writer = new RenewalCoordinatorTest.Child(file, SharedRenewalTest.class)) {
            assertEquals("SENT 1", writer.receive());
            assertEquals(PENDING, reader.load().phase());
            open(FileTokenStore.ATOMIC);
            assertEquals(RenewalCoordinator.Role.READER, session.role());
            session.startRenewal(client);
            // Child.close forcibly terminates this fixture JVM inside its mock HTTP response.
        }
        await().atMost(Duration.ofSeconds(12)).until(() -> reader.load().phase() == BLOCKED);
        assertEquals(RenewalCoordinator.Role.WRITER, session.role());
        assertEquals(0, refreshes.get());
        assertEquals(0, verifications.get());
    }

    public static void main(String[] args) throws IOException {
        var fixture = new SharedRenewalTest();
        fixture.file = Path.of(args[0]);
        fixture.reader = new RenewalReader(fixture.file, "42", POLICY);
        fixture.refresh = request -> {
            System.out.println("SENT " + fixture.refreshes.get());
            System.in.read();
            throw new HttpTimeoutException("Interrupted fixture");
        };
        fixture.start();
    }

    @Test
    void minimumAgeAndWindowApplyAfterRestart() throws IOException {
        now = START.minus(Duration.ofDays(10));
        start();
        assertEquals(now.plus(INTERVAL), deadline);
        assertEquals(0, refreshes.get());
        close();
        now = START;
        Files.writeString(file, Files.readString(file).replace("2026-01-01", "2026-02-26"));
        start();
        assertEquals(0, refreshes.get());
        now = now.plus(Duration.ofDays(1));
        tick();
        assertEquals(1, refreshes.get());
        assertEquals(2, reader.load().generation());
    }

    @Test
    void lateTaskCannotRunAfterClose() throws IOException {
        now = START.minus(Duration.ofDays(10));
        start();
        Runnable stale = scheduled;
        close();
        now = START;
        try (var successor = RenewalCoordinator.open(file, "42", POLICY, clock)) {
            stale.run();
            assertEquals(0, verifications.get());
            assertEquals(0, refreshes.get());
            assertEquals(READY, successor.snapshot().phase());
        }
    }

    @Test
    void shuttingDownWriterCannotPublishLateResponse() throws Exception {
        var sent = new CountDownLatch(1);
        var respond = new CountDownLatch(1);
        refresh = request -> {
            sent.countDown();
            try {
                assertTrue(respond.await(10, TimeUnit.SECONDS));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException(interrupted);
            }
            return SUCCESS.createResponse(request);
        };
        open(FileTokenStore.ATOMIC);
        session.startRenewal(client);
        assertTrue(sent.await(5, TimeUnit.SECONDS));
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var writer = session;
            assertEquals(OLD, writer.tokens().current().accessToken());
            var closing = pool.submit(() -> {
                writer.close();
                return null;
            });
            try {
                await().atMost(Duration.ofSeconds(5)).until(() -> {
                    try {
                        writer.role();
                        return false;
                    } catch (IOException stopped) {
                        return true;
                    }
                });
                assertFalse(closing.isDone());
                assertThrows(IOException.class, () -> new FileTokenStore(file, "42"));
            } finally {
                respond.countDown();
            }
            closing.get(5, TimeUnit.SECONDS);
        }
        assertEquals(PENDING, reader.load().phase());
        assertEquals(1, verifications.get());
        start();
        assertEquals(BLOCKED, reader.load().phase());
        assertEquals(1, refreshes.get());
    }

    @Test
    void inheritedIntentNeverSendsARequest() throws IOException {
        open(FileTokenStore.ATOMIC);
        session.update(s -> s.withPhase(PENDING));
        start();
        assertEquals(BLOCKED, reader.load().phase());
        start();
        assertEquals(0, refreshes.get());
        assertEquals(0, verifications.get());
    }

    @Test
    void rejectedSourceCannotBecomeUsableWhenFailureWriteFails() throws IOException {
        source = DENIED;
        start((from, to) -> {
            throw new IOException("fixture");
        });
        assertThrows(Failure.class, session.tokens()::current);
        assertEquals(0, refreshes.get());
        assertEquals(1, verifications.get());
        assertEquals(READY, reader.load().phase());
    }

    @Test
    void expiryWhileWaitingForRefusalIsPersisted() throws IOException {
        refresh = request -> {
            now = reader.load().token().expiresAt();
            return withStatus(HttpStatus.TOO_MANY_REQUESTS).createResponse(request);
        };
        start();
        assertEquals(REAUTHORIZE, reader.load().phase());
        assertNull(scheduled);
        assertEquals(1, refreshes.get());
    }

    @Test
    void retryDeadlineAndFailureCountSurviveRepeatedHandoffs() throws IOException {
        refresh = withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "120");
        for (int attempt = 1; attempt <= 3; attempt++) {
            start();
            var refusal = reader.load();
            assertEquals(RETRY_AT, refusal.phase());
            assertEquals(attempt, refusal.failures());
            assertEquals(now.plus(attempt == 3 ? INTERVAL : Duration.ofSeconds(120)), refusal.retryAt());
            assertEquals(refusal.retryAt(), deadline);
            now = deadline.minusSeconds(1);
            start();
            assertEquals(refusal, reader.load());
            assertEquals(attempt, refreshes.get());
            now = refusal.retryAt();
        }
        refresh = SUCCESS;
        start();
        assertEquals(4, refreshes.get());
        assertEquals(0, reader.load().failures());
        assertEquals(2, reader.load().generation());
    }

    @ParameterizedTest
    @ValueSource(strings = {"timeout", "server", "malformed", "owner", "candidateDenied", "candidateLimit"})
    void uncertainOutcomeStopsRenewal(String kind) throws IOException {
        switch (kind) {
            case "timeout" -> refresh = withException(new HttpTimeoutException(OLD));
            case "server" -> refresh = withServerError();
            case "malformed" -> refresh = json("{}");
            case "owner" -> candidate = json("{\"id\":\"43\"}");
            case "candidateDenied" -> candidate = DENIED;
            case "candidateLimit" -> candidate = withStatus(HttpStatus.TOO_MANY_REQUESTS);
            default -> fail();
        }
        start();
        assertEquals(BLOCKED, reader.load().phase());
        assertEquals(1, reader.load().generation());
        start();
        assertEquals(1, refreshes.get());
        assertEquals(OLD, session.tokens().current().accessToken());
    }

    @ParameterizedTest
    @ValueSource(strings = {"expired", "source", "refresh", "profile"})
    void reauthorizationPreventsFurtherReads(String kind) throws IOException {
        if (kind.equals("source")) {
            source = DENIED;
        }
        if (kind.equals("refresh")) {
            refresh = DENIED;
        }
        if (kind.equals("expired") || kind.equals("profile")) {
            now = START.minus(Duration.ofDays(10));
        }
        start();
        if (kind.equals("expired")) {
            now = reader.load().token().expiresAt();
            tick();
        }
        if (kind.equals("profile")) {
            assertThrows(Failure.class, client::profile);
        }
        assertEquals(REAUTHORIZE, reader.load().phase());
        assertThrows(Failure.class, session.tokens()::current);
        assertEquals(kind.equals("refresh") ? 1 : 0, refreshes.get());
        close();
        assertThrows(IOException.class, () -> RenewalCoordinator.open(file, "42", POLICY, clock));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedIntentWriteNeverSendsEvenIfMoved(boolean moved) throws IOException {
        start((from, to) -> {
            if (moved) {
                FileTokenStore.ATOMIC.move(from, to);
            }
            throw new IOException("fixture");
        });
        assertEquals(0, refreshes.get());
        assertEquals(moved ? PENDING : READY, reader.load().phase());
        start();
        assertEquals(moved ? 0 : 1, refreshes.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"success", "timeout", "throttle", "revoked", "committed"})
    void failedOutcomeWriteCannotCauseReplay(String kind) throws IOException {
        if (kind.equals("timeout")) {
            refresh = withException(new HttpTimeoutException(OLD));
        }
        if (kind.equals("throttle")) {
            refresh = withStatus(HttpStatus.TOO_MANY_REQUESTS);
        }
        if (kind.equals("revoked")) {
            refresh = DENIED;
        }
        var writes = new AtomicInteger();
        boolean moved = kind.equals("committed");
        start((from, to) -> {
            if (writes.incrementAndGet() == 1) {
                FileTokenStore.ATOMIC.move(from, to);
                return;
            }
            if (moved) {
                FileTokenStore.ATOMIC.move(from, to);
            }
            throw new IOException("fixture");
        });
        if (kind.equals("revoked")) {
            assertThrows(Failure.class, session.tokens()::current);
        }
        assertEquals(moved ? READY : PENDING, reader.load().phase());
        start();
        assertEquals(moved ? READY : BLOCKED, reader.load().phase());
        assertEquals(moved ? 2 : 1, reader.load().generation());
        assertEquals(1, refreshes.get());
    }

    @Test
    void importedTokenWaitsOneFullDayAcrossRestartThenUsesConfirmedExpiry() throws IOException {
        var imported = new TokenState(OLD, TokenState.Kind.LONG, null, null, null, null);
        Files.write(file, RenewalReader.encode("42", new RenewalSnapshot(imported, 1, POLICY, READY, null, 0, START)));
        start();
        assertEquals(OLD, session.tokens().current().accessToken());
        now = START.plus(Duration.ofDays(1)).minusSeconds(1);
        start();
        assertEquals(0, refreshes.get());
        assertEquals(now.plusSeconds(1), deadline);
        now = deadline;
        tick();
        assertEquals(1, refreshes.get());
        assertEquals(2, reader.load().generation());
        assertNull(reader.load().importedAt());
        assertEquals(now.plusSeconds(5183944), reader.load().token().expiresAt());
        assertEquals(NEXT, session.tokens().current().accessToken());
    }
}
