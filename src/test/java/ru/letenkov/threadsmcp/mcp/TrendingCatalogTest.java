package ru.letenkov.threadsmcp.mcp;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.TestClock;
import ru.letenkov.threadsmcp.client.TrendingFixture;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ru.letenkov.threadsmcp.client.TrendingFixture.MARKER;

@Timeout(15)
class TrendingCatalogTest {
    private static final String NAME = "threads_get_trending_topics";
    private static final JsonMapper JSON = JsonMapper.shared();
    private Instant now = Instant.EPOCH;
    private final TestClock clock = new TestClock(() -> now);
    private final TrendingFixture fixture = new TrendingFixture(clock);
    private final TrendingCatalog catalog = new TrendingCatalog(
            new ReadKeys(true),
            new ReadLoopGuard(new ReadLoopSettings(2, Duration.ofSeconds(30), Duration.ofMinutes(1)), clock),
            () -> true,
            fixture::list);

    private JsonNode call(Map<String, Object> args, String error) {
        var request = new CallToolRequest(NAME, args);
        var result = catalog.specification().callHandler().apply(null, request);
        var wire = JSON.writeValueAsString(result);
        assertFalse(wire.contains(MARKER));
        var reply = JSON.readTree(wire);
        var data = reply.path("structuredContent");
        assertEquals(data, JSON.readTree(reply.at("/content/0/text").asString()));
        assertEquals(error != null, result.isError());
        if (error != null) {
            assertEquals(error, data.path("code").asString());
        }
        return data;
    }

    private JsonNode read(String country, String error) {
        return call(Map.of("countryCode", country), error);
    }

    private void counts(int count) {
        assertEquals(count, fixture.owners.get());
        assertEquals(count, fixture.sends.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"BR", "JP", "TW", "US", "VN"})
    void projectsOnlyContractFields(String country) {
        String description = country.equals("JP") ? "" : ",\"description\":\"sample\"";
        fixture.respond(
                200,
                "{\"trends\":[{\"trend_id\":\"007\",\"title\":\"fixture\",\"extra\":\"" + MARKER + "\"" + description
                        + "}]}");
        assertEquals(
                JSON.readTree("{\"countryCode\":\"" + country
                        + "\",\"trends\":[{\"trendId\":\"007\",\"title\":\"fixture\"" + description + "}]}"),
                read(country, null));
        counts(1);
    }

    @Test
    void rejectsUntrustedInputBeforeOwnerOrAppReads() {
        call(Map.of(), "INVALID_ARGUMENT");
        call(Map.of("countryCode", 1), "INVALID_ARGUMENT");
        call(Map.of("countryCode", "US", "token", MARKER), "INVALID_ARGUMENT");
        read(MARKER, "INVALID_ARGUMENT");
        read("us", "INVALID_ARGUMENT");
        counts(0);
    }

    @ParameterizedTest
    @CsvSource({"401,NOT_AUTHORIZED", "403,PERMISSION_DENIED", "429,RATE_LIMITED"})
    void blocksFurtherRequestsAcrossCountries(int status, String error) {
        fixture.respond(status, MARKER);
        read("US", error);
        fixture.respond(200, "{\"trends\":[]}");
        read("JP", error);
        counts(1);
        now = now.plusSeconds(5);
        if (status == 429) {
            assertTrue(read("JP", null).path("trends").isEmpty());
            counts(2);
        } else {
            read("JP", error);
            counts(1);
        }
    }

    @ParameterizedTest
    @CsvSource({"400,INVALID_ARGUMENT", "404,NOT_FOUND"})
    void stopsOnlyMatchingFailuresBeforeBothReads(int status, String code) {
        fixture.respond(status, MARKER);
        read("US", code);
        read("US", code);
        assertFalse(read("US", "AGENT_LOOP_DETECTED").path("retryable").asBoolean(true));
        counts(2);
        read("JP", code);
        counts(3);
        now = now.plusSeconds(60);
        read("US", code);
        counts(4);
    }

