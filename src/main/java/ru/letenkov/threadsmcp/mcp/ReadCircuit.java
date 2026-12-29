package ru.letenkov.threadsmcp.mcp;

import java.util.BitSet;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import tools.jackson.databind.JsonNode;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ThreadsApiClient.ReadGuard;
import ru.letenkov.threadsmcp.client.VerifiedRead;

/** One circuit per MCP tool. Only transitions and the rolling window hold the monitor. */
final class ReadCircuit {
    private enum State {
        CLOSED,
        OPEN,
        HALF_OPEN
    }

    enum Outcome {
        SUCCESS,
        FAILURE,
        EXCLUDED
    }

    private final ReadCircuitSettings settings;
    private final LongSupplier nanoTime;
    private final BitSet failures = new BitSet();
    private State state = State.CLOSED;
    private long generation;
    private long openedAt;
    private int next;
    private int size;
    private int failed;

    ReadCircuit(ReadCircuitSettings settings, LongSupplier nanoTime) {
        this.settings = settings;
        this.nanoTime = nanoTime;
    }

    private long remaining() {
        return settings.openDuration().toNanos() - (nanoTime.getAsLong() - openedAt);
    }

    private Failure rejected() {
        if (state != State.OPEN) {
            return Failure.circuitOpen(null);
        }
        long left = remaining();
        return Failure.circuitOpen(
                left <= 0 ? null : (int) Math.min(Integer.MAX_VALUE, 1 + (left - 1) / 1_000_000_000L));
    }

    synchronized Permit admit() {
        if (state == State.OPEN && remaining() <= 0) {
            state = State.HALF_OPEN;
            generation++;
            return new Permit(generation, true);
        }
        if (state != State.CLOSED) {
            throw rejected();
        }
        return new Permit(generation, false);
    }

    private void record(boolean failure) {
        if (failures.get(next)) {
            failed--;
        }
        failures.set(next, failure);
        if (failure) {
            failed++;
        }
        next = (next + 1) % settings.windowSize();
        if (size < settings.windowSize()) {
            size++;
        }
        if (size >= settings.minimumCalls() && 100L * failed >= (long) settings.failureRatePercent() * size) {
            state = State.OPEN;
            openedAt = nanoTime.getAsLong();
            generation++;
        }
    }

    private void finishProbe(Outcome outcome) {
        generation++;
        if (outcome == Outcome.SUCCESS) {
            state = State.CLOSED;
            failures.clear();
            next = 0;
            size = 0;
            failed = 0;
        } else {
            state = State.OPEN;
            // An excluded probe leaves the previous, already expired pause intact.
            if (outcome == Outcome.FAILURE) {
                openedAt = nanoTime.getAsLong();
            }
        }
    }

    final class Permit {
        private final long issued;
        private final boolean probe;
        private boolean done;

        private Permit(long issued, boolean probe) {
            this.issued = issued;
            this.probe = probe;
        }

        void check() {
            synchronized (ReadCircuit.this) {
                if (done || generation != issued) {
                    throw rejected();
                }
            }
        }

        void complete(Outcome outcome) {
            synchronized (ReadCircuit.this) {
                if (done || generation != issued) {
                    return;
                }
                done = true;
                if (probe) {
                    finishProbe(outcome);
                } else if (outcome != Outcome.EXCLUDED) {
                    record(outcome == Outcome.FAILURE);
                }
            }
        }
    }

    /** Scoped to one MCP call. Admission follows the loop check, completion includes response parsing. */
    final class Call implements ReadGuard {
        private final ReadGuard loop;
        private Permit permit;
        private VerifiedRead verified;
        private boolean transferred;
        private final boolean sharing;

        Call(ReadGuard loop) {
            this(loop, false);
        }

        Call(ReadGuard loop, boolean sharing) {
            this.loop = loop;
            this.sharing = sharing;
        }

        @Override
        public boolean sharing() {
            return sharing;
        }

        @Override
        public void verified(VerifiedRead context) {
            verified = context;
        }

        VerifiedRead context() {
            return verified;
        }

        void transfer() {
            transferred = true;
        }

        @Override
        public JsonNode execute(Runnable verifyOwner, Supplier<JsonNode> mainRead) {
            return loop.execute(
                    () -> {
                        permit = admit();
                        verifyOwner.run();
                    },
                    mainRead);
        }

        @Override
        public void checkDispatch() {
            if (verified != null) {
                verified.check();
            }
            permit.check();
        }

        @Override
        public boolean probe() {
            return permit.probe;
        }

        <T> T measure(Supplier<T> operation) {
            return measure(operation, false);
        }

        <T> T measure(Supplier<T> operation, boolean worker) {
            Outcome outcome = Outcome.EXCLUDED;
            try {
                T result = operation.get();
                outcome = Outcome.SUCCESS;
                return result;
            } catch (Failure failure) {
                if (failure.circuitFailure) {
                    outcome = Outcome.FAILURE;
                }
                throw failure;
            } finally {
                if (permit != null && (worker || !transferred)) {
                    permit.complete(outcome);
                }
            }
        }
    }
}
