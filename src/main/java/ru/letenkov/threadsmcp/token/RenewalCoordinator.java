package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

import ru.letenkov.threadsmcp.client.ThreadsApiClient;

/** Local v2 session. Election and optional renewal use independent deadlines. */
final class RenewalCoordinator implements AutoCloseable {
    enum Role {
        READER,
        WRITER
    }

    private final TokenLock maintenance;
    private final FileTokenStore store;
    private final RenewalReader reader;
    private final Clock clock;
    private final ManagedTokenProvider.Shared tokens;
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(
            1, Thread.ofPlatform().daemon().name("threads-writer-election").factory());
    private volatile boolean stopping;
    private Role role;
    private SharedRenewal renewal;
    private long rejectedGeneration;

    static RenewalCoordinator open(Path file, String owner, RenewalSnapshot.Policy policy, Clock clock)
            throws IOException {
        return open(file, owner, policy, clock, FileTokenStore.ATOMIC);
    }

    static RenewalCoordinator open(
            Path file, String owner, RenewalSnapshot.Policy policy, Clock clock, FileTokenStore.Replace replace)
            throws IOException {
        try {
            return start(new TokenFile(file, owner), policy, clock, replace);
        } catch (IOException | RuntimeException error) {
            throw new IOException("Cannot start token coordination");
        }
    }

    private static RenewalCoordinator start(
            TokenFile source, RenewalSnapshot.Policy policy, Clock clock, FileTokenStore.Replace replace)
            throws IOException {
        var maintenance = TokenLock.maintenance(source, true);
        try {
            var store = new FileTokenStore(source, maintenance, replace);
            try {
                var session = new RenewalCoordinator(maintenance, store, new RenewalReader(source, policy), clock);
                session.elect();
                return session;
            } catch (IOException | RuntimeException error) {
                store.close();
                throw error;
            }
        } catch (IOException | RuntimeException error) {
            maintenance.close();
            throw error;
        }
    }

    @FunctionalInterface
    interface Maintenance {
        void run(FileTokenStore exclusive) throws IOException;
    }

    static void maintain(TokenFile source, Maintenance operation) throws IOException {
        maintain(source, FileTokenStore.ATOMIC, operation);
    }

    static void maintain(TokenFile source, FileTokenStore.Replace replace, Maintenance operation) throws IOException {
        try (var guard = TokenLock.maintenance(source, false);
                var exclusive = new FileTokenStore(source, guard, replace)) {
            if (!exclusive.tryWriter()) {
                throw new IOException("Writer still active");
            }
            exclusive.checkParticipant(true);
            operation.run(exclusive);
        }
    }

    private RenewalCoordinator(TokenLock maintenance, FileTokenStore store, RenewalReader reader, Clock clock) {
        this.clock = clock;
        this.maintenance = maintenance;
        this.store = store;
        this.reader = reader;
        this.tokens = new ManagedTokenProvider.Shared(this, reader.ownerId(), clock);
        timer.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    private synchronized void elect() throws IOException {
        if (stopping) {
            return;
        }
        boolean acquired = store.tryWriter();
        // A busy reader poll is local lock I/O only. Never promote from a cached snapshot.
        if (role == null || acquired) {
            var snapshot = reader.load();
            if (acquired
                    && snapshot.phase() != RenewalSnapshot.Phase.REAUTHORIZE
                    && (snapshot.token().status(clock) == TokenState.Status.EXPIRED
                            || snapshot.generation() == rejectedGeneration)) {
                store.saveRenewal(snapshot, snapshot.withPhase(RenewalSnapshot.Phase.REAUTHORIZE));
                throw new IOException("Token requires reauthorization");
            }
            if (!snapshot.usable(clock) || snapshot.phase() == RenewalSnapshot.Phase.REAUTHORIZE) {
                throw new IOException("Token requires reauthorization");
            }
        }
        store.checkParticipant(acquired);
        if (acquired) {
            role = Role.WRITER;
            if (renewal != null) {
                renewal.start();
            }
        } else {
            role = Role.READER;
            timer.schedule(this::retry, ThreadLocalRandom.current().nextLong(2000, 5001), TimeUnit.MILLISECONDS);
        }
    }

    private synchronized void retry() {
        try {
            elect();
        } catch (IOException | RuntimeException error) {
            try {
                release();
            } catch (IOException ignored) {
                // Already stopped. Never schedule another attempt on a failed channel.
            }
        }
    }

    synchronized Role role() throws IOException {
        if (stopping) {
            throw new IOException("Token coordination stopped");
        }
        try {
            store.checkParticipant(role == Role.WRITER);
            return role;
        } catch (IOException | RuntimeException error) {
            release();
            throw new IOException("Invalid token coordination lock");
        }
    }

    void startRenewal(ThreadsApiClient client) throws IOException {
        startRenewal(
                client,
                (at, task) -> timer.schedule(
                        task, Math.max(0, Duration.between(clock.instant(), at).toMillis()), TimeUnit.MILLISECONDS));
    }

    void startRenewal(ThreadsApiClient client, BiConsumer<Instant, Runnable> schedule) throws IOException {
        tokens.start(client);
        synchronized (this) {
            renewal = new SharedRenewal(this, client, clock, schedule);
            if (role() == Role.WRITER) {
                renewal.start();
            }
        }
    }

    synchronized void reject(long generation) {
        if (renewal == null || stopping) {
            return;
        }
        rejectedGeneration = generation;
        if (role != Role.WRITER) {
            return;
        }
        try {
            var current = snapshot();
            if (current.generation() == generation && current.phase() != RenewalSnapshot.Phase.REAUTHORIZE) {
                commit(current, current.withPhase(RenewalSnapshot.Phase.REAUTHORIZE));
            }
        } catch (IOException ignored) {
            // Local rejection remains in force even if the disk is unavailable.
        }
    }

    synchronized boolean isRejected(RenewalSnapshot state) {
        return state.generation() == rejectedGeneration;
    }

    synchronized void commit(RenewalSnapshot expected, RenewalSnapshot next) throws IOException {
        if (role() != Role.WRITER) {
            throw new IOException("Writer role required");
        }
        if (isRejected(expected) && next.phase() != RenewalSnapshot.Phase.REAUTHORIZE) {
            throw TokenFile.invalid();
        }
        if (next.phase() == RenewalSnapshot.Phase.REAUTHORIZE) {
            rejectedGeneration = expected.generation();
        }
        store.saveRenewal(expected, next);
    }

    ManagedTokenProvider.Shared tokens() {
        return tokens;
    }

    synchronized RenewalSnapshot snapshot() throws IOException {
        role();
        return reader.load();
    }

    @FunctionalInterface
    interface Transition {
        RenewalSnapshot apply(RenewalSnapshot current) throws IOException;
    }

    // Serialize a writer step with shutdown. Never expose the store to a scheduled task.
    synchronized void update(Transition transition) throws IOException {
        if (role() != Role.WRITER) {
            throw new IOException("Writer role required");
        }
        var current = reader.load();
        store.saveRenewal(current, transition.apply(current));
    }

    boolean stopping() {
        return stopping;
    }

    @Override
    public void close() throws IOException {
        stopping = true;
        SharedRenewal active;
        synchronized (this) {
            active = renewal;
        }
        // Never hold the session monitor while waiting for the network operation.
        if (active != null) {
            active.stop();
        }
        release();
    }

    private synchronized void release() throws IOException {
        stopping = true;
        timer.shutdown();
        try {
            store.close();
        } finally {
            maintenance.close();
        }
    }
}
