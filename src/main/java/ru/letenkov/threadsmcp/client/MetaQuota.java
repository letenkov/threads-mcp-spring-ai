package ru.letenkov.threadsmcp.client;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.function.Supplier;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.RATE_LIMITED;

/** One quota in the server's single-account client. Never hold the lock during I/O. */
final class MetaQuota {
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private final Clock clock;
    private final int limit;
    private final int retryLimit;
    private final ArrayDeque<Instant> retries = new ArrayDeque<>();
    private final ArrayDeque<Instant> expirations = new ArrayDeque<>();
    private Instant blockedUntil = Instant.MIN;

    MetaQuota(Clock clock, int limit) {
        this(clock, limit, 0);
    }

    MetaQuota(Clock clock, int limit, int retryLimit) {
        if (retryLimit < 0) {
            throw new IllegalArgumentException("max-retries-per-minute must be nonnegative");
        }
        this.retryLimit = retryLimit;
        this.clock = clock;
        this.limit = limit;
    }

    void check() {
        admit(false, ReadDeadline.UNBOUNDED, false);
    }

    void acquire() {
        admit(true, ReadDeadline.UNBOUNDED, false);
    }

    // Spend one shared request without applying the app response to the user cooldown.
    void acquire(ReadDeadline deadline) {
        admit(true, deadline, false);
    }

    private synchronized void admit(boolean consume, ReadDeadline budget, boolean retry) {
        Instant now = clock.instant();
        while (!expirations.isEmpty() && !expirations.getFirst().isAfter(now)) {
            expirations.removeFirst();
        }
        Instant deadline = blockedUntil;
        if (limit > 0 && expirations.size() >= limit && expirations.getFirst().isAfter(deadline)) {
            deadline = expirations.getFirst();
        }
        if (deadline.isAfter(now)) {
            throw Failure.rateLimited(remaining(now, deadline));
        }
        budget.check();
        if (retry) {
            while (!retries.isEmpty() && !retries.getFirst().isAfter(now)) {
                retries.removeFirst();
            }
            if (retries.size() >= retryLimit) {
                throw new RetryBudgetExhausted();
            }
            retries.addLast(now.plus(WINDOW));
        }
        if (consume && limit > 0) {
            expirations.addLast(now.plus(WINDOW));
        }
    }

    private static int remaining(Instant now, Instant deadline) {
        Duration delay = Duration.between(now, deadline);
        return (int) Math.min(Integer.MAX_VALUE, delay.toSeconds() + (delay.getNano() == 0 ? 0 : 1));
    }

    int retryDelay(String header) {
        return RetryAfter.seconds(header, clock);
    }

    synchronized void pause(int seconds) {
        Instant deadline = clock.instant().plusSeconds(seconds);
        if (deadline.isAfter(blockedUntil)) {
            blockedUntil = deadline;
        }
    }

    <T> T dispatch(Supplier<T> request) {
        return dispatch(ReadDeadline.UNBOUNDED, request);
    }

    <T> T dispatch(ReadDeadline budget, Supplier<T> request) {
        return dispatch(budget, false, request);
    }

    static final class RetryBudgetExhausted extends RuntimeException {
        RetryBudgetExhausted() {
            super(null, null, false, false);
        }
    }

    <T> T dispatch(ReadDeadline budget, boolean retry, Supplier<T> request) {
        admit(true, budget, retry);
        try {
            return request.get();
        } catch (Failure failure) {
            if (failure.problem.code() == RATE_LIMITED && failure.problem.retryAfterSeconds() != null) {
                pause(failure.problem.retryAfterSeconds());
            }
            throw failure;
        }
    }
}
