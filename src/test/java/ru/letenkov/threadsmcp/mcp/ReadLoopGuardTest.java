package ru.letenkov.threadsmcp.mcp;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

import ru.letenkov.threadsmcp.TestClock;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.QuotaFixture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

class ReadLoopGuardTest {
    private Instant now = Instant.EPOCH;
    private final TestClock clock = new TestClock(() -> now);
    private final ReadKeys keys = new ReadKeys(true);
    private final ReadKeys.Key key = keys.forSession(null, new CallToolRequest("threads_get_profile", Map.of()));
    private final ReadLoopGuard guard =
            new ReadLoopGuard(new ReadLoopSettings(2, Duration.ofSeconds(30), Duration.ofSeconds(60)), clock);

    private Code error(ReadLoopGuard target, int status) {
        return assertThrows(
                        Failure.class,
                        () -> target.execute(key, () -> {}, () -> {
                            throw QuotaFixture.failure(status);
                        }))
                .problem
                .code();
    }

    private void blocked(ReadLoopGuard target) {
        var failure = assertThrows(
                Failure.class, () -> target.execute(key, () -> fail("owner request"), () -> fail("main request")));
        assertEquals(Code.AGENT_LOOP_DETECTED, failure.problem.code());
    }

    @Test
    void windowExcludesExactBoundaryAndBlockExpiresWithoutExtension() {
        assertEquals(Code.NOT_FOUND, error(guard, 404));
        now = now.plusSeconds(30);
        assertEquals(Code.NOT_FOUND, error(guard, 404));
        now = now.plusSeconds(30).minusNanos(1);
        assertEquals(Code.NOT_FOUND, error(guard, 404));
        blocked(guard);
        now = now.plusSeconds(60).minusNanos(1);
        blocked(guard);
        now = now.plusNanos(1);
        assertEquals(Code.NOT_FOUND, error(guard, 404));
        assertEquals(Code.NOT_FOUND, error(guard, 404));
        blocked(guard);
    }

    @Test
    void customThresholdUsesASlidingWindow() {
        var custom = new ReadLoopGuard(new ReadLoopSettings(3, Duration.ofSeconds(5), Duration.ofSeconds(7)), clock);
        for (int second : new int[] {0, 3, 5, 6}) {
            now = Instant.ofEpochSecond(second);
            assertEquals(Code.INVALID_ARGUMENT, error(custom, 400));
        }
        blocked(custom);
        now = now.plusSeconds(7);
        assertEquals(Code.INVALID_ARGUMENT, error(custom, 400));
    }

    @Test
    void successAndExcludedFailuresBreakTheStreak() {
        for (int status : new int[] {401, 403, 408, 429, 500, 502, 503, 504}) {
            assertEquals(Code.NOT_FOUND, error(guard, 404));
            assertEquals(QuotaFixture.failure(status).problem.code(), error(guard, status));
        }
        assertEquals(Code.NOT_FOUND, error(guard, 404));
        assertEquals("ok", guard.execute(key, () -> {}, () -> "ok"));
        assertEquals(Code.NOT_FOUND, error(guard, 404));
        assertEquals(Code.INVALID_ARGUMENT, error(guard, 400));
        assertEquals(Code.INVALID_ARGUMENT, error(guard, 400));
        blocked(guard);
    }

    @Test
    void excludesOwnerAndLocalFailuresEvenWithTheSameCode() {
        for (int i = 0; i < 3; i++) {
            assertThrows(
                    Failure.class,
                    () -> guard.execute(
                            key,
                            () -> {
                                throw QuotaFixture.failure(400);
                            },
                            () -> fail("unexpected main read")));
            assertThrows(
                    Failure.class,
                    () -> guard.execute(key, () -> {}, () -> {
                        throw new Failure(Code.INVALID_ARGUMENT);
                    }));
        }
        assertEquals(Code.INVALID_ARGUMENT, error(guard, 400));
        assertEquals(Code.INVALID_ARGUMENT, error(guard, 400));
        blocked(guard);
    }

    private ReadKeys.Key post(int id) {
        return keys.forSession(
                null, new CallToolRequest("threads_get_thread", Map.of("threadId", Integer.toString(id))));
    }

