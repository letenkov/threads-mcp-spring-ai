package ru.letenkov.threadsmcp.client;

import java.net.SocketTimeoutException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import ru.letenkov.threadsmcp.client.ReadMetrics.Phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReadMetricsTest {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @AfterEach
    void closeRegistry() {
        registry.close();
    }

    @Test
    void externalAttemptsAndLocalRejectionsHaveSeparateOutcomes() {
        var metrics = ReadMetrics.bind(registry).get("threads_get_profile");
        var limit = new ApiErrorMapper.Failure(ApiErrorMapper.Code.RATE_LIMITED);
        assertThrows(
                ApiErrorMapper.Failure.class,
                () -> metrics.measure(() -> {
                    throw limit;
                }));
        for (var failure : List.of(
                limit.response(429, null),
                limit.response(200, null),
                new ApiErrorMapper.Failure(ApiErrorMapper.Code.UPSTREAM_ERROR).response(502, null),
                new IllegalStateException(new SocketTimeoutException()),
                new IllegalStateException())) {
            assertSame(
                    failure,
                    assertThrows(
                            RuntimeException.class,
                            () -> metrics.measure(() -> metrics.dispatch(Phase.MAIN, () -> {
                                throw failure;
                            }))));
        }
        metrics.dispatch(Phase.RETRY, () -> true);
        metrics.dispatch(Phase.UNTRACKED, () -> true);
        assertEquals(
                1,
                registry.get("threads.read.rejected")
                        .tag("reason", "quota")
                        .counter()
                        .count());
        for (String result : List.of("success", "api_error", "timeout", "transport_error", "rate_limit")) {
            assertEquals(
                    result.equals("rate_limit") ? 2 : 1,
                    registry.get("threads.read.upstream")
                            .tag("result", result)
                            .counter()
                            .count());
        }
    }

    @Test
    @Timeout(5)
    void cancellationDoesNotReleaseActiveGaugeBeforeTransportExits() throws Exception {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var metrics = ReadMetrics.bind(registry).get("threads_get_thread");
            var active = registry.get("threads.read.active").gauge();
            var entered = new CountDownLatch(1);
            var exited = new CountDownLatch(1);
            var release = new CompletableFuture<Void>();
            var worker = pool.submit(() -> {
                try {
                    metrics.dispatch(Phase.RETRY, () -> {
                        entered.countDown();
                        return release.join();
                    });
                } finally {
                    exited.countDown();
                }
            });
            try {
                entered.await();
                assertTrue(worker.cancel(true));
                assertEquals(1, active.value());
            } finally {
                release.complete(null);
            }
            exited.await();
            assertEquals(0, active.value());
        }
    }

    @Test
    void unexpectedTransportFailurePropagatesAndCompletesBothMeasurements() {
        var metrics = ReadMetrics.bind(registry).get("threads_get_profile");
        var failure = new IllegalStateException("fixture");
        var thrown = assertThrows(
                IllegalStateException.class,
                () -> metrics.measure(() -> metrics.dispatch(Phase.MAIN, () -> {
                    throw failure;
                })));
        assertSame(failure, thrown);
        assertEquals(0, registry.get("threads.read.active").gauge().value());
        assertEquals(
                1,
                registry.get("threads.read.calls")
                        .tags("tool", "threads_get_profile", "outcome", "error")
                        .counter()
                        .count());
        assertEquals(
                1,
                registry.get("threads.read.duration")
                        .tag("tool", "threads_get_profile")
                        .timer()
                        .count());
    }
}
