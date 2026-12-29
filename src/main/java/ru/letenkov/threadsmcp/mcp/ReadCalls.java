package ru.letenkov.threadsmcp.mcp;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.springframework.ai.mcp.annotation.context.McpSyncRequestContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import ru.letenkov.threadsmcp.client.ReadMetrics;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;

@Component
final class ReadCalls {
    private final ThreadsApiClient client;
    private final ReadKeys keys;
    private final ReadLoopGuard guard;
    private final Map<String, ReadMetrics> metrics;
    private final Map<String, ReadCircuit> circuits = new HashMap<>();

    ReadCalls(
            ThreadsApiClient client,
            ReadKeys keys,
            ReadLoopSettings settings,
            ReadCircuitSettings circuitSettings,
            Optional<Clock> clock,
            ObjectProvider<MeterRegistry> meters) {
        this.client = client;
        this.keys = keys;
        this.guard = new ReadLoopGuard(settings, clock.orElseGet(Clock::systemUTC));
        for (String tool : ReadMetrics.TOOLS) {
            circuits.put(tool, new ReadCircuit(circuitSettings, System::nanoTime));
        }
        var registry = meters.getIfUnique();
        if (registry == null) {
            metrics = Map.of();
        } else {
            metrics = ReadMetrics.bind(registry);
            FunctionCounter.builder("threads.loop.rejected", guard, ReadLoopGuard::rejectedCalls)
                    .description("MCP reads rejected locally by loop protection")
                    .register(registry);
        }
    }

    CallToolResult call(McpSyncRequestContext context, Function<ThreadsApiClient, ?> action) {
        var request = (CallToolRequest) context.request();
        var measurement = metrics.getOrDefault(request.name(), ReadMetrics.DISABLED);
        // The client enters this callback only after validating the arguments and checking the shared quota.
        var call = circuits.get(request.name()).new Call((verifyOwner, mainRead) -> {
            var key = keys.key(context.exchange(), request);
            return guard.execute(key, verifyOwner, mainRead);
        });
        var scoped = client.forRead(measurement, call);
        return ToolResults.call(() -> measurement.measure(() -> call.measure(() -> action.apply(scoped))));
    }
}