    private void missing(ReadKeys.Key post) {
        var failure = assertThrows(
                Failure.class,
                () -> guard.execute(post, () -> {}, () -> {
                    throw QuotaFixture.failure(404);
                }));
        assertEquals(Code.NOT_FOUND, failure.problem.code());
    }

    @Test
    void unrelatedTrafficSweepsExpiredStreaksAndBlocksAndRestartForgetsBoth() {
        missing(post(1));
        missing(key);
        missing(key);
        blocked(guard);
        assertEquals(2, guard.trackedKeys());
        var restarted =
                new ReadLoopGuard(new ReadLoopSettings(2, Duration.ofSeconds(30), Duration.ofSeconds(60)), clock);
        assertEquals(0, restarted.trackedKeys());
        assertEquals(0, restarted.rejectedCalls());
        assertEquals("ok", restarted.execute(key, () -> {}, () -> "ok"));

        now = now.plusSeconds(30);
        guard.execute(post(2), () -> {}, () -> "ok");
        assertEquals(1, guard.trackedKeys());
        blocked(guard);
        now = now.plusSeconds(30);
        guard.execute(post(3), () -> {}, () -> "ok");
        assertEquals(0, guard.trackedKeys());
        assertEquals(2, guard.rejectedCalls());
    }

    @Test
    void pressureEvictsOldestIdleStreakButNeverAnActiveBlock() {
        missing(key);
        missing(key);
        for (int id = 1; id <= 1024; id++) {
            missing(post(id));
        }
        assertEquals(1024, guard.trackedKeys());
        blocked(guard);
        missing(post(1));
        missing(post(1));
        assertThrows(Failure.class, () -> guard.execute(post(1), () -> fail("owner"), () -> fail("read")));
        assertEquals(1024, guard.trackedKeys());
    }

    @Test
    void saturatedBlocksLeaveNewKeysUntrackedUntilSpaceReturns() {
        missing(key);
        missing(key);
        for (int id = 1; id < 1024; id++) {
            missing(post(id));
            missing(post(id));
        }
        for (int i = 0; i < 3; i++) {
            missing(post(1024));
        }
        assertEquals(1024, guard.trackedKeys());
        blocked(guard);
        now = now.plusSeconds(60);
        missing(post(1024));
        assertEquals(1, guard.trackedKeys());
    }

    @Test
    void lateSuccessCannotUndoBlockAndParallelRetriesNeverReachOwnerOrRead() throws Exception {
        var started = new CompletableFuture<Void>();
        var response = new CompletableFuture<String>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var late = pool.submit(() -> guard.execute(key, () -> {}, () -> {
                started.complete(null);
                return response.orTimeout(10, TimeUnit.SECONDS).join();
            }));
            try {
                started.get(5, TimeUnit.SECONDS);
                missing(key);
                missing(key);
                var retries = IntStream.range(0, 32)
                        .mapToObj(i -> pool.submit(() -> blocked(guard)))
                        .toList();
                for (var retry : retries) {
                    retry.get(5, TimeUnit.SECONDS);
                }
                assertEquals(32, guard.rejectedCalls());
            } finally {
                response.complete("ok");
            }
            assertEquals("ok", late.get(5, TimeUnit.SECONDS));
            blocked(guard);
            assertEquals(33, guard.rejectedCalls());
        }
    }

    @Test
    void bindsCustomSettingsWithDefaults() {
        var env = new MockEnvironment()
                .withProperty("threads.loop.threshold", "4")
                .withProperty("threads.loop.block", "2m");
        var settings = Binder.get(env).bindOrCreate("threads.loop", ReadLoopSettings.class);
        assertEquals(4, settings.threshold());
        assertEquals(Duration.ofSeconds(30), settings.window());
        assertEquals(Duration.ofMinutes(2), settings.block());
    }

    @Test
    void rejectsInvalidSettings() {
        var valid = Duration.ofSeconds(1);
        for (int count : new int[] {-1, 0, 1, 101}) {
            assertThrows(IllegalArgumentException.class, () -> new ReadLoopSettings(count, valid, valid));
        }
        for (var delay : new Duration[] {null, Duration.ZERO, Duration.ofNanos(1), Duration.ofDays(2)}) {
            assertThrows(IllegalArgumentException.class, () -> new ReadLoopSettings(2, delay, valid));
            assertThrows(IllegalArgumentException.class, () -> new ReadLoopSettings(2, valid, delay));
        }
    }
}
