package ru.letenkov.threadsmcp.client;

import java.util.function.Function;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

/** Both attempts run on the same deadline-bound worker and reuse the token snapshot. */
final class ReadRetry {
    private ReadRetry() {}

    static <T> T execute(ReadDeadline deadline, Function<ReadMetrics.Phase, T> read) {
        deadline.check();
        try {
            return read.apply(ReadMetrics.Phase.MAIN);
        } catch (Failure first) {
            if (!first.transientGateway) {
                throw first;
            }
            deadline.check();
            try {
                return read.apply(ReadMetrics.Phase.RETRY);
            } catch (MetaQuota.RetryBudgetExhausted skipped) {
                throw first;
            }
        }
    }
}
