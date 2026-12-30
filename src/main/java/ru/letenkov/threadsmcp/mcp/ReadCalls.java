package ru.letenkov.threadsmcp.mcp;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.springframework.ai.mcp.annotation.context.McpSyncRequestContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import ru.letenkov.threadsmcp.client.ReadMetrics;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.token.AppAccessToken;

@Component
final class ReadCalls {
    private final ThreadsApiClient client;
    private final ReadKeys keys;
    private final ReadLoopGuard guard;
    private final SingleFlight flights;
    private final Map<String, ReadMetrics> metrics;
    private final Map<String, ReadCircuit> circuits = new HashMap<>();

    ReadCalls(
            ThreadsApiClient client,
            ReadKeys keys,
            ReadLoopSettings settings,
            ReadCircuitSettings circuitSettings,
            SingleFlightSettings flightSettings,
            Optional<Clock> clock,
            ObjectProvider<MeterRegistry> meters) {
        this.client = client;
        this.flights = new SingleFlight(flightSettings);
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

    TrendingCatalog trending(AppAccessToken app, BooleanSupplier allowed) {
        return new TrendingCatalog(keys, guard, allowed, country -> client.trendingTopics(country, app));
    }

    CallToolResult call(McpSyncRequestContext context, Function<ThreadsApiClient, ?> action) {
        var request = (CallToolRequest) context.request();
        var measurement = metrics.getOrDefault(request.name(), ReadMetrics.DISABLED);
        var execution = new Execution(context, request, measurement);
        var scoped = client.forRead(measurement, execution.call);
        return ToolResults.call(() -> measurement.measure(() -> execution.call.measure(() -> action.apply(scoped))));
    }

    private final class Execution {
        private final McpSyncRequestContext context;
        private final CallToolRequest request;
        private final ReadMetrics measurement;
        private final ReadCircuit.Call call;

        Execution(McpSyncRequestContext context, CallToolRequest request, ReadMetrics measurement) {
            this.context = context;
            this.request = request;
            this.measurement = measurement;
            call = circuits.get(request.name()).new Call(this::execute, flights.enabled());
        }

        private JsonNode execute(Runnable verifyOwner, Supplier<JsonNode> mainRead) {
            var key = keys.key(context.exchange(), request);
            var ticket = guard.begin(key, verifyOwner);
            var verified = call.context();
            if (verified == null) {
                return ticket.run(mainRead);
            }
            SingleFlight.Lease lease;
            try {
                call.checkDispatch();
                lease = flights.join(key, verified, () -> call.measure(() -> ticket.run(mainRead), true));
            } catch (RuntimeException | Error failure) {
                ticket.detach();
                throw failure;
            }
            // Only the independent worker owns the final loop and circuit observations.
            call.transfer();
            if (!lease.leader()) {
                ticket.detach();
                measurement.joined();
            }
            return lease.await();
        }
    }
}
