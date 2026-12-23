package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;

import static ru.letenkov.threadsmcp.token.TokenFile.invalid;

/** One v2 generation and the renewal decision that belongs to it. */
record RenewalSnapshot(TokenState token, long generation, Policy policy, Phase phase, Instant retryAt, int failures) {
    enum Phase { READY, PENDING, RETRY_AT, BLOCKED, REAUTHORIZE }

    record Policy(int thresholdDays, Duration checkInterval) {
        Policy {
            if (thresholdDays <= 0 || checkInterval == null || !checkInterval.isPositive()
                    || checkInterval.compareTo(Duration.ofDays(thresholdDays)) >= 0) {
                throw new IllegalArgumentException("Invalid renewal policy");
            }
        }
    }

    RenewalSnapshot {
        if (generation < 1 || policy == null || phase == null || token == null
                || token.kind() != TokenState.Kind.LONG || token.expiresAt() == null
                || (token.issuedAt() == null && token.lastRefreshedAt() == null)
                || failures < 0 || (phase == Phase.RETRY_AT) != (retryAt != null)
                || (phase == Phase.RETRY_AT && failures == 0)
                || (phase != Phase.RETRY_AT && phase != Phase.PENDING && failures != 0)) {
            throw new IllegalArgumentException("Invalid renewal snapshot");
        }
    }

    RenewalSnapshot withPhase(Phase next) {
        return new RenewalSnapshot(token, generation, policy, next, null, next == Phase.PENDING ? failures : 0);
    }

    void checkSuccessor(RenewalSnapshot next) throws IOException {
        if (next == null || !policy.equals(next.policy)) throw invalid();
        if (next.phase == Phase.READY) {
            if (phase != Phase.PENDING || generation == Long.MAX_VALUE || next.generation != generation + 1
                    || token.accessToken().equals(next.token.accessToken())) throw invalid();
            return;
        }
        if (next.generation != generation || !token.equals(next.token)) throw invalid();
        boolean allowed = switch (next.phase) {
            case PENDING -> (phase == Phase.READY || phase == Phase.RETRY_AT) && next.failures == failures;
            case RETRY_AT -> phase == Phase.PENDING && next.failures == (long) failures + 1;
            case BLOCKED -> phase == Phase.PENDING;
            case REAUTHORIZE -> phase != Phase.REAUTHORIZE;
            case READY -> false;
        };
        if (!allowed) throw invalid();
    }

    @Override public String toString() { return "RenewalSnapshot[redacted]"; }
}
