package ru.letenkov.probe;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import org.springframework.ai.mcp.customizer.McpSyncServerCustomizer;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class PathProbe {
    private static final int LIMIT = 65536;

    public static void main(String[] args) {
        SpringApplication.run(PathProbe.class, args);
    }

    @Bean
    List<SyncToolSpecification> tools() {
        Map<String, Object> input = Map.of("type", "object", "properties",
                Map.of("path", Map.of("type", "string", "maxLength", 4096)),
                "required", List.of("path"), "additionalProperties", false);
        var tool = Tool.builder("threads_file_path_probe", input)
                .description("Check the attached test PNG using its exact local absolute path supplied by "
                        + "the client. Never guess, search, copy or upload. Stop if no path is available.")
                .annotations(new ToolAnnotations("Check test PNG", true, false, true, false, null)).build();
        return List.of(new SyncToolSpecification(tool, (exchange, request) -> check(request.arguments())));
    }

    private static CallToolResult error(String code) {
        return CallToolResult.builder().isError(true).addTextContent(code).build();
    }

    private static boolean matches(String property, ByteBuffer bytes) throws NoSuchAlgorithmException {
        var hash = MessageDigest.getInstance("SHA-256");
        hash.update(bytes);
        return HexFormat.of().formatHex(hash.digest()).equals(System.getProperty(property));
    }

    private static CallToolResult check(Map<String, Object> args) {
        if (args == null || !args.keySet().equals(Set.of("path"))
                || !(args.get("path") instanceof String value) || !value.startsWith("/")
                || value.length() > 4096 || !StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
            return error("INVALID_PATH");
        }
        try {
            // Reject other paths before making any filesystem query.
            if (!matches("probe.pathHash", StandardCharsets.UTF_8.encode(value))) {
                return error("PATH_NOT_ALLOWED");
            }
            Path path = Path.of(value);
            return inspect(path);
        } catch (IOException | SecurityException | NoSuchAlgorithmException e) {
            return error("FILE_UNAVAILABLE");
        }
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        for (Path parent = path.getParent(); parent != null; parent = parent.getParent()) {
            if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
        }
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    private static CallToolResult inspect(Path path) throws IOException, NoSuchAlgorithmException {
        var attrs = attributes(path);
        if (!attrs.isRegularFile() || attrs.fileKey() == null || attrs.size() > LIMIT
                || !Integer.valueOf(1).equals(Files.getAttribute(path, "unix:nlink", LinkOption.NOFOLLOW_LINKS))) {
            return error("FILE_NOT_ALLOWED");
        }
        ByteBuffer data = ByteBuffer.allocate(LIMIT + 1);
        try (var channel = Files.newByteChannel(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            while (data.hasRemaining() && channel.read(data) > 0) { /* bounded read */ }
        }
        if (!attrs.fileKey().equals(attributes(path).fileKey())) return error("FILE_MISMATCH");
        data.flip();
        if (data.remaining() < 24 || data.remaining() > LIMIT || data.getLong(0) != 0x89504E470D0A1A0AL
                || !matches("probe.pngHash", data.asReadOnlyBuffer())) return error("FILE_MISMATCH");
        return CallToolResult.builder().isError(false).addTextContent("PNG_VERIFIED")
                .structuredContent(Map.of("format", "PNG", "sizeBytes", data.remaining(),
                        "width", data.getInt(16), "height", data.getInt(20))).build();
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
