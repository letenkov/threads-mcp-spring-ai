package ru.letenkov.threadsmcp.mcp;

import java.util.Map;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.ImageDiagnostic;
import ru.letenkov.threadsmcp.client.ImagePublication.Cleanup;
import ru.letenkov.threadsmcp.client.ImagePublication.Outcome;
import ru.letenkov.threadsmcp.client.ImagePublication.Result;
import ru.letenkov.threadsmcp.client.ImagePublication.Stage;
import ru.letenkov.threadsmcp.client.ImagePublication.Timing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImageToolResultsTest {
    @ParameterizedTest
    @CsvSource({
        "COMPLETE, CONFIRMED, 42, PUBLISHED",
        "CLEANUP, CONFIRMED, 42, PUBLISHED_INCOMPLETE",
        "PUBLISH, UNKNOWN, , PUBLISH_OUTCOME_UNKNOWN",
        "SOURCE, NOT_STARTED, , IMAGE_STOPPED"
    })
    void liveReportsPublicationSeparatelyFromCompletion(Stage stage, Outcome outcome, String postId, String code) {
        boolean complete = stage == Stage.COMPLETE;
        var diagnostic = complete ? null : new ImageDiagnostic(ImageDiagnostic.Reason.TIMEOUT, null, null);
        var timing = new Timing(100, Map.of(), "MEDIA", 10, 90, false);
        var result = new Result(
                "op",
                stage,
                outcome,
                complete ? Cleanup.CONFIRMED : Cleanup.UNKNOWN,
                postId != null,
                complete,
                1,
                postId,
                diagnostic,
                timing);

        var body = checkResponse(ImageToolResults.live(result), code, !complete);
        assertEquals(stage.name(), body.path("stage").asString());
        assertEquals(outcome.name(), body.path("publication").asString());
        assertEquals(100, body.at("/timing/elapsedMs").asInt());
        assertEquals(postId != null, body.has("postId"));
        if (postId != null) {
            assertEquals(postId, body.path("postId").asString());
        }
        assertFalse(body.has("simulation"));
        assertFalse(body.has("statusReads"));
        assertEquals(!complete, body.has("diagnostic"));
        if (!complete) {
            assertEquals("TIMEOUT", body.at("/diagnostic/reason").asString());
            assertTrue(body.path("recovery").asString().contains("--inspect-image-publications"));
        }
    }

    @ParameterizedTest
    @CsvSource({"COMPLETE, SIMULATED_ONLY", "SOURCE, SIMULATION_STOPPED"})
    void simulationKeepsTheNestedResult(Stage stage, String code) {
        boolean complete = stage == Stage.COMPLETE;
        var result = new Result(
                "op",
                stage,
                complete ? Outcome.CONFIRMED : Outcome.NOT_STARTED,
                Cleanup.CONFIRMED,
                complete,
                complete,
                1,
                null,
                null,
                null);

        var body = checkResponse(ImageToolResults.simulation(result), code, !complete);
        assertEquals(stage.name(), body.at("/simulation/stage").asString());
        assertFalse(body.has("publication"));
        assertFalse(body.has("postId"));
        if (!complete) {
            assertTrue(body.path("recovery").asString().contains("--inspect-image-simulations"));
        }
    }

    private static JsonNode checkResponse(CallToolResult response, String code, boolean error) {
        assertEquals(error, response.isError());
        assertEquals(1, response.content().size());
        var text = assertInstanceOf(TextContent.class, response.content().getFirst());
        var body = JsonMapper.shared().readTree(text.text());
        assertEquals(text.text(), JsonMapper.shared().writeValueAsString(response.structuredContent()));
        assertEquals(code, body.path("code").asString());
        assertEquals("op", body.path("operationId").asString());
        assertEquals(error, body.has("recovery"));
        return body;
    }
}
