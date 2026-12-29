package ru.letenkov.threadsmcp.client;

import java.time.Clock;

import tools.jackson.databind.JsonNode;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

/** Shared by sessions of one app credential. Only upstream responses may change this state. */
final class TrendAccess {
    private final Clock clock;
    private final MetaQuota cooldown;
    private Code blocked;

    TrendAccess(Clock clock) {
        this.clock = clock;
        cooldown = new MetaQuota(clock, 0);
    }

    synchronized void check() {
        if (blocked != null) {
            throw new Failure(blocked);
        }
        try {
            cooldown.check();
        } catch (Failure limited) {
            throw limited.forAppRead();
        }
    }

    synchronized void acquire(MetaQuota shared, ReadDeadline deadline) {
        check();
        try {
            shared.acquire(deadline);
        } catch (Failure rejected) {
            throw rejected.forAppRead();
        }
    }

    synchronized Failure rejection(int status, JsonNode body, String retryAfter) {
        var failure = ApiErrorMapper.map(status, body, retryAfter, clock).forAppRead();
        var problem = failure.problem;
        if (problem.code() == Code.RATE_LIMITED) {
            cooldown.pause(problem.retryAfterSeconds());
            return failure;
        }
        if (blocked == null && (problem.code() == Code.NOT_AUTHORIZED || problem.code() == Code.PERMISSION_DENIED)) {
            blocked = problem.code();
        }
        return failure;
    }
}
