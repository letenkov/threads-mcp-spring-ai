package ru.letenkov.threadsmcp.mcp;

import java.util.ArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import tools.jackson.databind.JsonNode;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.VerifiedRead;

/** A bounded list of live exchanges. The monitor protects membership only. */
final class SingleFlight {
    private final SingleFlightSettings settings;
    private final ArrayList<Group> groups = new ArrayList<>();

    SingleFlight(SingleFlightSettings settings) {
        this.settings = settings;
    }

    boolean enabled() {
        return settings.enabled();
    }

    synchronized Lease join(ReadKeys.Key key, VerifiedRead context, Supplier<JsonNode> operation) {
        for (var group : groups) {
            if (group.key.equals(key) && group.owner.sameGeneration(context)) {
                if (group.waiters >= settings.maxWaitersPerKey()) {
                    throw new Failure(Code.CONCURRENCY_LIMIT_EXCEEDED);
                }
                group.waiters++;
                return new Lease(group, context, false);
            }
        }
        if (groups.size() >= settings.maxKeys()) {
            throw new Failure(Code.CONCURRENCY_LIMIT_EXCEEDED);
        }
        var group = new Group(key, context, operation);
        groups.add(group);
        return new Lease(group, context, true);
    }

    private synchronized void remove(Group group) {
        groups.remove(group);
    }

    private final class Group {
        private final ReadKeys.Key key;
        private final VerifiedRead owner;
        private final FutureTask<JsonNode> task;
        private final Thread worker;
        private boolean leaderPresent = true;
        private int waiters;

        Group(ReadKeys.Key key, VerifiedRead owner, Supplier<JsonNode> operation) {
            this.key = key;
            this.owner = owner;
            task = new FutureTask<>(() -> {
                try {
                    return operation.get();
                } finally {
                    // Stop accepting new participants before publishing a completed result.
                    remove(this);
                }
            });
            worker = Thread.ofVirtual().unstarted(task);
        }
    }

    final class Lease {
        private final Group group;
        private final VerifiedRead context;
        private final boolean leader;

        private Lease(Group group, VerifiedRead context, boolean leader) {
            this.group = group;
            this.context = context;
            this.leader = leader;
        }

        boolean leader() {
            return leader;
        }

        JsonNode await() {
            try {
                if (leader) {
                    group.worker.start();
                }
                var result = group.task.get(context.remainingNanos(), TimeUnit.NANOSECONDS);
                context.check();
                return result.deepCopy();
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new Failure(Code.UPSTREAM_TIMEOUT);
            } catch (TimeoutException stopped) {
                throw new Failure(Code.UPSTREAM_TIMEOUT);
            } catch (ExecutionException failed) {
                if (failed.getCause() instanceof Error error) {
                    throw error;
                }
                context.check();
                if (failed.getCause() instanceof RuntimeException cause) {
                    throw cause;
                }
                throw new IllegalStateException(failed.getCause());
            } finally {
                leave();
            }
        }

        private void leave() {
            boolean cancel;
            synchronized (SingleFlight.this) {
                if (leader) {
                    group.leaderPresent = false;
                } else {
                    group.waiters--;
                }
                cancel = !group.leaderPresent && group.waiters == 0 && groups.remove(group);
            }
            if (cancel) {
                // Let the worker enter its finally blocks even if the last caller left before it ran.
                group.worker.interrupt();
            }
        }
    }
}
