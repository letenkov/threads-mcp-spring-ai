package ru.letenkov.threadsmcp.mcp;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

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
    private final ReadKeys.Key key =
            new ReadKeys(true).forSession(null, new CallToolRequest("threads_get_profile", Map.of()));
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
