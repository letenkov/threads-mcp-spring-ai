package ru.letenkov.threadsmcp.client;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

import ru.letenkov.threadsmcp.token.ImageJournal;
import ru.letenkov.threadsmcp.token.ImageJournal.Phase;

import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static ru.letenkov.threadsmcp.client.ImagePublication.Cleanup.CONFIRMED;
import static ru.letenkov.threadsmcp.client.ImagePublication.Cleanup.NOT_NEEDED;
import static ru.letenkov.threadsmcp.client.ImagePublication.Cleanup.RETAINED;
import static ru.letenkov.threadsmcp.client.ImagePublication.Cleanup.UNKNOWN;
import static ru.letenkov.threadsmcp.client.ImagePublication.Stage.CLEANUP;
import static ru.letenkov.threadsmcp.client.ImagePublication.Stage.COMPLETE;
import static ru.letenkov.threadsmcp.client.ImagePublication.Stage.CREATE;
import static ru.letenkov.threadsmcp.client.ImagePublication.Stage.FACEBOOK_PAGE;
import static ru.letenkov.threadsmcp.client.ImagePublication.Stage.PUBLISH;
import static ru.letenkov.threadsmcp.client.ImagePublication.Stage.RECHECK;
import static ru.letenkov.threadsmcp.client.ImagePublication.Stage.SOURCE;
import static ru.letenkov.threadsmcp.client.ImagePublication.Stage.STATUS;
import static ru.letenkov.threadsmcp.client.ImagePublication.Stage.THREADS_PROFILE;
import static ru.letenkov.threadsmcp.client.ImagePublication.Stage.UPLOAD;
import static ru.letenkov.threadsmcp.client.ImagePublication.Stage.VERIFY;

/** One synchronous operation, durable checkpoints and no deferred work. */
public final class ImagePublication {
    public enum Stage {
        THREADS_PROFILE,
        FACEBOOK_PAGE,
        UPLOAD,
        SOURCE,
        CREATE,
        STATUS,
        PUBLISH,
        VERIFY,
        CLEANUP,
        RECHECK,
        COMPLETE
    }

    public enum Cleanup {
        NOT_NEEDED,
        RETAINED,
        UNKNOWN,
        CONFIRMED
    }

    public enum Outcome {
        NOT_STARTED,
        UNKNOWN,
        CONFIRMED
    }

    /** Borrows the approved PNG until execute returns. DesktopImages clears the buffer. */
    public record Input(byte[] png, int width, int height, String caption, Predicate<byte[]> matches) {
        @Override
        public String toString() {
            return "ImagePublication.Input[redacted]";
        }

        private void verify(byte[] received) {
            if (!matches.test(received)) {
                throw ImageDiagnostic.rejectedImage(ImageDiagnostic.Reason.PIXELS_MISMATCH);
            }
        }
    }

    public record Timing(
            long elapsedMs,
            Map<String, Long> stageMs,
            String lastRequest,
            long lastRequestMs,
            long remainingAtRequestMs,
            boolean retriedTls) {}

    public record Result(
            String operationId,
            Stage stage,
            Outcome publication,
            Cleanup cleanup,
            boolean verified,
            boolean rechecked,
            int statusReads,
            String postId,
            ImageDiagnostic diagnostic,
            Timing timing) {
        public boolean complete() {
            return stage == COMPLETE;
        }

        Result withoutPostId() {
            return new Result(
                    operationId,
                    stage,
                    publication,
                    cleanup,
                    verified,
                    rechecked,
                    statusReads,
                    null,
                    diagnostic,
                    timing);
        }
    }

    private static final long PAUSE = Duration.ofSeconds(1).toNanos();
    private ImageJournal.Operation operation;
    private final String account;
    private final Runnable permission;
    private final ImageBudget budget;
    private final Map<String, Long> stageMs = new LinkedHashMap<>();
    private long stageStart;
    private long lastRequestMs;
    private long remainingAtRequestMs;
    private String lastRequest;
    private boolean usedRetry;
    private final ImageApi api;
    private final ImageExchange wire;
    private String postId;
    private Stage stage = THREADS_PROFILE;
    private Cleanup cleanup = NOT_NEEDED;
    private Outcome publication = Outcome.NOT_STARTED;
    private boolean verified;
    private boolean rechecked;
    private boolean used;
    private boolean sourceOwned;
    private boolean terminalFailure;
    private int reads;

    ImagePublication(ImageExchange wire, String page, String account, Runnable permission, LongSupplier clock) {
        this(wire, page, account, permission, new ImageBudget(clock));
    }

    ImagePublication(ImageExchange wire, String page, String account, Runnable permission, ImageBudget budget) {
        this.wire = wire;
        this.account = account;
        this.permission = permission;
        this.budget = budget;
        this.stageStart = budget.now();
        api = new ImageApi(new PublicationExchange(), page, account, this::check);
    }

    synchronized Result execute(ImageJournal journal, Input input) {
        if (used) {
            throw new IllegalStateException();
        }
        used = true;
        return journal.execute(account, input.caption(), input.png(), reservation -> {
            operation = reservation;
            return perform(input);
        });
    }