    @Test
    void ignoresTransientFailuresAndNeverRetries() {
        fixture.timeout();
        read("US", "UPSTREAM_TIMEOUT");
        counts(1);
        fixture.respond(200, "{\"trends\":[]} " + MARKER);
        read("US", "UPSTREAM_ERROR");
        counts(2);
        fixture.respond(500, "{\"error\":{\"code\":100}}");
        for (int i = 0; i < 3; i++) {
            read("US", "INVALID_ARGUMENT");
        }
        counts(5);
    }

    @Test
    void successfulReadsShareSixtyRequestsPerMinuteWithProfileChecks() {
        for (int i = 0; i < 30; i++) {
            read("US", null);
        }
        read("US", "RATE_LIMITED");
        counts(30);
        now = now.plusSeconds(60);
        read("US", null);
        counts(31);
    }

    @Test
    void listsAndCallsOnlyTheFixtureOverInMemoryStdio() throws Exception {
        try (var input = new PipedInputStream(8192);
                var requests = new PipedOutputStream(input);
                var output = new PipedInputStream(8192);
                var responses = new PipedOutputStream(output);
                var reader = new BufferedReader(new InputStreamReader(output, UTF_8))) {
            var transport = new StdioServerTransportProvider(McpJsonDefaults.getMapper(), input, responses);
            var server = McpServer.sync(transport)
                    .capabilities(ServerCapabilities.builder().tools(false).build())
                    .validateToolInputs(false)
                    .tools(catalog.specification())
                    .build();
            try {
                requests.write(
                        """
                        {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25",\
                        "capabilities":{},"clientInfo":{"name":"fixture","version":"1"}}}
                        """
                                .getBytes(UTF_8));
                requests.flush();
                assertTrue(JSON.readTree(reader.readLine()).has("result"));
                requests.write(
                        """
                        {"jsonrpc":"2.0","method":"notifications/initialized"}
                        {"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}
                        """
                                .getBytes(UTF_8));
                requests.flush();
                var tools = JSON.readTree(reader.readLine()).at("/result/tools");
                assertEquals(1, tools.size());
                var tool = tools.get(0);
                assertEquals(NAME, tool.path("name").asString());
                assertTrue(tool.at("/annotations/readOnlyHint").asBoolean());
                var schema = tool.path("inputSchema");
                assertEquals(1, schema.path("properties").size());
                assertEquals(JSON.valueToTree(List.of("countryCode")), schema.path("required"));
                assertFalse(schema.path("additionalProperties").asBoolean(true));
                assertEquals(
                        JSON.valueToTree(List.of("BR", "JP", "TW", "US", "VN")),
                        schema.at("/properties/countryCode/enum"));
                requests.write(
                        """
                        {"jsonrpc":"2.0","id":3,"method":"tools/call","params":{\
                        "name":"threads_get_trending_topics","arguments":{"countryCode":"US"}}}
                        """
                                .getBytes(UTF_8));
                requests.flush();
                assertEquals(
                        JSON.readTree("{\"countryCode\":\"US\",\"trends\":[]}"),
                        JSON.readTree(reader.readLine()).at("/result/structuredContent"));
                requests.write(
                        """
                        {"jsonrpc":"2.0","id":4,"method":"tools/call","params":{\
                        "name":"threads_get_trending_topics","arguments":{"countryCode":"US","token":"%s"}}}
                        """
                                .formatted(MARKER)
                                .getBytes(UTF_8));
                requests.flush();
                String rejection = reader.readLine();
                assertFalse(rejection.contains(MARKER));
                assertEquals(
                        "INVALID_ARGUMENT",
                        JSON.readTree(rejection)
                                .at("/result/structuredContent/code")
                                .asString());
                counts(1);
            } finally {
                server.close();
            }
        }
    }
}
