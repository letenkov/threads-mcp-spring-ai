package ru.letenkov.threadsmcp.client;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_TIMEOUT;

/** One monotonic budget shared by the owner check, main GET and optional retry. */
final class ReadDeadline {
    static final ReadDeadline UNBOUNDED = new ReadDeadline();

    private final LongSupplier nanoTime;
    private final long end;
    private volatile boolean cancelled;

    private ReadDeadline() {
        nanoTime = System::nanoTime;
        end = 0;
    }

    ReadDeadline(Duration timeout, LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
        end = nanoTime.getAsLong() + timeout.toNanos();
    }

    void check() {
        remainingNanos();
    }

    long remainingNanos() {
        if (this == UNBOUNDED) {
            return Long.MAX_VALUE;
        }
        long left = end - nanoTime.getAsLong();
        if (left <= 0 || cancelled || Thread.currentThread().isInterrupted()) {
            throw new Failure(UPSTREAM_TIMEOUT);
        }
        return left;
    }

    <T> T await(Supplier<T> operation) {
        if (this == UNBOUNDED) {
            return operation.get();
        }
        check();
        var task = new FutureTask<T>(() -> {
            check();
            return operation.get();
        });
        Thread.startVirtualThread(task);
        try {
            T result = task.get(remainingNanos(), TimeUnit.NANOSECONDS);
            check();
            return result;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Failure(UPSTREAM_TIMEOUT);
        } catch (TimeoutException expired) {
            throw new Failure(UPSTREAM_TIMEOUT);
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof Error error) {
                throw error;
            }
            check();
            if (failed.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw new IllegalStateException(failed.getCause());
        } finally {
            if (!task.isDone()) {
                // A transport may swallow the interrupt. Never allow a late retry.
                cancelled = true;
                task.cancel(true);
            }
        }
    }
}
