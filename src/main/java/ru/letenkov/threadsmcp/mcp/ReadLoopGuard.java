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
        State state = admit(key);
        Code outcome = null;
        try {
            verifyOwner.run();
            try {
                return mainRead.get();
            } catch (Failure failure) {
                outcome = eligible(failure);
                throw failure;
            }
        } finally {
            complete(key, state, outcome);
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

    private synchronized State admit(ReadKeys.Key key) {
        var state = entries.get(key);
        if (state != null && state.blockedUntil != null) {
            if (clock.instant().isBefore(state.blockedUntil)) {
                throw new Failure(Code.AGENT_LOOP_DETECTED);
            }
            entries.remove(key);
            state = null;
        }
        if (state == null) {
            if (entries.size() >= MAX_ENTRIES) {
                entries.pollFirstEntry();
            }
            state = new State();
            entries.put(key, state);
        }
        state.active++;
        return state;
    }

    private synchronized void complete(ReadKeys.Key key, State state, Code outcome) {
        // A late completion cannot change an active block or a new generation of the same key.
        if (entries.get(key) != state || state.blockedUntil != null) {
            return;
        }
        state.active--;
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
