package ru.letenkov.probe;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.ElicitRequest;
import io.modelcontextprotocol.spec.McpSchema.ElicitResult;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class ConfirmationProbe {
    private final AtomicBoolean waiting = new AtomicBoolean();

    public static void main(String[] args) {
        SpringApplication.run(ConfirmationProbe.class, args);
    }

    @McpTool(name = "threads_demo_confirm",
            description = "Offline form test with fixed examples. No account or publication. "
                    + "Ask once only when requested. Do not retry or use other tools.",
            annotations = @McpTool.McpAnnotations(readOnlyHint = false, idempotentHint = false,
                    destructiveHint = false, openWorldHint = false))
    public String confirm(McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "post, reply, comment or long") String scenario) {
        if (scenario == null) return "INVALID_SCENARIO";
        String target = switch (scenario) {
            case "post", "long" -> "Новый пост";
            case "reply" -> "Ответ на пост @demo_author · ID 42";
            case "comment" -> "Ответ на комментарий @demo_reader · ID 73 под постом 42";
            default -> null;
        };
        if (target == null) return "INVALID_SCENARIO";
        var capabilities = exchange.getClientCapabilities();
        if (capabilities == null || capabilities.elicitation() == null
                || capabilities.elicitation().form() == null) return "FORM_UNAVAILABLE";
        if (!waiting.compareAndSet(false, true)) return "BUSY";
        try {
            String text = switch (scenario) {
                case "post" -> "Привет, Threads! Это проверка формы.";
                case "long" -> "Начало 👋\n**Тест** https://example.invalid/\n"
                        + "0123456789 ".repeat(40) + "\nКОНЕЦ-73";
                default -> "Спасибо за вопрос!\nВторая строка 👋";
            };
            String message = "ТЕСТ · Ничего не будет опубликовано.\n"
                    + "Аккаунт: @threads_demo\n" + target + "\nТекст:\n" + text
                    + "\n\nНомер проверки: " + UUID.randomUUID().toString().substring(0, 8);
            var request = ElicitRequest.builder(message, Map.of(
                    "type", "object", "required", List.of("confirm"),
                    "properties", Map.of("confirm", Map.of("type", "boolean",
                            "title", "Подтвердить только эту имитацию")))).build();
            var response = exchange.createElicitation(request);
            if (response == null || response.action() == null) return "NOT_CONFIRMED";
            return switch (response.action()) {
                case DECLINE -> "DECLINED";
                case CANCEL -> "CANCELLED";
                case ACCEPT -> Map.of("confirm", true).equals(response.content())
                        ? "SIMULATED_ONLY" : "NOT_CONFIRMED";
            };
        } catch (RuntimeException unavailable) {
            return "NOT_CONFIRMED";
        } finally {
            waiting.set(false);
        }
    }
}
