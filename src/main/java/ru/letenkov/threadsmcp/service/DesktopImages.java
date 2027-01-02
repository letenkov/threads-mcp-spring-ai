package ru.letenkov.threadsmcp.service;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ImagePublication;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.token.ImageJournal;
import ru.letenkov.threadsmcp.token.ImageSettings;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.FORM_UNAVAILABLE;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.INVALID_DRAFT;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.WRITE_DISABLED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.ImageReason.UNAVAILABLE;

/** The mode and credentials are pinned at startup and checked throughout each operation. */
public final class DesktopImages implements AutoCloseable {
    public record Details(
            String draftId,
            String account,
            String page,
            String path,
            String text,
            int width,
            int height,
            int sizeBytes) {}

    public record Preview(Details details, String png) {}

    private final Supplier<ImageSettings> current;
    private final ImageSettings startup;
    private final ImageJournal journal;
    private final ThreadsApiClient client;
    private final ImageDrafts drafts;
    private boolean revoked;

    DesktopImages(Supplier<ImageSettings> current, ImageJournal journal, ThreadsApiClient client) {
        this.client = client;
        this.current = current;
        startup = current.get();
        this.journal = live() ? journal.publications() : journal;
        drafts = startup == null
                ? null
                : new ImageDrafts(new LocalImage(startup.directory(), System::nanoTime), System::nanoTime);
    }

    public boolean live() {
        return startup != null && startup.live();
    }

    public boolean registered() {
        return startup != null;
    }

    private void check() {
        if (startup == null || revoked || !startup.equals(current.get())) {
            close();
            throw new Failure(WRITE_DISABLED);
        }
    }

    private ImageDrafts.Context context(String session) {
        check();
        if (session == null || session.isBlank()) {
            throw new Failure(FORM_UNAVAILABLE);
        }
        return new ImageDrafts.Context(session, startup.account(), startup.page(), startup.revision());
    }

    private Details details(ImageDrafts.Preview snapshot) {
        var bytes = ByteBuffer.wrap(snapshot.png());
        return new Details(
                snapshot.id().toString(),
                startup.account(),
                startup.page(),
                snapshot.path(),
                snapshot.caption(),
                bytes.getInt(16),
                bytes.getInt(20),
                bytes.capacity());
    }

    private void confirm(Runnable prompt) {
        try {
            prompt.run();
        } finally {
            check();
        }
    }

    private static void requireFresh(ImageDrafts.Preview snapshot) {
        if (ImageDrafts.expired(snapshot)) {
            throw new Failure(INVALID_DRAFT);
        }
    }

    public synchronized Preview prepare(String session, String path, String text, Consumer<String> consent) {
        var owner = context(session);
        try {
            var snapshot = drafts.prepare(owner, path, text, file -> {
                confirm(() -> consent.accept(file));
                return true;
            });
            try {
                check();
                return new Preview(details(snapshot), Base64.getEncoder().encodeToString(snapshot.png()));
            } finally {
                Arrays.fill(snapshot.png(), (byte) 0);
            }
        } catch (LocalImage.Rejection rejection) {
            throw Failure.imageUnavailable(rejection.reason);
        } catch (IOException failure) {
            throw Failure.imageUnavailable(UNAVAILABLE);
        }
    }

    public synchronized ImagePublication.Result submit(String session, String id, Consumer<Details> consent) {
        var owner = context(session);
        try {
            UUID key = UUID.fromString(id);
            if (!key.toString().equals(id)) {
                throw new IllegalArgumentException();
            }
            var snapshot = drafts.take(owner, key);
            try {
                var approved = details(snapshot);
                confirm(() -> consent.accept(approved));
                requireFresh(snapshot);
                return PublishingService.submitImage(client, startup, journal, approved, snapshot.png(), () -> {
                    check();
                    requireFresh(snapshot);
                });
            } finally {
                Arrays.fill(snapshot.png(), (byte) 0);
            }
        } catch (IOException | IllegalArgumentException failure) {
            drafts.discard();
            throw new Failure(INVALID_DRAFT);
        }
    }

    @Override
    public synchronized void close() {
        revoked = true;
        if (drafts != null) {
            drafts.close();
        }
    }
}
