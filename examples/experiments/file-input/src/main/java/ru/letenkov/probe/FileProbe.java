package ru.letenkov.probe;

import java.util.List;
import java.util.Map;
import java.util.Set;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import org.springframework.ai.mcp.customizer.McpSyncServerCustomizer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class FileProbe {
    public static void main(String[] args) {
        SpringApplication.run(FileProbe.class, args);
    }

    private static final Map<String, String> STRING = Map.of("type", "string");
    private static final Map<String, Object> FIELDS = Map.of(
            "file_id", STRING, "download_url", STRING, "file_name", STRING, "mime_type", STRING);

    @Bean
    List<SyncToolSpecification> tools() {
        var file = Map.of("type", "object", "properties", FIELDS,
                "required", List.of("file_id", "download_url"), "additionalProperties", false);
        Map<String, Object> input = Map.of("type", "object", "properties", Map.of("file", file),
                "required", List.of("file"), "additionalProperties", false);
        var tool = Tool.builder("threads_file_probe", input)
                .description("Check only field presence for one user-attached file. Use only a host-provided "
                        + "attachment. Never fabricate fields, search disk, download files or publish.")
                .annotations(new ToolAnnotations("Check attachment fields", true, false, true, false, null))
                .meta(Map.of("openai/fileParams", List.of("file"))).build();
        return List.of(new SyncToolSpecification(tool, (exchange, request) -> check(request.arguments())));
    }

    private static CallToolResult check(Map<String, Object> args) {
        if (args == null || !args.keySet().equals(Set.of("file"))
                || !(args.get("file") instanceof Map<?, ?> file)
                || !FIELDS.keySet().containsAll(file.keySet())
                || !file.values().stream().allMatch(String.class::isInstance)
                || !present(file, "file_id") || !present(file, "download_url")) {
            return CallToolResult.builder().isError(true).addTextContent("INVALID_FILE_FIELDS").build();
        }
        // Never parse, dereference or echo the supplied strings.
        return CallToolResult.builder().isError(false).addTextContent("FILE_FIELDS_PRESENT")
                .structuredContent(Map.of("hasFileId", true, "hasDownloadUrl", true,
                        "hasFileName", present(file, "file_name"), "hasMimeType", present(file, "mime_type")))
                .build();
    }

    private static boolean present(Map<?, ?> file, String key) {
        return file.get(key) instanceof String value && !value.isBlank();
    }

    @Bean
    McpSyncServerCustomizer inputValidation() {
        var delegate = McpJsonDefaults.getSchemaValidator();
        return server -> server.validateToolInputs(true).jsonSchemaValidator(new JsonSchemaValidator() {
            @Override
            public ValidationResponse validate(Map<String, Object> schema, Object value) {
                var result = delegate.validate(schema, value);
                return result.valid() ? result : ValidationResponse.asInvalid("INVALID_FILE_FIELDS");
            }

            @Override
            public ValidationResponse validateSchema(Map<String, Object> schema) {
                return delegate.validateSchema(schema);
            }
        });
    }
}
