package ru.letenkov.threadsmcp.client;

import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import ru.letenkov.threadsmcp.TestClock;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.RATE_LIMITED;

class MetaQuotaTest {
    private Instant now = Instant.EPOCH;
    private final Clock clock = new TestClock(() -> now);
    private final MetaQuota quota = new MetaQuota(clock, 2);

    @Test
    void checksDoNotSpendAndRejectedCallsDoNotExtendTheWindow() {
        quota.check();
        quota.check();
        quota.acquire();
        now = now.plusSeconds(10);
        quota.acquire();
        assertDelay(50);
        now = now.plusMillis(49500);
        assertDelay(1);
        now = now.plusMillis(500);
        quota.acquire();
        assertDelay(10);
    }

    @Test
    void lateFailuresCannotShortenTheLongestDeadline() {
        quota.acquire();
        quota.acquire();
        quota.pause(10);
        assertDelay(60);
        quota.pause(120);
        now = now.plusSeconds(30);
        quota.pause(10);
        assertDelay(90);
        now = now.plusSeconds(90);
        quota.acquire();
    }

    @Test
    void independentCooldownsDoNotBlockOtherQuotas() {
        var quotas = new MetaQuotas(clock);
        quotas.threads().pause(60);
        quotas.tokens().acquire();
        quotas.page().acquire();
        quotas.page().pause(120);
        now = now.plusSeconds(60);
        quotas.threads().acquire();
        assertThrows(Failure.class, quotas.page()::acquire);
    }

    @Test
    @Timeout(5)
    void onlyOneCallerCanSpendTheLastPermit() throws Exception {
        quota.acquire();
        var ready = new CountDownLatch(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(() -> tryAcquire(ready));
            var b = pool.submit(() -> tryAcquire(ready));
            assertNotEquals(a.get(), b.get());
        }
        assertDelay(60);
    }

    private boolean tryAcquire(CountDownLatch ready) throws InterruptedException {
        ready.countDown();
        ready.await();
        try {
            quota.acquire();
            return true;
        } catch (Failure denied) {
            assertEquals(RATE_LIMITED, denied.problem.code());
            return false;
        }
    }

    private void assertDelay(int seconds) {
        var problem = assertThrows(Failure.class, quota::acquire).problem;
        assertEquals(RATE_LIMITED, problem.code());
        assertEquals(seconds, problem.retryAfterSeconds());
    }
}
