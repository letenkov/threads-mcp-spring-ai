package ru.letenkov.threadsmcp.client;

import java.time.Clock;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

/** Shared by every scoped client of the single-account server. Zero quota means cooldown only. */
record MetaQuotas(MetaQuota threads, MetaQuota tokens, MetaQuota page, Semaphore reads, TrendAccess trends) {
    static final int DEFAULT_READS = 4;
    static final int DEFAULT_RETRIES = 5;

    MetaQuotas(Clock clock) {
        this(clock, DEFAULT_READS);
    }

    MetaQuotas(Clock clock, int maxReads) {
        this(clock, maxReads, DEFAULT_RETRIES);
    }

    MetaQuotas(Clock clock, int maxReads, int maxRetries) {
        this(
                new MetaQuota(clock, 60, maxRetries),
                new MetaQuota(clock, 0),
                new MetaQuota(clock, 0),
                new Semaphore(maxReads),
                new TrendAccess(clock));
        if (maxReads < 1) {
            throw new IllegalArgumentException("max-concurrent-reads must be positive");
        }
    }

    <T> T dispatchThreads(ReadDeadline deadline, Supplier<T> request) {
        return dispatchThreads(deadline, false, request);
    }

    <T> T dispatchThreads(ReadDeadline deadline, boolean retry, Supplier<T> request) {
        // Publication and lifecycle operations have no MCP read deadline.
        if (deadline == ReadDeadline.UNBOUNDED) {
            return threads.dispatch(request);
        }
        return withReadSlot(deadline, () -> threads.dispatch(deadline, retry, request));
    }

    <T> T withReadSlot(ReadDeadline deadline, Supplier<T> request) {
        deadline.check();
        if (!reads.tryAcquire()) {
            throw new Failure(Code.CONCURRENCY_LIMIT_EXCEEDED);
        }
        try {
            return request.get();
        } finally {
            // Only the transport worker can release this slot, even after caller cancellation.
            reads.release();
        }
    }
}
