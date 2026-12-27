package ru.letenkov.threadsmcp.service;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.CONTAINER_NOT_READY;

/** Only the status GET runs on the worker. A late response can never initiate a write. */
record DesktopContainerWait(Duration interval, Duration timeout) {
    static final DesktopContainerWait DEFAULT = new DesktopContainerWait(Duration.ofSeconds(2), Duration.ofSeconds(30));

    void await(Supplier<String> readStatus) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        var task = new FutureTask<Void>(() -> {
            while (deadline - System.nanoTime() > 0 && !Thread.currentThread().isInterrupted()) {
                String status = readStatus.get();
                if (!"IN_PROGRESS".equals(status)) {
                    PublishingService.requireReady(status);
                    return null;
                }
                Thread.sleep(interval);
            }
            throw new Failure(CONTAINER_NOT_READY);
        });
        Thread.startVirtualThread(task);
        try {
            task.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            if (deadline - System.nanoTime() <= 0) {
                throw new Failure(CONTAINER_NOT_READY);
            }
        } catch (TimeoutException expired) {
            throw new Failure(CONTAINER_NOT_READY);
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            if (failed.getCause() instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(failed.getCause());
        } finally {
            task.cancel(true);
        }
    }
}
