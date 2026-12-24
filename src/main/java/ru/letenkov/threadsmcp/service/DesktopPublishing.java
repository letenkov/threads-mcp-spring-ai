package ru.letenkov.threadsmcp.service;

import java.net.URI;
import java.time.Instant;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.token.DesktopImport.Operation;
import ru.letenkov.threadsmcp.token.DesktopImport.Permissions;
import ru.letenkov.threadsmcp.token.PublishJournal;
import ru.letenkov.threadsmcp.token.PublishJournal.Entry;
import ru.letenkov.threadsmcp.token.PublishJournal.Session;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.*;
import static ru.letenkov.threadsmcp.token.PublishJournal.State.*;

/** No production bean in P3. Only the fixture server supplies this dependency. */
public final class DesktopPublishing {
    private final ThreadsApiClient client;
    private final Permissions permissions;
    private final PublishJournal journal;

    DesktopPublishing(ThreadsApiClient client, Permissions permissions, PublishJournal journal) {
        this.client = client;
        this.permissions = permissions;
        this.journal = journal;
    }

    @FunctionalInterface
    public interface Confirmation {
        boolean request(String username, String text);
    }

    public record Result(Code code, boolean retryable, String operationId, String containerId,
                         String postId, Instant repeatAfter, String permalink) {}

    private void checkPermission() {
        if (!permissions.allows(Operation.POST)) throw new Failure(WRITE_DISABLED);
        if (Thread.currentThread().isInterrupted()) throw new Failure(CANCELLED);
    }

    public Result create(String text, Confirmation confirmation) {
        try {
            checkPermission();
            PublishingService.validateText(text);
            var pinned = client.forDesktopPost(this::checkPermission);
            var owner = pinned.profile();
            if (!owner.username().matches("[A-Za-z0-9._]{1,64}")) throw new Failure(PERMISSION_DENIED);
            var key = PublishJournal.fingerprint(owner.id(), text);
            Entry existing = journal.locked(session -> session.find(key));
            if (existing != null) return duplicate(existing);
            if (!confirmation.request(owner.username(), text)) throw new Failure(NOT_CONFIRMED);
            checkPermission();
            var result = journal.locked(session -> {
                var match = session.find(key);
                if (match != null) return duplicate(match);
                if (!owner.username().equals(pinned.profile().username())) throw new Failure(PERMISSION_DENIED);
                return send(session, pinned, key, text);
            });
            if (result.code != null) return result;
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
                ? new Result(ALREADY_PUBLISHED, false, entry.operationId(), entry.containerId(),
                        entry.postId(), entry.repeatAfter(), null)
                : new Result(PUBLISH_OUTCOME_UNKNOWN, false, entry.operationId(), entry.containerId(), null, null, null);
    }

    private static Result send(Session session, ThreadsApiClient pinned, String key, String text) {
        Entry entry = session.begin(key);
        String container = null;
        String post = null;
        try {
            var guarded = pinned.forDesktopPost(session::check);
            container = guarded.createTextContainer(text, null);
            entry = session.update(entry, CREATED, container, null);
            PublishingService.requireReady(guarded.containerStatus(container));
            guarded.profile();
            entry = session.update(entry, PUBLISHING, container, null);
            post = guarded.publishContainer(container);
            session.update(entry, PUBLISHED, container, post);
            return new Result(null, false, entry.operationId(), container, post, null, null);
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
            return new Result(code, false, entry.operationId(), container, post, null, null);
        }
    }
}
