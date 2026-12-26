package ru.letenkov.threadsmcp.service;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.CONTAINER_NOT_READY;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.RATE_LIMITED;

@Timeout(8)
class DesktopContainerWaitTest {
    @Test
    void defaultScheduleChecksImmediatelyThenWaitsTwoSeconds() throws Exception {
        var wait = DesktopContainerWait.DEFAULT;
        assertEquals(Duration.ofSeconds(30), wait.timeout());
        assertEquals(Duration.ofSeconds(2), wait.interval());
        var calls = new AtomicInteger();
        long start = System.nanoTime();
        wait.await(() -> calls.incrementAndGet() == 1 ? "IN_PROGRESS" : "FINISHED");
        assertEquals(2, calls.get());
        assertTrue(System.nanoTime() - start >= wait.interval().toNanos());
    }

    @Test
    void deadlineIncludesBlockedReadAndDiscardsLateSuccess() throws Exception {
        var wait = new DesktopContainerWait(Duration.ofMillis(10), Duration.ofSeconds(1));
        var stopped = new CountDownLatch(1);
        var failure = assertThrows(
                Failure.class,
                () -> wait.await(() -> {
                    try {
                        Thread.sleep(Duration.ofSeconds(5));
                    } catch (InterruptedException cancelled) {
                        stopped.countDown();
                    }
                    return "FINISHED";
                }));
        assertEquals(CONTAINER_NOT_READY, failure.problem.code());
        assertTrue(stopped.await(2, TimeUnit.SECONDS));
    }

    @Test
    void statusFailureIsNeverRetried() {
        var calls = new AtomicInteger();
        var failure = assertThrows(
                Failure.class,
                () -> DesktopContainerWait.DEFAULT.await(() -> {
                    calls.incrementAndGet();
                    throw new Failure(RATE_LIMITED);
                }));
        assertEquals(RATE_LIMITED, failure.problem.code());
        assertEquals(1, calls.get());
    }
}
