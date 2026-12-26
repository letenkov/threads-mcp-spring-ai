package ru.letenkov.threadsmcp.mcp;

import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Temporary M0 transport smoke tool, not a Threads API operation.
 * Disabled by default; remove or keep isolated from the public tool catalog
 * when the actual read-only tools are implemented.
 */
@Component
@ConditionalOnProperty(prefix = "threads.bootstrap", name = "smoke-enabled", havingValue = "true")
public class BootstrapTools {

    @McpTool(
            name = "threads_bootstrap_ping",
            description = "Temporary local MCP transport diagnostic; no Meta API call",
            annotations =
                    @McpTool.McpAnnotations(
                            title = "Check local MCP transport",
                            readOnlyHint = true,
                            destructiveHint = false,
                            idempotentHint = true,
                            openWorldHint = false))
    public String ping() {
        return "pong";
    }
}
