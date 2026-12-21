package ru.letenkov.threadsmcp.mcp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.springframework.ai.mcp.annotation.spring.SyncMcpAnnotationProviders;
import org.springframework.ai.mcp.customizer.McpSyncServerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class ToolConfiguration {
    @Bean
    List<SyncToolSpecification> threadsTools(ProfileTools profile, PostTools posts, ReplyTools replies,
                                            InsightsTools insights, Optional<WriteTools> writes,
                                            Optional<BootstrapTools> diagnostic) {
        List<Object> beans = new ArrayList<>(List.of(profile, posts, replies, insights));
        writes.ifPresent(beans::add);
        diagnostic.ifPresent(beans::add);
        return SyncMcpAnnotationProviders.toolSpecifications(beans).stream()
                .map(ToolConfiguration::strictInputs).toList();
    }

    private static SyncToolSpecification strictInputs(SyncToolSpecification spec) {
        Tool tool = spec.tool();
        var schema = new LinkedHashMap<>(tool.inputSchema());
        schema.put("additionalProperties", false);
        var strict = new Tool(tool.name(), tool.title(), tool.description(), schema,
                tool.outputSchema(), tool.annotations(), tool.meta(), tool.icons());
        return new SyncToolSpecification(strict, spec.callHandler());
    }

    @Bean
    McpSyncServerCustomizer inputValidation() {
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
