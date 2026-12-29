package ru.letenkov.threadsmcp.client;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.CONCURRENCY_LIMIT_EXCEEDED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.RATE_LIMITED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_TIMEOUT;

@Timeout(10)
class ReadConcurrencyTest {
    private final MetaQuotas quotas = new MetaQuotas(Clock.systemUTC(), 1);

    private static ReadDeadline budget() {
        return new ReadDeadline(Duration.ofSeconds(30), System::nanoTime);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsInvalidLimits(int limit) {
        assertThrows(IllegalArgumentException.class, () -> new MetaQuotas(Clock.systemUTC(), limit));
    }

    @Test
    void cancellationDoesNotReleaseBusyTransportOrChargeRejectedCalls() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CompletableFuture<Void>();
        var worker = new AtomicReference<Thread>();
        var result = new CompletableFuture<Failure>();
        var deadline = budget();
        Thread caller = Thread.startVirtualThread(() -> {
            try {
                deadline.await(() -> quotas.dispatchThreads(deadline, () -> {
                    worker.set(Thread.currentThread());
                    started.countDown();
                    return release.join();
                }));
            } catch (Failure failure) {
                result.complete(failure);
            }
        });
        try {
            assertTrue(started.await(2, TimeUnit.SECONDS));
            caller.interrupt();
            assertEquals(
                    UPSTREAM_TIMEOUT, result.get(2, TimeUnit.SECONDS).problem.code());
            for (int i = 0; i < 60; i++) {
                var error = assertThrows(Failure.class, () -> quotas.dispatchThreads(budget(), () -> "unexpected"));
                assertEquals(CONCURRENCY_LIMIT_EXCEEDED, error.problem.code());
            }
        } finally {
            release.complete(null);
        }
        worker.get().join();
        for (int i = 1; i < 60; i++) {
            assertEquals("ok", quotas.dispatchThreads(budget(), () -> "ok"));
        }
        assertEquals(
                RATE_LIMITED,
                assertThrows(Failure.class, () -> quotas.dispatchThreads(budget(), () -> "unexpected"))
                        .problem
                        .code());
        assertEquals(1, quotas.reads().availablePermits());
    }

    @Test
    void transportFailureReleasesPermitAndWritesBypassReadLimit() {
        assertThrows(
                IllegalStateException.class,
                () -> quotas.dispatchThreads(budget(), () -> {
                    assertEquals("write", quotas.dispatchThreads(ReadDeadline.UNBOUNDED, () -> "write"));
                    throw new IllegalStateException();
                }));
        assertEquals("ok", quotas.dispatchThreads(budget(), () -> "ok"));
    }
}