    private Result perform(Input input) {
        ImageDiagnostic diagnostic = null;
        try {
            verifyIdentities();
            uploadTemporaryImage(input.png());
            verifySource(input);
            createContainer(input.caption());
            awaitContainer();
            publish();
            verifyPublication(input);
            cleanup();
            recheckPublication(input);
        } catch (RuntimeException stopped) {
            diagnostic = ImageDiagnostic.from(stopped);
            discardIfSafe();
        }
        return new Result(
                operation.id(), stage, publication, cleanup, verified, rechecked, reads, postId, diagnostic, timing());
    }

    private void verifyIdentities() {
        api.profile();
        enter(FACEBOOK_PAGE);
        api.page();
    }

    private void uploadTemporaryImage(byte[] png) {
        enter(UPLOAD);
        operation.advance(Phase.UPLOADING, null);
        cleanup = UNKNOWN;
        String photo = api.upload(png);
        operation.advance(Phase.UPLOADED, photo);
        cleanup = RETAINED;
    }

    private void verifySource(Input input) {
        enter(SOURCE);
        api.inspectSource();
        sourceOwned = true;
        input.verify(api.source(input.width(), input.height()));
    }

    private void createContainer(String caption) {
        enter(CREATE);
        api.profile();
        operation.advance(Phase.CREATING, null);
        operation.advance(Phase.CREATED, api.create(caption));
    }

    private void awaitContainer() {
        enter(STATUS);
        for (int attempt = 0; attempt < 4; attempt++) {
            if (attempt > 0) {
                wire.pause();
            }
            reads++;
            String status = api.status();
            check();
            if ("FINISHED".equals(status)) {
                return;
            }
            if (!"IN_PROGRESS".equals(status)) {
                if (!"ERROR".equals(status) && !"EXPIRED".equals(status)) {
                    publication = Outcome.UNKNOWN;
                    operation.advance(Phase.UNCERTAIN, null);
                } else {
                    terminalFailure = true;
                }
                break;
            }
        }
        throw new IllegalStateException();
    }

    private void publish() {
        api.profile();
        check();
        enter(PUBLISH);
        operation.advance(Phase.PUBLISHING, null);
        // A lost response must never trigger another POST or automatic source deletion.
        publication = Outcome.UNKNOWN;
        postId = api.publish();
        publication = Outcome.CONFIRMED;
        operation.advance(Phase.PUBLISHED, postId);
    }

    private void verifyPublication(Input input) {
        enter(VERIFY);
        checkPublishedImage(input);
        verified = true;
        operation.advance(Phase.VERIFIED, null);
    }

    private void cleanup() {
        enter(CLEANUP);
        removeTemporaryImage();
    }

    private void recheckPublication(Input input) {
        enter(RECHECK);
        checkPublishedImage(input);
        operation.advance(Phase.COMPLETE, null);
        rechecked = true;
        enter(COMPLETE);
    }

    private void checkPublishedImage(Input input) {
        api.profile();
        input.verify(api.published(input.caption()));
        check();
    }

    private void discardIfSafe() {
        if (!sourceOwned || publication != Outcome.NOT_STARTED || (stage != SOURCE && !terminalFailure)) {
            return;
        }
        try {
            removeTemporaryImage();
        } catch (RuntimeException ignored) {
            // Keep the original diagnostic and the last known cleanup state.
        }
    }

    private void enter(Stage next) {
        long now = budget.now();
        stageMs.put(stage.name(), NANOSECONDS.toMillis(now - stageStart));
        stageStart = now;
        stage = next;
        budget.enter(next, now);
    }

    private Timing timing() {
        long now = budget.now();
        if (stage != COMPLETE) {
            stageMs.put(stage.name(), NANOSECONDS.toMillis(now - stageStart));
        }
        return new Timing(
                NANOSECONDS.toMillis(budget.elapsed(now)),
                Map.copyOf(stageMs),
                lastRequest,
                lastRequestMs,
                remainingAtRequestMs,
                usedRetry);
    }

    // One additional TLS setup per publication, shared by Graph and CDN reads.
    // The standalone connection check uses the unwrapped transport.
    private final class PublicationExchange implements ImageExchange {

        @Override
        public java.util.List<String> resolve(String host) {
            return wire.resolve(host);
        }

        @Override
        public Response exchange(Request request) {
            try {
                return attempt(request);
            } catch (ImageDiagnostic.Stop failure) {
                if (usedRetry
                        || !"GET".equals(request.method())
                        || request.body() != null
                        || failure.diagnostic.reason() != ImageDiagnostic.Reason.TLS_BEFORE_SEND
                        || failure.diagnostic.httpStatus() != null
                        || budget.left() <= PAUSE) {
                    throw failure;
                }
                usedRetry = true;
                check();
                wire.pause();
                check();
                return attempt(request);
            }
        }

        private Response attempt(Request request) {
            long left = budget.remaining();
            long started = budget.now();
            lastRequest = request.step().name();
            remainingAtRequestMs = NANOSECONDS.toMillis(left);
            try {
                return wire.exchange(request);
            } finally {
                lastRequestMs = NANOSECONDS.toMillis(budget.now() - started);
            }
        }
    }

    private void check() {
        operation.check();
        permission.run();
        budget.remaining();
    }

    private void removeTemporaryImage() {
        api.confirmOwner();
        check();
        boolean discard = publication == Outcome.NOT_STARTED;
        operation.advance(discard ? Phase.DISCARDING : Phase.DELETING, null);
        cleanup = UNKNOWN;
        api.delete();
        cleanup = CONFIRMED;
        operation.advance(discard ? Phase.DISCARDED : Phase.DELETED, null);
    }
}
