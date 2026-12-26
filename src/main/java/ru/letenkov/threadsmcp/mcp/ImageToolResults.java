package ru.letenkov.threadsmcp.mcp;

import java.util.LinkedHashMap;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import ru.letenkov.threadsmcp.client.ImagePublication.Outcome;
import ru.letenkov.threadsmcp.client.ImagePublication.Result;

final class ImageToolResults {
    private ImageToolResults() {}

    static CallToolResult live(Result result) {
        var info = new LinkedHashMap<String, Object>();
        info.put("operationId", result.operationId());
        info.put("stage", result.stage());
        info.put("timing", result.timing());
        if (result.diagnostic() != null) {
            info.put("diagnostic", result.diagnostic());
        }
        info.put("cleanup", result.cleanup());
        info.put("publication", result.publication());
        info.put("verified", result.verified());
        info.put("rechecked", result.rechecked());
        if (result.postId() != null) {
            info.put("postId", result.postId());
        }
        info.put("code", publicationCode(result));
        if (!result.complete()) {
            info.put("recovery", "Не повторяйте операцию. Проверьте Threads, Facebook и --inspect-image-publications.");
        }
        return ToolResults.result(info, !result.complete());
    }

    private static String publicationCode(Result result) {
        if (result.complete()) {
            return "PUBLISHED";
        }
        if (result.postId() != null) {
            return "PUBLISHED_INCOMPLETE";
        }
        return result.publication() == Outcome.UNKNOWN ? "PUBLISH_OUTCOME_UNKNOWN" : "IMAGE_STOPPED";
    }

    static CallToolResult simulation(Result result) {
        var info = new LinkedHashMap<String, Object>();
        info.put("code", result.complete() ? "SIMULATED_ONLY" : "SIMULATION_STOPPED");
        info.put("operationId", result.operationId());
        info.put("simulation", result);
        if (!result.complete()) {
            info.put(
                    "recovery",
                    "Не повторяйте операцию. Сверьте operationId "
                            + "через --inspect-image-simulations. Отправки в Meta нет.");
        }
        return ToolResults.result(info, !result.complete());
    }
}
