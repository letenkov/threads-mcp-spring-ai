package ru.letenkov.threadsmcp.client;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.TestClock;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.MetaQuota.RetryBudgetExhausted;
import ru.letenkov.threadsmcp.config.ThreadsProperties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus;

@Timeout(10)
class ReadRetryBudgetTest {
    private Instant now = Instant.EPOCH;
    private final Clock clock = new TestClock(() -> now);
    private final ReadDeadline deadline = new ReadDeadline(Duration.ofSeconds(30), System::nanoTime);

    @Test
    void twentyUnavailableProfilesShareFiveRetriesAcrossScopedClients() {
        var builder = RestClient.builder();
        var upstream = MockRestServiceServer.bindTo(builder).build();
        var timeout = Duration.ofSeconds(5);
        var config = new ThreadsProperties("fixture-token", "", "v1.0", timeout, timeout);
        var client = new ThreadsApiClient(config, builder.build(), clock);
        var registry = new SimpleMeterRegistry();
        var metrics = ReadMetrics.bind(registry).get("threads_get_profile");
        upstream.expect(ExpectedCount.times(25), anything()).andRespond(withRawStatus(503));
        for (int i = 0; i < 20; i++) {
            var scoped = client.forRead(metrics, (owner, main) -> main.get());
            var failure = assertThrows(Failure.class, scoped::profile);
            assertEquals(ApiErrorMapper.Code.UPSTREAM_ERROR, failure.problem.code());
        }
        upstream.verify();
        assertEquals(
                20,
                registry.get("threads.read.dispatches")
                        .tags("tool", "threads_get_profile", "phase", "main")
                        .counter()
                        .count());
        assertEquals(
                5,
                registry.get("threads.read.dispatches")
                        .tags("tool", "threads_get_profile", "phase", "retry")
                        .counter()
                        .count());
        assertEquals(
                15,
                registry.get("threads.read.retry.skipped")
                        .tag("reason", "budget")
                        .counter()
                        .count());
        for (int i = 0; i < 35; i++) {
            client.quotas().threads().acquire();
        }
        assertThrows(Failure.class, client.quotas().threads()::acquire);
    }

    @Test
    void zeroBudgetKeepsOriginalFailureAndDoesNotChargeRetry() {
        var quota = new MetaQuota(clock, 2, 0);
        var first = ApiErrorMapper.map(502, null, null, clock);
        var calls = new AtomicInteger();
        var failure = assertThrows(
                Failure.class,
                () -> ReadRetry.execute(
                        deadline,
                        phase -> quota.dispatch(deadline, phase == ReadMetrics.Phase.RETRY, () -> {
                            calls.incrementAndGet();
                            throw first;
                        })));
        assertSame(first, failure);
        assertEquals(1, calls.get());
        quota.acquire();
        assertThrows(IllegalArgumentException.class, () -> new MetaQuotas(clock, 4, -1));
    }

    @Test
    void rollingWindowExpiresOneRetryAtTheExactBoundary() {
        var quota = new MetaQuota(clock, 60, 2);
        quota.dispatch(deadline, true, () -> 1);
        now = Instant.EPOCH.plusSeconds(10);
        quota.dispatch(deadline, true, () -> 2);
        now = Instant.EPOCH.plusSeconds(60).minusNanos(1);
        assertThrows(RetryBudgetExhausted.class, () -> quota.dispatch(deadline, true, () -> 3));
        now = now.plusNanos(1);
        assertEquals(3, quota.dispatch(deadline, true, () -> 3));
        assertThrows(RetryBudgetExhausted.class, () -> quota.dispatch(deadline, true, () -> 4));
    }

    @Test
    void cooldownPrecedesBudgetAndDoesNotSpendIt() {
        var quota = new MetaQuota(clock, 60, 1);
        quota.pause(1);
        assertThrows(Failure.class, () -> quota.dispatch(deadline, true, () -> 1));
        now = now.plusSeconds(1);
        assertEquals(1, quota.dispatch(deadline, true, () -> 1));
        quota.pause(1);
        assertEquals(
                ApiErrorMapper.Code.RATE_LIMITED,
                assertThrows(Failure.class, () -> quota.dispatch(deadline, true, () -> 2))
                        .problem
                        .code());
    }

    @Test
    void onlyOneCallerSpendsLastRetryAndOthersLeaveGeneralQuotaAvailable() throws Exception {
        var quota = new MetaQuota(clock, 2, 1);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 20; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        return quota.dispatch(deadline, true, () -> 1);
                    } catch (RetryBudgetExhausted skipped) {
                        return 0;
                    }
                }));
            }
            start.countDown();
            int admitted = 0;
            for (var result : results) {
                admitted += result.get();
            }
            assertEquals(1, admitted);
        }
        quota.acquire();
        assertThrows(Failure.class, quota::acquire);
    }
}
