package ru.letenkov.threadsmcp.mcp;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.context.McpSyncRequestContext;
import org.springframework.stereotype.Component;

@Component
public record ProfileTools(ReadCalls reads) {

    @McpTool(
            name = "threads_get_profile",
            description = "Read the authenticated Threads profile",
            annotations =
                    @McpTool.McpAnnotations(
                            title = "Get Threads profile",
                            readOnlyHint = true,
                            destructiveHint = false,
                            idempotentHint = true,
                            openWorldHint = true))
    public CallToolResult profile(McpSyncRequestContext context) {
        return reads.call(context, client -> client.profile());
    }
}
