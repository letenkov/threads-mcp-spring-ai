package ru.letenkov.probe;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ElicitFormRequest;
import io.modelcontextprotocol.spec.McpSchema.ElicitResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import org.springframework.ai.mcp.customizer.McpSyncServerCustomizer;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class ConsentProbe {
    static final long TIMEOUT = Duration.ofSeconds(90).toNanos();
    private static final Pattern NAME = Pattern.compile("[\\p{L}0-9_-][\\p{L}0-9_. -]{0,95}\\.(?i:png)");
    private final AtomicBoolean busy = new AtomicBoolean();

    public static void main(String[] args) {
        SpringApplication.run(ConsentProbe.class, args);
    }

    @Bean
    List<SyncToolSpecification> tools() {
        Map<String, Object> input = Map.of("type", "object", "properties",
                Map.of("path", Map.of("type", "string", "maxLength", 4096)),
                "required", List.of("path"), "additionalProperties", false);
        var tool = Tool.builder("threads_folder_png_probe", input)
                .description("Check one attached test PNG from an approved folder after personal confirmation. "
                        + "Use only its exact client-provided absolute path. Never guess, search, copy or retry.")
                .annotations(new ToolAnnotations("Check one local PNG", true, false, false, false, null)).build();
        return List.of(new SyncToolSpecification(tool, (exchange, request) ->
                handle(exchange, request.arguments())));
    }

    private CallToolResult handle(McpSyncServerExchange exchange, Map<String, Object> args) {
        try {
            var roots = Folders.load();
            return check(args, roots.keySet(), path -> ask(exchange, path), System::nanoTime,
                    path -> PngReader.read(path, roots));
        } catch (java.io.IOException | RuntimeException invalid) {
            return error("FOLDERS_UNAVAILABLE");
        }
    }

    static CallToolResult error(String code) {
        return CallToolResult.builder().isError(true).addTextContent(code).build();
    }

    private static Supplier<ElicitResult> ask(McpSyncServerExchange exchange, Path path) {
        var caps = exchange.getClientCapabilities();
        if (caps == null || caps.elicitation() == null || caps.elicitation().form() == null) return null;
        String message = "ТЕСТ 4 · Прочитать один файл на этом компьютере?\n\n" + path
                + "\n\nПлагин вернёт формат, размеры и объём. Без загрузки и публикации."
                + "\nСверьте путь. Если он не совпадает, нажмите Deny.\nПроверка " + UUID.randomUUID();
        var form = ElicitFormRequest.builder(message, Map.of(
                "type", "object", "required", List.of("confirm"), "additionalProperties", false,
                "properties", Map.of("confirm", Map.of("type", "boolean",
                        "title", "Разрешить однократное чтение этого PNG")))).build();
        return () -> exchange.createElicitation(form);
    }

    CallToolResult check(Map<String, Object> args, Set<Path> roots, Function<Path, Supplier<ElicitResult>> form,
                         LongSupplier clock, Function<Path, CallToolResult> reader) {
        // Only lexical checks here. Even existence and permissions must wait for consent.
        if (args == null || !args.keySet().equals(Set.of("path"))
                || !(args.get("path") instanceof String value)
                || !value.startsWith("/") || value.length() > 320
                || value.codePoints().anyMatch(c -> Character.isISOControl(c)
                    || Character.getType(c) == Character.FORMAT || c == 0x2028 || c == 0x2029)) {
            return error("PATH_NOT_ALLOWED");
        }
        Path path = Path.of(value);
        if (!path.toString().equals(value) || path.getParent() == null || !roots.contains(path.getParent())
                || !NAME.matcher(path.getFileName().toString()).matches()) return error("PATH_NOT_ALLOWED");
        if (!busy.compareAndSet(false, true)) return error("BUSY");
        try {
            var prompt = form.apply(path);
            if (prompt == null) return error("FORM_UNAVAILABLE");
            long start = clock.getAsLong();
            ElicitResult reply;
            try {
                reply = prompt.get();
            } catch (RuntimeException unavailable) {
                reply = null;
            }
            if (clock.getAsLong() - start >= TIMEOUT) return error("CONFIRMATION_TIMEOUT");
            if (reply == null || reply.action() == null || Thread.currentThread().isInterrupted()) {
                return error("NOT_CONFIRMED");
            }
            return switch (reply.action()) {
                case DECLINE -> error("DECLINED");
                case CANCEL -> error("CANCELLED");
                case ACCEPT -> Map.of("confirm", true).equals(reply.content())
                        ? reader.apply(path) : error("NOT_CONFIRMED");
            };
        } catch (RuntimeException unavailable) {
            return error("PROBE_UNAVAILABLE");
        } finally {
            busy.set(false);
        }
    }

    @Bean
    McpSyncServerCustomizer inputValidation() {
        var delegate = McpJsonDefaults.getSchemaValidator();
        return server -> server.validateToolInputs(true).jsonSchemaValidator(new JsonSchemaValidator() {
            @Override
            public ValidationResponse validate(Map<String, Object> schema, Object value) {
                var result = delegate.validate(schema, value);
                return result.valid() ? result : ValidationResponse.asInvalid("INVALID_PATH");
            }

            @Override
            public ValidationResponse validateSchema(Map<String, Object> schema) {
                return delegate.validateSchema(schema);
            }
        });
    }
}
