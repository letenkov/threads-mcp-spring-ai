package ru.letenkov.threadsmcp.client;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_TIMEOUT;

/** Only the second read runs on a worker. Never reset the deadline after an owner check. */
final class ReadRetry {
    private ReadRetry() {}

    static <T> T execute(long deadline, Function<ReadMetrics.Phase, T> read) {
        try {
            return read.apply(ReadMetrics.Phase.MAIN);
        } catch (Failure first) {
            if (!first.transientGateway || cancelled(deadline)) {
                throw first;
            }
        }

        var retry = new FutureTask<T>(() -> {
            if (cancelled(deadline)) {
                throw new Failure(UPSTREAM_TIMEOUT);
            }
            return read.apply(ReadMetrics.Phase.RETRY);
        });
        Thread.startVirtualThread(retry);
        try {
            T result = retry.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            if (cancelled(deadline)) {
                throw new Failure(UPSTREAM_TIMEOUT);
            }
            return result;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Failure(UPSTREAM_TIMEOUT);
        } catch (TimeoutException expired) {
            throw new Failure(UPSTREAM_TIMEOUT);
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            if (failed.getCause() instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(failed.getCause());
        } finally {
            retry.cancel(true);
        }
    }

    private static boolean cancelled(long deadline) {
        return Thread.currentThread().isInterrupted() || deadline - System.nanoTime() <= 0;
    }
}
