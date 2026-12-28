package ru.letenkov.threadsmcp.client;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_TIMEOUT;

class ReadRetryTest {
    private final AtomicInteger calls = new AtomicInteger();

    private String unavailable() {
        calls.incrementAndGet();
        throw ApiErrorMapper.map(503, null, null, Clock.systemUTC());
    }

    @Test
    void expiredBudgetPreventsRetry() {
        var now = new AtomicLong();
        var deadline = new ReadDeadline(Duration.ofSeconds(1), now::get);
        var failure = assertThrows(
                Failure.class,
                () -> ReadRetry.execute(deadline, phase -> {
                    now.set(Duration.ofSeconds(1).toNanos());
                    return unavailable();
                }));
        assertEquals(UPSTREAM_TIMEOUT, failure.problem.code());
        assertEquals(1, calls.get());
    }

    @Test
    void interruptedCallerDoesNotRetry() {
        var deadline = new ReadDeadline(Duration.ofSeconds(10), System::nanoTime);
        try {
            var failure = assertThrows(
                    Failure.class,
                    () -> ReadRetry.execute(deadline, phase -> {
                        Thread.currentThread().interrupt();
                        return unavailable();
                    }));
            assertEquals(UPSTREAM_TIMEOUT, failure.problem.code());
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(1, calls.get());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    @Timeout(5)
    void slowRetryIsCancelledAtOriginalDeadline() throws InterruptedException {
        var stopped = new CountDownLatch(1);
        var deadline = new ReadDeadline(Duration.ofMillis(500), System::nanoTime);
        var error = assertThrows(
                Failure.class,
                () -> deadline.await(() -> ReadRetry.execute(deadline, phase -> {
                    if (calls.get() == 0) {
                        return unavailable();
                    }
                    calls.incrementAndGet();
                    try {
                        Thread.sleep(Duration.ofSeconds(10));
                    } catch (InterruptedException interrupted) {
                        stopped.countDown();
                        Thread.currentThread().interrupt();
                    }
                    return "late";
                })));
        assertEquals(UPSTREAM_TIMEOUT, error.problem.code());
        assertTrue(stopped.await(2, TimeUnit.SECONDS));
        assertEquals(2, calls.get());
    }
}
