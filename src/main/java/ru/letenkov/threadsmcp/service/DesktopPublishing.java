package ru.letenkov.threadsmcp.service;

import java.net.URI;
import java.time.Instant;
import java.util.function.Supplier;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Diagnostic;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Stage;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.client.ThreadsApiClient.ReplyTarget;
import ru.letenkov.threadsmcp.token.DesktopImport.Operation;
import ru.letenkov.threadsmcp.token.DesktopImport.Permissions;
import ru.letenkov.threadsmcp.token.PublishJournal;
import ru.letenkov.threadsmcp.token.PublishJournal.Entry;
import ru.letenkov.threadsmcp.token.PublishJournal.Session;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.ALREADY_PUBLISHED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.CANCELLED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.INVALID_ARGUMENT;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.NOT_CONFIRMED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PERMISSION_DENIED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_OUTCOME_UNKNOWN;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_STATE_UNAVAILABLE;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.TARGET_CHANGED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_ERROR;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_TIMEOUT;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.WRITE_DISABLED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Stage.CHECK_CONTAINER_STATUS;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Stage.CREATE_CONTAINER;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Stage.FETCH_PROFILE;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Stage.FETCH_REPLY_TARGET;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Stage.PUBLISH_CONTAINER;
import static ru.letenkov.threadsmcp.token.PublishJournal.State.CREATED;
import static ru.letenkov.threadsmcp.token.PublishJournal.State.PUBLISHED;
import static ru.letenkov.threadsmcp.token.PublishJournal.State.PUBLISHING;
import static ru.letenkov.threadsmcp.token.PublishJournal.State.UNKNOWN;

/** Desktop-only publishing with an explicit confirmation for each operation. */
public final class DesktopPublishing {
    private final ThreadsApiClient client;
    private final Permissions permissions;
    private final PublishJournal journal;

    enum Mode {
        SIMULATION,
        LIVE
    }

    private final Mode mode;
    private final DesktopContainerWait readiness;

    public boolean live() {
        return mode == Mode.LIVE;
    }

    DesktopPublishing(ThreadsApiClient client, Permissions permissions, PublishJournal journal, Mode mode) {
        this(client, permissions, journal, mode, DesktopContainerWait.DEFAULT);
    }

    DesktopPublishing(
            ThreadsApiClient client,
            Permissions permissions,
            PublishJournal journal,
            Mode mode,
            DesktopContainerWait readiness) {
        this.readiness = readiness;
        this.mode = java.util.Objects.requireNonNull(mode);
        this.client = client;
        this.permissions = permissions;
        this.journal = journal;
    }

    @FunctionalInterface
    public interface Confirmation {
        boolean request(String username, ReplyTarget target, String text);
    }

    public record Result(
            Code code,
            boolean retryable,
            String operationId,
            String containerId,
            String postId,
            Instant repeatAfter,
            String permalink,
            @JsonUnwrapped Diagnostic diagnostic) {
        private Result(
                Code code,
                boolean retryable,
                String operationId,
                String containerId,
                String postId,
                Instant repeatAfter,
                String permalink) {
            this(code, retryable, operationId, containerId, postId, repeatAfter, permalink, null);
        }
    }

    private static <T> T at(Stage stage, Supplier<T> request) {
        try {
            return request.get();
        } catch (Failure failure) {
            throw failure.at(stage);
        }
    }

    private void checkPermission(Operation operation) {
        if (!permissions.allows(operation)) {
            throw new Failure(WRITE_DISABLED);
        }
        if (Thread.currentThread().isInterrupted()) {
            throw new Failure(CANCELLED);
        }
    }

    public Result create(String text, Confirmation confirmation) {
        return execute(Operation.POST, null, text, confirmation);
    }

    public Result reply(String threadId, String text, Confirmation confirmation) {
        if (threadId == null || !threadId.matches("[0-9]{1,32}")) {
            throw new Failure(INVALID_ARGUMENT);
        }
        return execute(Operation.REPLY, threadId, text, confirmation);
    }

