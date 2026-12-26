package ru.letenkov.threadsmcp.mcp;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import ru.letenkov.threadsmcp.service.PublishingService;

@Component
@ConditionalOnProperty(prefix = "threads", name = "write-enabled", havingValue = "true")
public record WriteTools(PublishingService publishing) {
    @McpTool(
            name = "threads_create_thread",
            description =
                    "Publish a text post. Obtain explicit user confirmation of the exact text first. Never auto-retry.",
            annotations =
                    @McpTool.McpAnnotations(
                            title = "Publish a Threads post",
                            readOnlyHint = false,
                            destructiveHint = false,
                            idempotentHint = false,
                            openWorldHint = true))
    public CallToolResult create(
            @McpToolParam(required = true, description = "Exact user-approved text, up to 500 characters")
                    String text) {
        return ToolResults.call(() -> publishing.create(text));
    }

    @McpTool(
            name = "threads_reply_to_thread",
            description = "Publish a reply. Confirm the exact target and text with the user first. Never auto-retry.",
            annotations =
                    @McpTool.McpAnnotations(
                            title = "Publish a Threads reply",
                            readOnlyHint = false,
                            destructiveHint = false,
                            idempotentHint = false,
                            openWorldHint = true))
    public CallToolResult reply(
            @McpToolParam(required = true, description = "Confirmed numeric ID of the post or reply") String threadId,
            @McpToolParam(required = true, description = "Exact user-approved text, up to 500 characters")
                    String text) {
        return ToolResults.call(() -> publishing.reply(threadId, text));
    }
}
