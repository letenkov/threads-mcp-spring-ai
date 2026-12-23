package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/** Local v2 election only. No Spring lifecycle or upstream requests. */
final class RenewalCoordinator implements AutoCloseable {
    enum Role { READER, WRITER }

    private final TokenLock maintenance;
    private final FileTokenStore store;
    private final RenewalReader reader;
    private final Clock clock;
    private final ManagedTokenProvider.Shared tokens;
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1,
            Thread.ofPlatform().daemon().name("threads-writer-election").factory());
    private volatile boolean stopping;
    private Role role;

    static RenewalCoordinator open(Path file, String owner, RenewalSnapshot.Policy policy, Clock clock)
            throws IOException {
        try {
            return start(new TokenFile(file, owner), policy, clock);
        } catch (IOException | RuntimeException error) {
            throw new IOException("Cannot start token coordination");
        }
    }

    private static RenewalCoordinator start(TokenFile source, RenewalSnapshot.Policy policy, Clock clock)
            throws IOException {
        var maintenance = TokenLock.maintenance(source, true);
        try {
            var store = new FileTokenStore(source, maintenance);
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
        try (var guard = TokenLock.maintenance(source, false);
             var exclusive = new FileTokenStore(source, guard)) {
            if (!exclusive.tryWriter()) throw new IOException("Writer still active");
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
        if (stopping) return;
        boolean acquired = store.tryWriter();
        // A busy reader poll is local lock I/O only. Never promote from a cached snapshot.
        if (role == null || acquired) {
            var snapshot = reader.load();
            if (snapshot.token().status(clock) != TokenState.Status.UNEXPIRED
                    || snapshot.phase() == RenewalSnapshot.Phase.REAUTHORIZE) {
                throw new IOException("Token requires reauthorization");
            }
        }
        store.checkParticipant(acquired);
        if (acquired) {
            role = Role.WRITER;
            timer.shutdown();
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
                close();
            } catch (IOException ignored) {
                // Already stopped. Never schedule another attempt on a failed channel.
            }
        }
    }

    synchronized Role role() throws IOException {
        if (stopping) throw new IOException("Token coordination stopped");
        try {
            store.checkParticipant(role == Role.WRITER);
            return role;
        } catch (IOException | RuntimeException error) {
            close();
            throw new IOException("Invalid token coordination lock");
        }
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
        if (role() != Role.WRITER) throw new IOException("Writer role required");
        var current = reader.load();
        store.saveRenewal(current, transition.apply(current));
    }

    @Override public void close() throws IOException {
        stopping = true;
        synchronized (this) {
            timer.shutdown();
            try {
                store.close();
            } finally {
                maintenance.close();
            }
        }
    }
}
