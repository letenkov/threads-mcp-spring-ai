package ru.letenkov.threadsmcp.client;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.token.ThreadsTokenProvider;
import ru.letenkov.threadsmcp.token.TokenState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.RATE_LIMITED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_TIMEOUT;

@Timeout(5)
class ReadDeadlineTest {
    private static final Duration BUDGET = Duration.ofSeconds(10);
    private final AtomicLong now = new AtomicLong();
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer upstream =
            MockRestServiceServer.bindTo(builder).build();

    private ThreadsApiClient client() {
        var config = new ThreadsProperties("fixture-token", "42", "v1.0", BUDGET, BUDGET);
        var tokens = ThreadsTokenProvider.environment(config, TokenState.Kind.UNKNOWN);
        return new ThreadsApiClient(config, builder.build(), Clock.systemUTC(), tokens, now::get)
                .forRead((owner, main) -> {
                    owner.run();
                    return main.get();
                });
    }

    private void ownerAfter(long seconds) {
        upstream.expect(anything()).andRespond(request -> {
            assertEquals("/v1.0/me", request.getURI().getPath());
            now.addAndGet(Duration.ofSeconds(seconds).toNanos());
            return withSuccess("{\"id\":\"42\",\"username\":\"fixture\"}", MediaType.APPLICATION_JSON)
                    .createResponse(request);
        });
    }

