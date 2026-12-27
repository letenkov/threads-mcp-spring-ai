package ru.letenkov.threadsmcp.mcp;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ElicitFormRequest;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Diagnostic;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Problem;
import ru.letenkov.threadsmcp.client.ThreadsApiClient.ReplyTarget;
import ru.letenkov.threadsmcp.service.DesktopPublishing;
import ru.letenkov.threadsmcp.token.DesktopImport.Operation;
import ru.letenkov.threadsmcp.token.DesktopImport.Permissions;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.CANCELLED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.CONFIRMATION_TIMEOUT;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.DECLINED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.FORM_UNAVAILABLE;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.NOT_CONFIRMED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_BUSY;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.WRITE_DISABLED;

/** Desktop publication remains disabled without an explicit service binding. */
public final class DesktopTools {
    private final Permissions permissions;
    private final Optional<DesktopPublishing> publishing;
    final AtomicBoolean waiting = new AtomicBoolean();

    DesktopTools(Permissions permissions, Optional<DesktopPublishing> publishing) {
        this.permissions = permissions;
        this.publishing = publishing;
    }

    public record Post(DesktopTools tools) {
        @McpTool(
                name = "threads_create_thread",
                description = "Request one Threads post. Requires local permission and "
                        + "explicit form confirmation. Never retry automatically.",
                annotations =
                        @McpTool.McpAnnotations(
                                title = "Publish a Threads post",
                                readOnlyHint = false,
                                destructiveHint = false,
                                idempotentHint = false,
                                openWorldHint = true))
        public CallToolResult create(
                McpSyncServerExchange exchange,
                @McpToolParam(required = true, description = "Exact post text") String text) {
            return tools.execute(exchange, Operation.POST, null, text);
        }
    }

    public record Reply(DesktopTools tools) {
        @McpTool(
                name = "threads_reply_to_thread",
                description = "Request one Threads reply to the exact target ID. Requires local permission and "
                        + "explicit form confirmation. Never retry automatically.",
                annotations =
                        @McpTool.McpAnnotations(
                                title = "Publish a Threads reply",
                                readOnlyHint = false,
                                destructiveHint = false,
                                idempotentHint = false,
                                openWorldHint = true))
        public CallToolResult reply(
                McpSyncServerExchange exchange,
                @McpToolParam(required = true, description = "Numeric ID of the post or reply") String threadId,
                @McpToolParam(required = true, description = "Exact reply text") String text) {
            return tools.execute(exchange, Operation.REPLY, threadId, text);
        }
    }

    private record DesktopProblem(@JsonUnwrapped Problem problem, @JsonUnwrapped Diagnostic diagnostic) {}

    private CallToolResult execute(McpSyncServerExchange exchange, Operation operation, String threadId, String text) {
        try {
            requireForm(exchange, permissions, operation);
            var service = publishing.orElseThrow(() -> new Failure(WRITE_DISABLED));
            if (!waiting.compareAndSet(false, true)) {
                throw new Failure(PUBLISH_BUSY);
            }
            try {
                DesktopPublishing.Confirmation form =
                        (username, target, body) -> confirm(exchange, username, target, body, service.live());
                var value =
                        switch (operation) {
                            case POST -> service.create(text, form);
                            case REPLY -> service.reply(threadId, text, form);
                        };
                return ToolResults.result(value, value.code() != null);
            } finally {
                waiting.set(false);
            }
        } catch (Failure failure) {
            return ToolResults.result(new DesktopProblem(failure.problem, failure.diagnostic), true);
        }
    }

    private static String context(ReplyTarget target) {
        if (target == null) {
            return "Новый пост\nТекст:";
        }
        String action = target.comment() ? "Ответ на комментарий" : "Ответ на пост";
        String relation = target.comment()
                ? "\nИсходный пост: " + target.rootId() + " · Родитель комментария: " + target.parentId()
                : "";
        // Keep untrusted line breaks and quotation marks inside a single quoted value.
        return action + " @" + target.username() + " · ID " + target.id() + relation
                + "\nЧужой текст (цитата): " + JsonMapper.shared().writeValueAsString(target.text())
                + "\n\nВаш ответ на ID " + target.id() + ":";
    }

    private static boolean confirm(
            McpSyncServerExchange exchange, String username, ReplyTarget target, String text, boolean live) {
        String id = UUID.randomUUID().toString();
        String warning = live
                ? "РЕАЛЬНАЯ ПУБЛИКАЦИЯ · После подтверждения текст будет отправлен в Threads."
                : "ТЕСТ · Имитация публикации. В Threads ничего не отправится.";
        String message = warning + "\n"
                + "Аккаунт: @" + username + "\n" + context(target) + "\n" + text
                + "\n\nКонец текста · Номер проверки: " + id;
        var request = ElicitFormRequest.builder(
                        message,
                        Map.of(
                                "type",
                                "object",
                                "required",
                                List.of("confirm"),
                                "additionalProperties",
                                false,
                                "properties",
                                Map.of(
                                        "confirm",
                                        Map.of(
                                                "type",
                                                "boolean",
                                                "title",
                                                live
                                                        ? "Опубликовать этот текст в Threads сейчас"
                                                        : "Подтвердить только эту имитацию"))))
                .build();
        return ask(exchange, request, Map.of("confirm", true));
    }

    static boolean ask(McpSyncServerExchange exchange, ElicitFormRequest request, Map<String, Boolean> expected) {
        long start = System.nanoTime();
        try {
            var response = exchange.createElicitation(request);
            checkDeadline(System.nanoTime() - start);
            if (response == null || response.action() == null) {
                throw new Failure(NOT_CONFIRMED);
            }
            return switch (response.action()) {
                case DECLINE -> throw new Failure(DECLINED);
                case CANCEL -> throw new Failure(CANCELLED);
                case ACCEPT -> expected.equals(response.content());
            };
        } catch (Failure failure) {
            throw failure;
        } catch (RuntimeException disconnected) {
            checkDeadline(System.nanoTime() - start);
            throw new Failure(NOT_CONFIRMED);
        }
    }

    static void checkDeadline(long elapsed) {
        if (elapsed >= Duration.ofSeconds(90).toNanos()) {
            throw new Failure(CONFIRMATION_TIMEOUT);
        }
    }

    static void requireForm(McpSyncServerExchange exchange, Permissions permissions, Operation operation) {
        if (!permissions.allows(operation)) {
            throw new Failure(WRITE_DISABLED);
        }
        var capabilities = exchange == null ? null : exchange.getClientCapabilities();
        if (capabilities == null
                || capabilities.elicitation() == null
                || capabilities.elicitation().form() == null) {
            throw new Failure(FORM_UNAVAILABLE);
        }
    }
}
