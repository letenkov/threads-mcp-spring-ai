package ru.letenkov.threadsmcp.client;

import java.util.List;
import java.util.Map;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

/** Test-only STDIO entry point. No Spring application, account, credential source or upstream client. */
public final class TrendingPreview {
    private static final String NAME = "threads_get_trending_topics";
    private static final String TITLE = "Preview fictional Threads topics";
    private static final Map<String, String> SAMPLES = Map.of(
            "US",
                    """
                    {"trends":[{"trend_id":"0007","title":"Paper Moon Regatta","description":"A race for paper boats."},
                    {"trend_id":"9007199254740993","title":"Cloud Orchestra","description":"A concert in the sky."}]}
                    """,
            "JP", """
                    {"trends":[{"trend_id":"0008","title":"月の図書館"}]}
                    """,
            "BR",
                    """
                    {"trends":[{"trend_id":"0009","title":"Café lunar","description":"Uma cafeteria na Lua."}]}
                    """,
            "TW",
                    """
                    {"trends":[{"trend_id":"0010","title":"雲上花園","description":"一座漂浮的花園。"}]}
                    """,
            "VN", "{\"trends\":[]}");

    private TrendingPreview() {}

    public static void main(String[] args) {
        var transport = new StdioServerTransportProvider(McpJsonDefaults.getMapper());
        McpServer.sync(transport)
                .serverInfo("threads-trending-offline-preview", "0.13.0-preview.1")
                .capabilities(ServerCapabilities.builder().tools(false).build())
                .validateToolInputs(false)
                .tools(new SyncToolSpecification(tool(), (exchange, request) -> call(request.arguments())))
                .build();
    }

    private static Tool tool() {
        var country = Map.of("type", "string", "enum", TrendingTopicsPayload.COUNTRIES);
        var text = Map.of("type", "string");
        var item = object(
                Map.of("trendId", Map.of("type", "string", "pattern", "^[0-9]+$"), "title", text, "description", text),
                "trendId",
                "title");
        var output = object(
                Map.of(
                        "countryCode",
                        country,
                        "synthetic",
                        Map.of("type", "boolean", "const", true),
                        "trends",
                        Map.of("type", "array", "items", item)),
                "countryCode",
                "synthetic",
                "trends");
        return new Tool(
                NAME,
                TITLE,
                "Offline examples only. Returns fictional topics for one country. No live data.",
                object(Map.of("countryCode", country), "countryCode"),
                output,
                new ToolAnnotations(TITLE, true, false, true, false, false),
                null,
                null);
    }

    private static Map<String, Object> object(Map<String, ?> properties, String... required) {
        return Map.of(
                "type",
                "object",
                "properties",
                properties,
                "required",
                List.of(required),
                "additionalProperties",
                false);
    }

    private static CallToolResult call(Map<String, Object> arguments) {
        // Enforce the full input schema here so invalid values are never echoed in SDK validation messages.
        if (arguments == null
                || arguments.size() != 1
                || !(arguments.get("countryCode") instanceof String country)
                || !TrendingTopicsPayload.COUNTRIES.contains(country)) {
            return result(new Failure(Code.INVALID_ARGUMENT).problem, true);
        }
        var body = TrendingTopicsPayload.parse(SAMPLES.get(country));
        var trends = TrendingTopicsPayload.topics(body, country).stream()
                .map(topic -> topic.description() == null
                        ? Map.of("trendId", topic.trendId(), "title", topic.title())
                        : Map.of(
                                "trendId", topic.trendId(), "title", topic.title(), "description", topic.description()))
                .toList();
        return result(Map.of("countryCode", country, "synthetic", true, "trends", trends), false);
    }

    private static CallToolResult result(Object value, boolean error) {
        var json = JsonMapper.shared();
        return CallToolResult.builder()
                .isError(error)
                .structuredContent(json.valueToTree(value))
                .addTextContent(json.writeValueAsString(value))
                .build();
    }
}
