package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.function.BiConsumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;

import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.BLOCKED;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.PENDING;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.READY;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.REAUTHORIZE;
import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.RETRY_AT;

/** One writer's local schedule. Only the persisted snapshot survives a handoff. */
final class SharedRenewal {
    private static final Logger LOG = LoggerFactory.getLogger(SharedRenewal.class);
    private final RenewalCoordinator session;
    private final ThreadsApiClient client;
    private final Clock clock;
    private final BiConsumer<Instant, Runnable> schedule;
    private boolean stopped;

    SharedRenewal(
            RenewalCoordinator session, ThreadsApiClient client, Clock clock, BiConsumer<Instant, Runnable> schedule) {
        this.session = session;
        this.client = client;
        this.clock = clock;
        this.schedule = schedule;
    }

    void start() {
        schedule.accept(clock.instant(), this::run);
    }

    synchronized void stop() {
        stopped = true;
    }

    private synchronized void run() {
        if (stopped) {
            return;
        }
        try {
            if (session.role() != RenewalCoordinator.Role.WRITER) {
                return;
            }
            var state = session.snapshot();
            try {
                check(state);
            } catch (IOException uncertain) {
                if (session.stopping()) {
                    return;
                }
                // A failed move can still have committed. Never infer the next state from memory.
                LOG.warn("Token update unconfirmed. Rechecking stored state");
            }
            var stored = session.snapshot();
            if (stored.phase() != REAUTHORIZE && stored.token().status(clock) == TokenState.Status.EXPIRED) {
                session.commit(stored, stored.withPhase(REAUTHORIZE));
                return;
            }
            Instant next = nextCheck(stored);
            if (next != null) {
                schedule.accept(next, this::run);
            }
        } catch (IOException | RuntimeException failure) {
            stopped = true;
            if (!session.stopping()) {
                LOG.warn("Shared token renewal stopped. Check local token storage and session");
            }
        }
    }

    private Instant nextCheck(RenewalSnapshot state) {
        if (state.phase() == REAUTHORIZE) {
            return null;
        }
        Instant now = clock.instant();
        Instant expiry = state.token().expiresAt();
        if (expiry != null && !expiry.isAfter(now)) {
            return null;
        }
        if (state.phase() == BLOCKED || state.phase() == PENDING) {
            return expiry;
        }
        Instant next = now.plus(state.policy().checkInterval());
        Instant due = dueAt(state);
        if (due != null && due.isAfter(now) && due.isBefore(next)) {
            next = due;
        }
        return expiry == null || next.isBefore(expiry) ? next : expiry;
    }

    private static Instant dueAt(RenewalSnapshot state) {
        var due = state.importedAt() == null
                ? TokenLifecycleService.dueAt(state.token(), state.policy().thresholdDays())
                : state.importedAt().plus(java.time.Duration.ofDays(1));
        if (due != null && state.retryAt() != null && state.retryAt().isAfter(due)) {
            return state.retryAt();
        }
        return due;
    }

    private void check(RenewalSnapshot state) throws IOException {
        if (state.phase() == REAUTHORIZE) {
            return;
        }
        if (session.isRejected(state) || state.token().status(clock) == TokenState.Status.EXPIRED) {
            session.commit(state, state.withPhase(REAUTHORIZE));
            return;
        }
        if (state.phase() == PENDING) {
            // An earlier attempt may already have reached Meta, even if the previous JVM crashed.
            session.commit(state, state.withPhase(BLOCKED));
            return;
        }
        if (state.phase() == BLOCKED) {
            return;
        }
        var due = dueAt(state);
        if (due == null || clock.instant().isBefore(due)) {
            return;
        }

        // Verify the source through the same provider as readers before recording an intent.
        try {
            if (!session.tokens().verifies(state)) {
                return;
            }
        } catch (Failure unavailable) {
            return;
        }
        var pending = state.withPhase(PENDING);
        session.commit(state, pending);
        if (!pending.equals(session.snapshot()) || session.isRejected(pending)) {
            return;
        }
        var result = refresh(pending);
        if (result.phase() == READY) {
            session.tokens().commitVerified(pending, result);
        } else {
            session.commit(pending, result);
        }
    }

    private RenewalSnapshot refresh(RenewalSnapshot pending) throws IOException {
        TokenState replacement;
        try {
            replacement = pending.importedAt() == null
                    ? client.refreshLongLivedToken(pending.token())
                    : client.refreshImportedToken(pending.token(), pending.importedAt());
        } catch (Failure refusal) {
            if (refusal.problem.code() == Code.NOT_AUTHORIZED) {
                return pending.withPhase(REAUTHORIZE);
            }
            if (refusal.problem.code() == Code.RATE_LIMITED && pending.failures() < Integer.MAX_VALUE) {
                int failures = pending.failures() + 1;
                var delay = TokenLifecycleService.retryDelay(
                        failures, pending.policy().checkInterval(), refusal.problem.retryAfterSeconds());
                return new RenewalSnapshot(
                        pending.token(),
                        pending.generation(),
                        pending.policy(),
                        RETRY_AT,
                        clock.instant().plus(delay),
                        failures,
                        pending.importedAt());
            }
            // A timeout, malformed response or server error is not a confirmed refusal.
            return pending.withPhase(BLOCKED);
        }

        if (!pending.equals(session.snapshot()) || session.isRejected(pending)) {
            throw TokenFile.invalid();
        }
        try {
            replacement = session.tokens().verifyCandidate(replacement);
        } catch (Failure candidateFailure) {
            return pending.withPhase(BLOCKED);
        }
        if (replacement.status(clock) != TokenState.Status.UNEXPIRED
                || replacement.accessToken().equals(pending.token().accessToken())
                || pending.generation() == Long.MAX_VALUE) {
            return pending.withPhase(BLOCKED);
        }
        return new RenewalSnapshot(replacement, pending.generation() + 1, pending.policy(), READY, null, 0);
    }
}
