package ru.letenkov.threadsmcp.client;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import ru.letenkov.threadsmcp.TestClock;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.TrendingTopicsClient.Response;
import ru.letenkov.threadsmcp.token.AppAccessToken;
import ru.letenkov.threadsmcp.token.TrendCredentialFixture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

@Timeout(10)
class TrendingTopicsClientTest {
    private static final Response EMPTY = new Response(200, null, "{\"trends\":[]}");
    private static final String MARKER = "synthetic-private-marker";
    private final AppAccessToken app = mock(AppAccessToken.class);
    private final AtomicInteger sends = new AtomicInteger();
    private final AtomicInteger profiles = new AtomicInteger();
    private Instant now = Instant.EPOCH;
    private final TestClock clock = new TestClock(() -> now);
    private final MetaQuotas quotas = new MetaQuotas(clock, 2);

    private TrendingTopicsClient client(Response response) {
        return new TrendingTopicsClient(quotas, app, (uri, credential, deadline) -> {
            assertSame(app, credential);
            sends.incrementAndGet();
            return response;
        });
    }

    private static ReadDeadline budget() {
        return new ReadDeadline(Duration.ofSeconds(5), System::nanoTime);
    }

    private void profile(ReadDeadline deadline) {
        quotas.dispatchThreads(deadline, profiles::incrementAndGet);
    }

    private static Failure failure(Code code, Executable operation) {
        Failure failure = assertThrows(Failure.class, operation);
        assertEquals(code, failure.problem.code());
        assertFalse(failure.problem.toString().contains(MARKER));
        assertNull(failure.getCause());
        return failure;
    }

    @ParameterizedTest
    @EnabledOnOs({OS.LINUX, OS.MAC})
    @ValueSource(strings = {"BR", "JP", "TW", "US", "VN"})
    void restrictsDestinationAndMapsOnlyContractFields(String country, @TempDir Path temp) throws IOException {
        var snapshot = TrendCredentialFixture.create(temp);
        var deadline = budget();
        var client = new TrendingTopicsClient(quotas, snapshot, (uri, credential, remaining) -> {
            sends.incrementAndGet();
            assertTrue(TrendCredentialFixture.matches(credential));
            assertSame(deadline, remaining);
            assertEquals("https://graph.threads.com/v1.0/trending_topics?country_code=" + country, uri.toString());
            String description = country.equals("JP") ? "" : ",\"description\":\"sample\"";
            String item =
                    "{\"title\":\"fiction\",\"trend_id\":\"0007\",\"extra\":\"" + MARKER + "\"" + description + "}";
            return new Response(200, null, "{\"trends\":[" + item + "," + item.replace("0007", "42") + "]}");
        });
        var result = client.list(country, deadline, this::profile);
        assertEquals(1, profiles.get());
        assertEquals(1, sends.get());
        assertEquals(
                List.of("0007", "42"),
                result.stream().map(TrendingTopicsPayload.Topic::trendId).toList());
        assertEquals("fiction", result.getFirst().title());
        assertEquals(country.equals("JP") ? null : "sample", result.getFirst().description());
        assertFalse(result.toString().contains("fiction"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "US ", "us", "CA", "US&access_token=x", "US/../posts"})
    void invalidCountryDoesNotSpendQuota(String country) {
        failure(Code.INVALID_ARGUMENT, () -> client(EMPTY).list(country, budget(), this::profile));
        assertEquals(0, profiles.get() + sends.get());
        spend(60);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "{",
                "{}",
                "null",
                "{\"trends\":{}}",
                "{\"trends\":[]}{}",
                "{\"trends\":[],\"trends\":[]}",
                "{\"trends\":[{\"trend_id\":\"1\",\"title\":\"x\"}]}",
                "{\"trends\":[{\"trend_id\":1,\"title\":\"x\",\"description\":\"d\"}]}",
                "{\"trends\":[{\"trend_id\":\"1\",\"title\":\"x\",\"description\":\"d\"},{}]}"
            })
    void rejectsWholeInvalidResponse(String body) {
        var response = new Response(200, MARKER, body);
        assertFalse(response.toString().contains(MARKER));
        failure(Code.UPSTREAM_ERROR, () -> client(response).list("US", budget(), d -> {}));
        assertEquals(1, sends.get());
    }

