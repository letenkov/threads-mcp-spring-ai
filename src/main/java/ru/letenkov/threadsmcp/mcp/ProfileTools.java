package ru.letenkov.threadsmcp.mcp;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.stereotype.Component;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;

@Component
public record ProfileTools(ThreadsApiClient client) {

    @McpTool(name = "threads_get_profile", description = "Read the authenticated Threads profile",
            annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true))
    public CallToolResult profile() {
        return ToolResults.call(() -> client.profile());
    }
}
