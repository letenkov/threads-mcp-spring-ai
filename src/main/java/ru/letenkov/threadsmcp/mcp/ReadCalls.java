package ru.letenkov.threadsmcp.mcp;

import java.time.Clock;
import java.util.Optional;
import java.util.function.Function;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.springframework.ai.mcp.annotation.context.McpSyncRequestContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import ru.letenkov.threadsmcp.client.ThreadsApiClient;

@Component
final class ReadCalls {
    private final ThreadsApiClient client;
    private final ReadKeys keys;
    private final ReadLoopGuard guard;

    ReadCalls(
            ThreadsApiClient client,
            ReadKeys keys,
            ReadLoopSettings settings,
            Optional<Clock> clock,
            ObjectProvider<MeterRegistry> meters) {
        this.client = client;
        this.keys = keys;
        this.guard = new ReadLoopGuard(settings, clock.orElseGet(Clock::systemUTC));
        meters.ifUnique(
                registry -> FunctionCounter.builder("threads.loop.rejected", guard, ReadLoopGuard::rejectedCalls)
                        .description("MCP reads rejected locally by loop protection")
                        .register(registry));
    }

    CallToolResult call(McpSyncRequestContext context, Function<ThreadsApiClient, ?> action) {
        // The client enters this callback only after validating the arguments and checking the shared quota.
        var scoped = client.forRead((verifyOwner, mainRead) -> {
            var key = keys.key(context.exchange(), (CallToolRequest) context.request());
            return guard.execute(key, verifyOwner, mainRead);
        });
        return ToolResults.call(() -> action.apply(scoped));
    }
}