    @ParameterizedTest
    @CsvSource({
        "401,0,NOT_AUTHORIZED",
        "400,102,NOT_AUTHORIZED",
        "200,190,NOT_AUTHORIZED",
        "403,0,PERMISSION_DENIED",
        "400,10,PERMISSION_DENIED",
        "400,200,PERMISSION_DENIED",
        "400,294,PERMISSION_DENIED"
    })
    void rejectionStopsAllSessionsBeforeOwnerCheck(int status, int graph, Code code) {
        var response =
                new Response(status, null, "{\"error\":{\"code\":" + graph + ",\"message\":\"" + MARKER + "\"}}");
        var first = failure(code, () -> client(response).list("US", budget(), this::profile));
        assertFalse(first.problem.retryable());
        assertNull(first.tokenIssue);
        now = now.plusSeconds(3600);
        failure(code, () -> client(EMPTY).list("BR", budget(), this::profile));
        assertEquals(1, sends.get());
        assertEquals(1, profiles.get());
        profile(budget());
    }

    @Test
    void rechecksAccessAfterOwnerVerification() {
        var rejection = client(new Response(401, null, null));
        failure(Code.NOT_AUTHORIZED, () -> client(EMPTY).list("VN", budget(), d -> {
            profile(d);
            failure(Code.NOT_AUTHORIZED, () -> rejection.list("JP", d, ignored -> {}));
        }));
        assertEquals(1, sends.get());
        assertEquals(1, profiles.get());
    }

    @Test
    void ownerFailureDoesNotBlockApp() {
        failure(Code.NOT_AUTHORIZED, () -> client(EMPTY).list("US", budget(), d -> {
            throw new Failure(Code.NOT_AUTHORIZED);
        }));
        assertEquals(0, sends.get());
        assertTrue(client(EMPTY).list("US", budget(), this::profile).isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"429,30,30", "429,invalid,60", "429,,60", "403,15,15"})
    void onlyAppPausesAndQuotaBeatsPermission(int status, String header, int delay) {
        var response = new Response(status, header, status == 429 ? "invalid" : "{\"error\":{\"code\":613}}");
        var limited = failure(Code.RATE_LIMITED, () -> client(response).list("US", budget(), d -> {}));
        assertNull(limited.tokenIssue);
        assertEquals(delay, limited.problem.retryAfterSeconds());
        now = now.plusSeconds(1);
        var local = failure(Code.RATE_LIMITED, () -> client(EMPTY).list("TW", budget(), this::profile));
        assertNull(local.tokenIssue);
        assertEquals(delay - 1, local.problem.retryAfterSeconds());
        assertEquals(0, profiles.get());
        profile(budget());
        now = now.plusSeconds(delay - 1);
        assertTrue(client(EMPTY).list("TW", budget(), d -> {}).isEmpty());
        assertEquals(2, sends.get());
    }

    @Test
    void shorterLateResponseCannotReduceCooldown() {
        quotas.trends().rejection(429, null, "90");
        now = now.plusSeconds(1);
        quotas.trends().rejection(429, null, "15");
        assertEquals(
                89, failure(Code.RATE_LIMITED, quotas.trends()::check).problem.retryAfterSeconds());
    }

    private void spend(int count) {
        for (int i = 0; i < count; i++) {
            quotas.threads().acquire();
        }
    }

