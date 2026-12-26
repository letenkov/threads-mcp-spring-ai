package ru.letenkov.threadsmcp.mcp;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ElicitFormRequest;
import io.modelcontextprotocol.spec.McpSchema.ImageContent;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.service.DesktopImages;
import ru.letenkov.threadsmcp.token.DesktopImport;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.NOT_CONFIRMED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_BUSY;

public record ImageTools(DesktopImport.Permissions permissions, DesktopImages service, AtomicBoolean waiting) {
    private static final String NOTICE = "Проверка без отправки в Meta. Аккаунты указаны в локальных настройках.\n";

    private String notice() {
        return service.live()
                ? "Режим реальной публикации. Предпросмотр без загрузки. Аккаунты пока не проверены.\n"
                : NOTICE;
    }

    @McpTool(
            name = "threads_prepare_image",
            description = "Ask permission to read one local image by absolute path and show a PNG preview. No upload.",
            annotations =
                    @McpTool.McpAnnotations(
                            title = "Preview a local image",
                            readOnlyHint = false,
                            destructiveHint = true,
                            idempotentHint = false,
                            openWorldHint = false))
    public CallToolResult prepare(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Exact absolute path") String path,
            @McpToolParam(required = false, description = "Optional exact caption") String text) {
        return run(exchange, () -> {
            var preview = service.prepare(
                    exchange.sessionId(),
                    path,
                    text,
                    file -> confirm(
                            exchange,
                            "Одно чтение. Desktop получит изображение. Оно может попасть в контекст чата.\n" + file,
                            Map.of("read", "Прочитать и показать этот файл")));
            var info = Map.of(
                    "code",
                    "PREVIEW_ONLY",
                    "draftId",
                    preview.details().draftId(),
                    "details",
                    preview.details(),
                    "ttlSeconds",
                    300,
                    "mode",
                    service.live() ? "live" : "simulation");
            return CallToolResult.builder()
                    .isError(false)
                    .structuredContent(JsonMapper.shared().valueToTree(info))
                    .addTextContent(notice() + describe(preview.details()) + "\nСрок до 5 минут")
                    .addContent(new ImageContent(null, preview.png(), "image/png"))
                    .build();
        });
    }

    @McpTool(
            name = "threads_publish_image",
            description = "Follow preview mode. Live uploads to Facebook, "
                    + "publishes to Threads and cleans up. Simulation stays offline. "
                    + "Require exact consent. Never retry.",
            annotations =
                    @McpTool.McpAnnotations(
                            title = "Publish an image on Threads",
                            readOnlyHint = false,
                            destructiveHint = true,
                            idempotentHint = false,
                            openWorldHint = true))
    public CallToolResult submit(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Single-use preview ID") String draftId) {
        return run(exchange, () -> {
            var result = service.submit(
                    exchange.sessionId(),
                    draftId,
                    details -> confirm(
                            exchange,
                            describe(details),
                            service.live()
                                    ? Map.of(
                                            "upload", "1. Временно загрузить фотографию на страницу Facebook",
                                            "publish", "2. Опубликовать этот снимок в Threads сейчас",
                                            "delete",
                                                    "3. Удалить копию Facebook "
                                                            + "после проверки или окончательного отказа")
                                    : Map.of(
                                            "upload", "1. Имитировать временную загрузку в Facebook",
                                            "publish", "2. Имитировать публикацию в Threads",
                                            "delete",
                                                    "3. Имитировать удаление копии Facebook "
                                                            + "после проверки или окончательного отказа")));
            var info = new LinkedHashMap<String, Object>();
            if (service.live()) {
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
                info.put(
                        "code",
                        result.complete()
                                ? "PUBLISHED"
                                : result.postId() != null
                                        ? "PUBLISHED_INCOMPLETE"
                                        : result.publication()
                                                        == ru.letenkov.threadsmcp.client.ImageRehearsal.Outcome.UNKNOWN
                                                ? "PUBLISH_OUTCOME_UNKNOWN"
                                                : "IMAGE_STOPPED");
                if (!result.complete()) {
                    info.put(
                            "recovery",
                            "Не повторяйте операцию. Проверьте Threads, Facebook и --inspect-image-publications.");
                }
                return ToolResults.result(info, !result.complete());
            }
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
        });
    }

    private static String describe(DesktopImages.Details d) {
        return "Threads ID " + d.account() + " · Facebook Page ID " + d.page() + "\n"
                + d.path() + " · PNG " + d.width() + "×" + d.height() + " · " + d.sizeBytes() + " байт\n"
                + (d.text() == null ? "Без подписи" : "Подпись\n" + d.text() + "\nКонец подписи")
                + "\ndraftId " + d.draftId()
                + "\nПри реальной загрузке возможны перекодирование, доступ по ссылке и остаточная копия.";
    }

    private void confirm(McpSyncServerExchange exchange, String message, Map<String, String> fields) {
        var properties = new LinkedHashMap<String, Object>();
        var expected = new HashMap<String, Boolean>();
        fields.entrySet().stream().sorted(Map.Entry.comparingByValue()).forEach(entry -> {
            properties.put(entry.getKey(), Map.of("type", "boolean", "title", entry.getValue()));
            expected.put(entry.getKey(), true);
        });
        String header = service.live() && fields.containsKey("publish")
                ? "РЕАЛЬНАЯ ПУБЛИКАЦИЯ · После подтверждения файл будет отправлен в Meta.\n"
                : notice();
        var request = ElicitFormRequest.builder(
                        header + message + "\nПроверка " + UUID.randomUUID(),
                        Map.of(
                                "type",
                                "object",
                                "required",
                                List.copyOf(properties.keySet()),
                                "additionalProperties",
                                false,
                                "properties",
                                properties))
                .build();
        if (!DesktopTools.ask(exchange, request, expected)) {
            throw new Failure(NOT_CONFIRMED);
        }
    }

    private CallToolResult run(McpSyncServerExchange exchange, Supplier<CallToolResult> action) {
        try {
            DesktopTools.requireForm(exchange, permissions, DesktopImport.Operation.POST);
            if (!waiting.compareAndSet(false, true)) {
                throw new Failure(PUBLISH_BUSY);
            }
            try {
                return action.get();
            } finally {
                waiting.set(false);
            }
        } catch (Failure failure) {
            return ToolResults.result(failure.problem, true);
        }
    }
}
