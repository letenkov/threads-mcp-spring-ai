package ru.letenkov.threadsmcp.service;

import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/** One transient store per Desktop session. */
final class ImageDrafts implements AutoCloseable {
    private static final long TTL = Duration.ofMinutes(5).toNanos();

    record Context(String session, String account, String page, String settingsRevision) {
        Context {
            if (session.isBlank() || account.isBlank() || page.isBlank() || settingsRevision.isBlank()) {
                throw new IllegalArgumentException();
            }
        }
    }

    record Preview(UUID id, String caption, byte[] png, long created, String path) {}

    static boolean expired(Preview preview) {
        return System.nanoTime() - preview.created() >= TTL;
    }

    private final LocalImage reader;
    private final LongSupplier clock;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().factory());
    private ScheduledFuture<?> expiry;
    private Preview pending;
    private Context owner;
    private long started;

    ImageDrafts(LocalImage reader, LongSupplier clock) {
        this.reader = reader;
        this.clock = clock;
    }

    synchronized Preview prepare(Context context, String path, String caption, Predicate<String> consent)
            throws IOException {
        discard();
        if (context == null || timer.isShutdown()) {
            throw new IOException("IMAGE_UNAVAILABLE");
        }
        PublishingService.validateCaption(caption);
        byte[] png = reader.prepare(path, consent);
        UUID id = UUID.randomUUID();
        started = clock.getAsLong();
        owner = context;
        pending = new Preview(id, caption, png, started, path);
        expiry = timer.schedule(() -> expire(id), TTL, TimeUnit.NANOSECONDS);
        return new Preview(id, caption, png.clone(), started, path);
    }

    private synchronized void expire(UUID id) {
        if (pending != null && pending.id().equals(id)) {
            discard();
        }
    }

    // Local handoff only. The caller must discard on cancellation or a settings change.
    synchronized Preview take(Context context, UUID id) throws IOException {
        if (pending == null) {
            throw new IOException("INVALID_DRAFT");
        }
        try {
            if (!owner.equals(context) || !pending.id().equals(id) || clock.getAsLong() - started >= TTL) {
                throw new IOException("INVALID_DRAFT");
            }
            return new Preview(id, pending.caption(), pending.png().clone(), started, pending.path());
        } finally {
            discard();
        }
    }

    synchronized void discard() {
        if (expiry != null) {
            expiry.cancel(false);
        }
        if (pending != null) {
            Arrays.fill(pending.png(), (byte) 0);
        }
        expiry = null;
        pending = null;
        owner = null;
    }

    @Override
    public synchronized void close() {
        discard();
        timer.shutdownNow();
    }
}