    @Test
    void lastPermitCanBeSpentByOwnerWithoutExtendingAppPause() {
        spend(59);
        now = now.plusSeconds(59);
        var denied = failure(Code.RATE_LIMITED, () -> client(EMPTY).list("US", budget(), this::profile));
        assertNull(denied.tokenIssue);
        assertEquals(1, profiles.get());
        assertEquals(0, sends.get());
        now = now.plusSeconds(1);
        assertTrue(client(EMPTY).list("US", budget(), d -> {}).isEmpty());
    }

    @Test
    void expiredOwnerCheckSpendsNoListPermit() {
        var ticks = new AtomicInteger();
        var deadline = new ReadDeadline(Duration.ofSeconds(1), ticks::get);
        failure(Code.UPSTREAM_TIMEOUT, () -> client(EMPTY).list("US", deadline, d -> ticks.set(1_000_000_001)));
        assertEquals(0, sends.get());
        spend(60);
    }

    @Test
    void twoSessionsCompeteForOneSharedPermit() throws Exception {
        spend(59);
        var ready = new CountDownLatch(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var calls = pool.invokeAll(Collections.<Callable<Integer>>nCopies(2, () -> {
                ready.countDown();
                ready.await();
                try {
                    client(EMPTY).list("JP", budget(), d -> {});
                    return 1;
                } catch (Failure failure) {
                    assertEquals(Code.RATE_LIMITED, failure.problem.code());
                    return 0;
                }
            }));
            assertEquals(1, calls.getFirst().get() + calls.getLast().get());
        }
        assertEquals(1, sends.get());
    }

    @ParameterizedTest
    @CsvSource({"302,UPSTREAM_ERROR", "503,UPSTREAM_ERROR", "504,UPSTREAM_TIMEOUT"})
    void doesNotFollowRedirectOrRetryGateway(int status, Code expected) {
        var response = new Response(status, null, MARKER);
        failure(expected, () -> client(response).list("JP", budget(), d -> {}));
        assertEquals(1, sends.get());
        assertEquals(2, quotas.reads().availablePermits());
    }

    @Test
    void sanitizesTransportExceptionsAndReleasesSlots() {
        for (var cause : List.of(
                new SocketTimeoutException(MARKER), new IOException(MARKER), new IllegalStateException(MARKER))) {
            var adapter = new TrendingTopicsClient(quotas, app, (uri, credential, d) -> {
                sends.incrementAndGet();
                if (cause instanceof IOException io) {
                    throw io;
                }
                throw (RuntimeException) cause;
            });
            var expected = cause instanceof SocketTimeoutException ? Code.UPSTREAM_TIMEOUT : Code.UPSTREAM_ERROR;
            failure(expected, () -> adapter.list("US", budget(), d -> {}));
            assertEquals(2, quotas.reads().availablePermits());
        }
        assertEquals(3, sends.get());
    }

    @Test
    void cancelledCallerCannotReleaseSlotWhileTransportIsBusy() throws Exception {
        var shared = new MetaQuotas(clock, 1);
        var started = new CountDownLatch(1);
        var release = new CompletableFuture<Void>();
        var worker = new AtomicReference<Thread>();
        var adapter = new TrendingTopicsClient(shared, app, (uri, credential, d) -> {
            worker.set(Thread.currentThread());
            started.countDown();
            release.join();
            return EMPTY;
        });
        var result = new CompletableFuture<Code>();
        var caller = Thread.startVirtualThread(() -> {
            try {
                adapter.list("US", budget(), d -> {});
            } catch (Failure failed) {
                result.complete(failed.problem.code());
            }
        });
        try {
            assertTrue(started.await(3, TimeUnit.SECONDS));
            caller.interrupt();
            assertEquals(Code.UPSTREAM_TIMEOUT, result.get(3, TimeUnit.SECONDS));
            failure(Code.CONCURRENCY_LIMIT_EXCEEDED, () -> shared.dispatchThreads(budget(), () -> 1));
        } finally {
            release.complete(null);
        }
        worker.get().join();
        assertEquals(1, shared.reads().availablePermits());
    }
}