    @ParameterizedTest
    @EnumSource(
            value = ReadMetrics.Phase.class,
            names = {"OWNER", "MAIN", "RETRY"})
    void ownerMainAndRetryUseTheSameFourSlots(ReadMetrics.Phase heldPhase) throws Exception {
        var api = client();
        var entered = new CountDownLatch(4);
        var release = new CompletableFuture<Void>();
        var attempted = ConcurrentHashMap.newKeySet();
        upstream.expect(ExpectedCount.manyTimes(), anything()).andRespond(request -> {
            boolean owner = request.getURI().getPath().endsWith("/me");
            if (owner && heldPhase != ReadMetrics.Phase.OWNER) {
                return withSuccess("{\"id\":\"42\",\"username\":\"fixture\"}", MediaType.APPLICATION_JSON)
                        .createResponse(request);
            }
            if (heldPhase == ReadMetrics.Phase.RETRY
                    && attempted.add(request.getURI().getPath())) {
                return withRawStatus(503).createResponse(request);
            }
            assertTrue(entered.getCount() > 0);
            entered.countDown();
            release.join();
            return withRawStatus(404).createResponse(request);
        });
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = new ArrayList<Future<Failure>>();
            try {
                for (int i = 0; i < 4; i++) {
                    int id = i + 1;
                    results.add(pool.submit(() -> assertThrows(Failure.class, () -> api.thread(Integer.toString(id)))));
                }
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                assertEquals(
                        ApiErrorMapper.Code.CONCURRENCY_LIMIT_EXCEEDED,
                        assertThrows(Failure.class, api::profile).problem.code());
            } finally {
                release.complete(null);
            }
            for (var result : results) {
                assertEquals(ApiErrorMapper.Code.NOT_FOUND, result.get().problem.code());
            }
        }
        assertEquals(4, api.quotas().reads().availablePermits());
        upstream.verify();
    }

    @Test
    void ownerConsumesBudgetWithoutStartingMainRead() {
        var api = client();
        ownerAfter(10);
        assertEquals(
                UPSTREAM_TIMEOUT,
                assertThrows(Failure.class, () -> api.thread("123")).problem.code());
        upstream.verify();
    }

    @Test
    void ownerAndFirstAttemptLeaveNoTimeToRetry() {
        var api = client();
        ownerAfter(7);
        upstream.expect(anything()).andRespond(request -> {
            now.addAndGet(Duration.ofSeconds(3).toNanos());
            return withRawStatus(503).createResponse(request);
        });
        assertEquals(
                UPSTREAM_TIMEOUT,
                assertThrows(Failure.class, () -> api.thread("123")).problem.code());
        upstream.verify();
    }

    @ParameterizedTest
    @ValueSource(longs = {999, 1000})
    void successfulRetryMustFinishInsideOriginalBudget(long retryMillis) {
        var api = client();
        ownerAfter(7);
        upstream.expect(anything()).andRespond(request -> {
            now.addAndGet(Duration.ofSeconds(2).toNanos());
            return withRawStatus(503).createResponse(request);
        });
        upstream.expect(anything()).andRespond(request -> {
            now.addAndGet(Duration.ofMillis(retryMillis).toNanos());
            return withSuccess("{\"id\":\"123\"}", MediaType.APPLICATION_JSON).createResponse(request);
        });
        if (retryMillis < 1000) {
            assertEquals("123", api.thread("123").id());
        } else {
            assertEquals(
                    UPSTREAM_TIMEOUT,
                    assertThrows(Failure.class, () -> api.thread("123")).problem.code());
        }
        upstream.verify();
    }

    @Test
    void lateProfileResponseIsDiscarded() {
        var api = client();
        ownerAfter(11);
        assertEquals(
                UPSTREAM_TIMEOUT,
                assertThrows(Failure.class, api::profile).problem.code());
        upstream.verify();
    }

    @Test
    void interruptWhileWaitingForOwnerStopsWorkerAndPreservesCallerInterrupt() throws Exception {
        var api = client();
        var caller = Thread.currentThread();
        var stopped = new CountDownLatch(1);
        upstream.expect(anything()).andRespond(request -> {
            caller.interrupt();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException stoppedByCaller) {
                stopped.countDown();
            }
            return withSuccess("{\"id\":\"42\",\"username\":\"fixture\"}", MediaType.APPLICATION_JSON)
                    .createResponse(request);
        });
        try {
            assertEquals(
                    UPSTREAM_TIMEOUT,
                    assertThrows(Failure.class, () -> api.thread("123")).problem.code());
            assertTrue(caller.isInterrupted());
        } finally {
            Thread.interrupted();
        }
        assertTrue(stopped.await(2, TimeUnit.SECONDS));
        upstream.verify();
    }

    @Test
    void expiredDispatchDoesNotSpendTheLastSlot() {
        var quota = new MetaQuota(Clock.systemUTC(), 1);
        var deadline = new ReadDeadline(BUDGET, now::get);
        now.set(BUDGET.toNanos());
        var calls = new AtomicInteger();
        var failure = assertThrows(Failure.class, () -> quota.dispatch(deadline, calls::incrementAndGet));
        assertEquals(UPSTREAM_TIMEOUT, failure.problem.code());
        assertEquals(0, calls.get());
        quota.acquire();
        assertEquals(
                RATE_LIMITED, assertThrows(Failure.class, quota::check).problem.code());
    }

    @Test
    void remainingTimeSurvivesNanoTimeWraparound() {
        now.set(Long.MAX_VALUE - 1);
        var deadline = new ReadDeadline(BUDGET, now::get);
        now.addAndGet(Duration.ofSeconds(7).toNanos());
        assertEquals(Duration.ofSeconds(3).toNanos(), deadline.remainingNanos());
    }

    @Test
    void firstAttemptIsInterruptedAndCannotRetryEvenIfTransportClearsInterrupt() throws Exception {
        var deadline = new ReadDeadline(Duration.ofMillis(500), System::nanoTime);
        var stopped = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var error = assertThrows(
                Failure.class,
                () -> deadline.await(() -> {
                    try {
                        return ReadRetry.execute(deadline, phase -> {
                            if (calls.incrementAndGet() == 1) {
                                try {
                                    new CountDownLatch(1).await();
                                } catch (InterruptedException ignored) {
                                    // Simulate a transport that clears the interrupt before returning a 503.
                                }
                            }
                            throw ApiErrorMapper.map(503, null, null, Clock.systemUTC());
                        });
                    } finally {
                        stopped.countDown();
                    }
                }));
        assertEquals(UPSTREAM_TIMEOUT, error.problem.code());
        assertTrue(stopped.await(2, TimeUnit.SECONDS));
        assertEquals(1, calls.get());
    }
}
