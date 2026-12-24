package ru.letenkov.threadsmcp.mcp;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.token.DesktopImport.Operation;
import ru.letenkov.threadsmcp.token.DesktopImport.Permissions;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.FORM_UNAVAILABLE;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.WRITE_DISABLED;

/** P2 exposes the local contract without a path to the Threads client. */
public final class DesktopTools {
    private DesktopTools() {}

    public record Post(Permissions permissions) {
        @McpTool(name = "threads_create_thread", description = "Desktop post preview contract. Publishing is disabled.",
                annotations = @McpTool.McpAnnotations(readOnlyHint = false, idempotentHint = false, openWorldHint = true))
        public CallToolResult create(McpSyncServerExchange exchange,
                @McpToolParam(required = true, description = "Exact post text") String text) {
            return check(exchange, permissions, Operation.POST);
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
            if (!permissions.allows(operation)) throw new Failure(WRITE_DISABLED);
            var capabilities = exchange == null ? null : exchange.getClientCapabilities();
            if (capabilities == null || capabilities.elicitation() == null
                    || capabilities.elicitation().form() == null) throw new Failure(FORM_UNAVAILABLE);
            // Neither capability advertisement nor local permissions constitute confirmation.
            throw new Failure(WRITE_DISABLED);
        });
    }
}