    private Result execute(Operation operation, String threadId, String text, Confirmation confirmation) {
        try {
            checkPermission(operation);
            PublishingService.validateText(text);
            var pinned = client.forDesktopWrite(() -> checkPermission(operation));
            var owner = at(FETCH_PROFILE, pinned::profile);
            if (!owner.username().matches("[A-Za-z0-9._]{1,64}")) {
                throw new Failure(PERMISSION_DENIED);
            }
            var key = PublishJournal.fingerprint(owner.id(), threadId, text);
            Entry existing = journal.locked(session -> session.find(key));
            if (existing != null) {
                return duplicate(existing);
            }
            var target =
                    operation == Operation.REPLY ? at(FETCH_REPLY_TARGET, () -> pinned.replyTarget(threadId)) : null;
            if (!confirmation.request(owner.username(), target, text)) {
                throw new Failure(NOT_CONFIRMED);
            }
            checkPermission(operation);
            var result = journal.locked(session -> {
                var match = session.find(key);
                if (match != null) {
                    return duplicate(match);
                }
                if (!owner.username().equals(at(FETCH_PROFILE, pinned::profile).username())) {
                    throw new Failure(PERMISSION_DENIED);
                }
                recheck(pinned, target);
                return send(session, pinned, key, owner.username(), target, text);
            });
            if (result.code != null) {
                return result;
            }
            String permalink = null;
            try {
                String url = pinned.thread(result.postId).permalink();
                if (url != null && url.matches("https://(www\\.)?threads\\.(net|com)/[^\\s]+")) {
                    permalink = URI.create(url).toASCIIString();
                }
            } catch (RuntimeException ignored) {
                // Publication is already confirmed. Never repeat a POST to recover a missing link.
            }
            return new Result(null, false, result.operationId, result.containerId, result.postId, null, permalink);
        } catch (Failure failure) {
            throw failure.forWrite(null);
        }
    }

    private static Result duplicate(Entry entry) {
        return entry.state() == PUBLISHED
                ? new Result(
                        ALREADY_PUBLISHED,
                        false,
                        entry.operationId(),
                        entry.containerId(),
                        entry.postId(),
                        entry.repeatAfter(),
                        null)
                : new Result(
                        PUBLISH_OUTCOME_UNKNOWN, false, entry.operationId(), entry.containerId(), null, null, null);
    }

    private static void recheck(ThreadsApiClient client, ReplyTarget target) {
        if (target != null && !target.equals(at(FETCH_REPLY_TARGET, () -> client.replyTarget(target.id())))) {
            throw new Failure(TARGET_CHANGED);
        }
    }

    private Result send(
            Session session, ThreadsApiClient pinned, String key, String username, ReplyTarget target, String text) {
        Entry entry = session.begin(key);
        String container = null;
        String post = null;
        try {
            var guarded = pinned.forDesktopWrite(session::check);
            container =
                    at(CREATE_CONTAINER, () -> guarded.createTextContainer(text, target == null ? null : target.id()));
            entry = session.update(entry, CREATED, container, null);
            String creationId = container;
            try {
                readiness.await(() -> pinned.containerStatus(creationId));
            } catch (Failure failure) {
                throw failure.at(CHECK_CONTAINER_STATUS);
            }
            if (!username.equals(at(FETCH_PROFILE, guarded::profile).username())) {
                throw new Failure(PERMISSION_DENIED);
            }
            recheck(guarded, target);
            entry = session.update(entry, PUBLISHING, container, null);
            post = at(PUBLISH_CONTAINER, () -> guarded.publishContainer(creationId));
            session.update(entry, PUBLISHED, container, post);
            return new Result(null, false, entry.operationId(), container, post, null, null);
        } catch (InterruptedException interrupted) {
            try {
                session.remove(entry);
                return new Result(CANCELLED, false, entry.operationId(), container, null, null, null);
            } finally {
                Thread.currentThread().interrupt();
            }
        } catch (Failure failure) {
            Code code = failure.problem.code();
            if (code != PUBLISH_STATE_UNAVAILABLE) {
                try {
                    if (code == PUBLISH_OUTCOME_UNKNOWN || code == UPSTREAM_ERROR || code == UPSTREAM_TIMEOUT) {
                        session.update(entry, UNKNOWN, container, null);
                        code = PUBLISH_OUTCOME_UNKNOWN;
                    } else {
                        session.remove(entry);
                    }
                } catch (Failure storage) {
                    code = PUBLISH_STATE_UNAVAILABLE;
                }
            }
            return new Result(
                    code,
                    false,
                    entry.operationId(),
                    container,
                    post,
                    null,
                    null,
                    code == PUBLISH_STATE_UNAVAILABLE ? null : failure.diagnostic);
        }
    }
}
