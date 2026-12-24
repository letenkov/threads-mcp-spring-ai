package ru.letenkov.threadsmcp.mcp;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.ElicitFormRequest;
import ru.letenkov.threadsmcp.service.DesktopPublishing;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.token.DesktopImport.Operation;
import ru.letenkov.threadsmcp.token.DesktopImport.Permissions;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.*;

/** Desktop publication remains disabled without the isolated test binding. */
public final class DesktopTools {
    private DesktopTools() {}

    public static final class Post {
        private final Permissions permissions;
        private final Optional<DesktopPublishing> publishing;
        private final AtomicBoolean waiting = new AtomicBoolean();

        Post(Permissions permissions, Optional<DesktopPublishing> publishing) {
            this.permissions = permissions;
            this.publishing = publishing;
        }

        @McpTool(name = "threads_create_thread", description = "Desktop post preview contract. Publishing is disabled.",
                annotations = @McpTool.McpAnnotations(readOnlyHint = false, idempotentHint = false, openWorldHint = true))
        public CallToolResult create(McpSyncServerExchange exchange,
                @McpToolParam(required = true, description = "Exact post text") String text) {
            if (publishing.isEmpty()) return check(exchange, permissions, Operation.POST);
            try {
                requireForm(exchange, permissions, Operation.POST);
                if (!waiting.compareAndSet(false, true)) throw new Failure(PUBLISH_BUSY);
                try {
                    var value = publishing.get().create(text, (username, body) -> confirm(exchange, username, body));
                    return ToolResults.result(value, value.code() != null);
                } finally {
                    waiting.set(false);
                }
            } catch (Failure failure) {
                return ToolResults.result(failure.problem, true);
            }
        }

        private static boolean confirm(McpSyncServerExchange exchange, String username, String text) {
            String id = UUID.randomUUID().toString();
            String message = "ТЕСТ · Имитация публикации. В Threads ничего не отправится.\n"
                    + "Аккаунт: @" + username + "\nНовый пост\nТекст:\n" + text
                    + "\n\nКонец текста · Номер проверки: " + id;
            var request = ElicitFormRequest.builder(message, Map.of(
                    "type", "object", "required", List.of("confirm"), "additionalProperties", false,
                    "properties", Map.of("confirm", Map.of("type", "boolean",
                            "title", "Подтвердить только эту имитацию")))).build();
            long start = System.nanoTime();
            try {
                var response = exchange.createElicitation(request);
                checkDeadline(System.nanoTime() - start);
                if (response == null || response.action() == null) throw new Failure(NOT_CONFIRMED);
                return switch (response.action()) {
                    case DECLINE -> throw new Failure(DECLINED);
                    case CANCEL -> throw new Failure(CANCELLED);
                    case ACCEPT -> Map.of("confirm", true).equals(response.content());
                };
            } catch (Failure failure) {
                throw failure;
            } catch (RuntimeException disconnected) {
                checkDeadline(System.nanoTime() - start);
                throw new Failure(NOT_CONFIRMED);
            }
        }

        static void checkDeadline(long elapsed) {
            if (elapsed >= Duration.ofSeconds(90).toNanos()) throw new Failure(CONFIRMATION_TIMEOUT);
        }
    }

    public record Reply(Permissions permissions) {
        @McpTool(name = "threads_reply_to_thread", description = "Desktop reply preview contract. Publishing is disabled.",
                annotations = @McpTool.McpAnnotations(readOnlyHint = false, idempotentHint = false, openWorldHint = true))
        public CallToolResult reply(McpSyncServerExchange exchange,
                @McpToolParam(required = true, description = "Numeric ID of the post or reply") String threadId,
                @McpToolParam(required = true, description = "Exact reply text") String text) {
            return check(exchange, permissions, Operation.REPLY);
        }
    }

    private static CallToolResult check(McpSyncServerExchange exchange, Permissions permissions, Operation operation) {
        return ToolResults.call(() -> {
            requireForm(exchange, permissions, operation);
            throw new Failure(WRITE_DISABLED);
        });
    }

    private static void requireForm(McpSyncServerExchange exchange, Permissions permissions, Operation operation) {
        if (!permissions.allows(operation)) throw new Failure(WRITE_DISABLED);
        var capabilities = exchange == null ? null : exchange.getClientCapabilities();
        if (capabilities == null || capabilities.elicitation() == null
                || capabilities.elicitation().form() == null) throw new Failure(FORM_UNAVAILABLE);
    }
}
