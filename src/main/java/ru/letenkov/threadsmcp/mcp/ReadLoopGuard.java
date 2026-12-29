package ru.letenkov.threadsmcp.mcp;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.function.Supplier;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

final class ReadLoopGuard {
    private static final int MAX_ENTRIES = 1024;
    private final ReadLoopSettings settings;
    private final Clock clock;
    private final LinkedHashMap<ReadKeys.Key, State> entries = new LinkedHashMap<>();

    private Instant nextSweep = Instant.MIN;
    private long rejected;

    private static final class State {
        final ArrayDeque<Instant> failures = new ArrayDeque<>();
        Code code;
        Instant blockedUntil;
        int active;
    }

    ReadLoopGuard(ReadLoopSettings settings, Clock clock) {
        this.settings = settings;
        this.clock = clock;
    }

    <T> T execute(ReadKeys.Key key, Runnable verifyOwner, Supplier<T> mainRead) {
        return begin(key, verifyOwner).run(mainRead);
    }

    Ticket begin(ReadKeys.Key key, Runnable verifyOwner) {
        var ticket = new Ticket(key, admit(key));
        try {
            verifyOwner.run();
            return ticket;
        } catch (RuntimeException | Error failure) {
            ticket.finish(null);
            throw failure;
        }
    }

    final class Ticket {
        private final ReadKeys.Key key;
        private final State state;

        private Ticket(ReadKeys.Key key, State state) {
            this.key = key;
            this.state = state;
        }

        <T> T run(Supplier<T> read) {
            Code outcome = null;
            try {
                return read.get();
            } catch (Failure failure) {
                outcome = eligible(failure);
                throw failure;
            } finally {
                finish(outcome);
            }
        }

        private void finish(Code outcome) {
            complete(key, state, outcome, true);
        }

        void detach() {
            complete(key, state, null, false);
        }
    }

    private static Code eligible(Failure failure) {
        if (failure.diagnostic == null || failure.diagnostic.httpStatus() == null) {
            return null;
        }
        int status = failure.diagnostic.httpStatus();
        if (status != 400 && status != 404 && (status < 200 || status >= 300)) {
            return null;
        }
        return switch (failure.problem.code()) {
            case NOT_FOUND, INVALID_ARGUMENT -> failure.problem.code();
            default -> null;
        };
    }

    synchronized long rejectedCalls() {
        return rejected;
    }

    synchronized int trackedKeys() {
        return entries.size();
    }

    // Called under the admission lock. Idle processes need no timer or housekeeping thread.
    private void sweep(Instant now) {
        Instant cutoff = now.minus(settings.window());
        entries.values().removeIf(state -> {
            if (state.blockedUntil != null) {
                return !now.isBefore(state.blockedUntil);
            }
            return state.active == 0 && !state.failures.getLast().isAfter(cutoff);
        });
        nextSweep = now.plusSeconds(1);
    }

    private boolean makeRoom() {
        if (entries.size() < MAX_ENTRIES) {
            return true;
        }
        var states = entries.values().iterator();
        while (states.hasNext()) {
            var candidate = states.next();
            if (candidate.blockedUntil == null && candidate.active == 0) {
                states.remove();
                return true;
            }
        }
        return false;
    }

    private synchronized State admit(ReadKeys.Key key) {
        Instant now = clock.instant();
        if (!now.isBefore(nextSweep) || (entries.size() >= MAX_ENTRIES && !entries.containsKey(key))) {
            sweep(now);
        }
        var state = entries.get(key);
        if (state != null && state.blockedUntil != null) {
            if (now.isBefore(state.blockedUntil)) {
                rejected++;
                throw new Failure(Code.AGENT_LOOP_DETECTED);
            }
            entries.remove(key);
            state = null;
        }
        if (state == null) {
            state = new State();
            // If all slots are protected, this read still uses the shared quota but leaves no history.
            if (makeRoom()) {
                entries.put(key, state);
            }
        }
        state.active++;
        return state;
    }

    private synchronized void complete(ReadKeys.Key key, State state, Code outcome, boolean record) {
        // A late completion cannot change an active block or a new generation of the same key.
        if (entries.get(key) != state || state.blockedUntil != null) {
            return;
        }
        state.active--;
        if (!record) {
            if (state.active == 0 && state.failures.isEmpty()) {
                entries.remove(key);
            }
            return;
        }
        if (outcome != state.code) {
            state.failures.clear();
            state.code = outcome;
        }
        if (outcome == null) {
            if (state.active == 0) {
                entries.remove(key);
            }
            return;
        }
        Instant now = clock.instant();
        Instant cutoff = now.minus(settings.window());
        while (!state.failures.isEmpty() && !state.failures.getFirst().isAfter(cutoff)) {
            state.failures.removeFirst();
        }
        state.failures.addLast(now);
        if (state.failures.size() >= settings.threshold()) {
            state.blockedUntil = now.plus(settings.block());
            state.failures.clear();
        }
    }
}
