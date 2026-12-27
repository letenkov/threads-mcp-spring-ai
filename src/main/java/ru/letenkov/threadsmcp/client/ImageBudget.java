package ru.letenkov.threadsmcp.client;

import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.BUDGET_TIMEOUT;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.INTERRUPTED;

/** One monotonic clock for the workflow, DNS and sockets. No per-request renewal. */
final class ImageBudget {
    private final LongSupplier clock;
    private final long start;
    private long deadline;

    ImageBudget(LongSupplier clock) {
        this.clock = clock;
        start = now();
        deadline = start + TimeUnit.SECONDS.toNanos(30);
    }

    long now() {
        return clock.getAsLong();
    }

    long elapsed(long now) {
        return now - start;
    }

    long left() {
        return deadline - now();
    }

    long remaining() {
        if (Thread.currentThread().isInterrupted()) {
            throw ImageDiagnostic.stop(INTERRUPTED);
        }
        long left = left();
        if (left <= 0) {
            throw ImageDiagnostic.stop(BUDGET_TIMEOUT);
        }
        return left;
    }

    // Only the three forward transitions after a confirmed publication allocate time.
    void enter(ImagePublication.Stage stage, long now) {
        int seconds =
                switch (stage) {
                    case VERIFY, RECHECK -> 15;
                    case CLEANUP -> 20;
                    default -> 0;
                };
        if (seconds > 0) {
            long available = TimeUnit.SECONDS.toNanos(80) - elapsed(now);
            deadline = now + Math.min(available, TimeUnit.SECONDS.toNanos(seconds));
        }
    }
}
