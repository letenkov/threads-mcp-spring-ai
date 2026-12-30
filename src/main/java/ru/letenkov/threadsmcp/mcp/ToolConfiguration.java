package ru.letenkov.threadsmcp.mcp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import org.springframework.ai.mcp.annotation.spring.SyncMcpAnnotationProviders;
import org.springframework.ai.mcp.customizer.McpServerCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import ru.letenkov.threadsmcp.service.DesktopImages;
import ru.letenkov.threadsmcp.service.DesktopPublishing;
import ru.letenkov.threadsmcp.token.DesktopImport;
import ru.letenkov.threadsmcp.token.DesktopImport.Operation;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ReadLoopSettings.class, ReadCircuitSettings.class, SingleFlightSettings.class})
class ToolConfiguration {
    @Bean
    List<SyncToolSpecification> threadsTools(
            LocalTrending trending,
            ProfileTools profile,
            PostTools posts,
            ReplyTools replies,
            Optional<OutgoingReplyTools> outgoing,
            InsightsTools insights,
            Optional<WriteTools> writes,
            Optional<BootstrapTools> diagnostic,
            Optional<DesktopImport.Permissions> desktop,
            Optional<DesktopPublishing> publishing,
            Optional<DesktopImages> images) {
        List<Object> beans = new ArrayList<>(List.of(profile, posts, replies, insights));
        outgoing.ifPresent(beans::add);
        if (desktop.isPresent()) {
            if (writes.isPresent() || diagnostic.isPresent()) {
                throw new IllegalStateException("Invalid Desktop tools");
            }
            beans.addAll(desktopTools(desktop.get(), publishing, images));
        } else {
            writes.ifPresent(beans::add);
            diagnostic.ifPresent(beans::add);
        }
        boolean liveImages = images.map(DesktopImages::live).orElse(false);
        var specs = SyncMcpAnnotationProviders.toolSpecifications(beans).stream()
                .map(spec -> describeTool(spec, liveImages))
                .collect(Collectors.toCollection(ArrayList::new));
        trending.specification().ifPresent(specs::add);
        return List.copyOf(specs);
    }

    private static List<Object> desktopTools(
            DesktopImport.Permissions permissions,
            Optional<DesktopPublishing> publishing,
            Optional<DesktopImages> images) {
        List<Object> beans = new ArrayList<>();
        // All Desktop writes share one pending confirmation per server.
        var tools = new DesktopTools(permissions, publishing);
        if (permissions.registered(Operation.POST)) {
            beans.add(new DesktopTools.Post(tools));
        }
        images.filter(DesktopImages::registered)
                .ifPresent(service -> beans.add(new ImageTools(permissions, service, tools.waiting)));
        if (permissions.registered(Operation.REPLY)) {
            beans.add(new DesktopTools.Reply(tools));
        }
        return beans;
    }

    private static SyncToolSpecification describeTool(SyncToolSpecification spec, boolean liveImages) {
        Tool tool = spec.tool();
        var schema = new LinkedHashMap<>(tool.inputSchema());
        schema.put("additionalProperties", false);
        var hints = annotations(tool, liveImages);
        // Keep the display name consistent for clients using either title field.
        var strict = new Tool(
                tool.name(),
                hints.title(),
                tool.description(),
                schema,
                tool.outputSchema(),
                hints,
                tool.meta(),
                tool.icons());
        return new SyncToolSpecification(strict, spec.callHandler());
    }

    private static ToolAnnotations annotations(Tool tool, boolean liveImages) {
        var hints = tool.annotations();
        if (liveImages || !tool.name().equals("threads_publish_image")) {
            return hints;
        }
        // Simulation still consumes the single-use draft, but never contacts Meta.
        return new ToolAnnotations(
                "Simulate a Threads image post",
                hints.readOnlyHint(),
                hints.destructiveHint(),
                hints.idempotentHint(),
                false,
                hints.returnDirect());
    }

    @Bean
    McpServerCustomizer<McpServer.SyncSpecification<?>> inputValidation() {
        // The SDK logs validation messages and returns them before invoking the tool.
        var delegate = McpJsonDefaults.getSchemaValidator();
        return server -> server.validateToolInputs(true).jsonSchemaValidator(new JsonSchemaValidator() {
            @Override
            public ValidationResponse validate(Map<String, Object> schema, Object value) {
                var result = delegate.validate(schema, value);
                return result.valid() ? result : ValidationResponse.asInvalid("INVALID_ARGUMENT");
            }

            @Override
            public ValidationResponse validateSchema(Map<String, Object> schema) {
                return delegate.validateSchema(schema);
            }
        });
    }
}
