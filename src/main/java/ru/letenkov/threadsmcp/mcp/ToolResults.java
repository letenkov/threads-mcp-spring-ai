package ru.letenkov.threadsmcp.mcp;

import java.util.function.Supplier;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

final class ToolResults {
    static CallToolResult call(Supplier<?> operation) {
        try {
            return result(operation.get(), false);
        } catch (Failure failure) {
            return result(failure.problem, true);
        }
    }

    static CallToolResult result(Object value, boolean error) {
        var json = JsonMapper.shared();
        return CallToolResult.builder()
                .isError(error)
                .structuredContent(json.valueToTree(value))
                .addTextContent(json.writeValueAsString(value))
                .build();
    }
}
