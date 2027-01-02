package ru.letenkov.threadsmcp.config;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;

import com.sun.management.OperatingSystemMXBean;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;

final class RuntimeMetrics {
    private static final Map<String, String> HELP = Map.ofEntries(
            Map.entry(
                    "threads.read.calls", "Completed MCP read calls by tool and outcome, including local rejections."),
            Map.entry("threads.read.duration", "MCP read duration in seconds including failures and retry waits."),
            Map.entry("threads.read.dispatches", "Outbound read attempts by tool and phase, including owner checks."),
            Map.entry("threads.read.active", "Tracked outbound read exchanges currently in progress."),
            Map.entry("threads.read.joined", "MCP reads joined to an existing in-flight request."),
            Map.entry("threads.read.rejected", "Read calls rejected by local safeguards by reason."),
            Map.entry("threads.read.retry.skipped", "Read retries skipped when the retry budget was exhausted."),
            Map.entry(
                    "threads.mcp.http.requests", "Completed HTTP requests to /mcp by result, including auth failures."),
            Map.entry("threads.read.upstream", "Outcomes of tracked outbound read attempts, including retries."),
            Map.entry(
                    "threads_token_expires_in_seconds",
                    "Seconds until known managed Threads token expiry, floored at zero."),
            Map.entry("process.uptime.seconds", "JVM uptime in seconds."),
            Map.entry("process.cpu.usage", "Recent JVM process CPU usage as a ratio from zero to one."),
            Map.entry(
                    "process.memory.committed.virtual.bytes", "Committed virtual memory of the JVM process in bytes."),
            Map.entry("jvm.heap.used.bytes", "Heap memory used in bytes."),
            Map.entry("jvm.heap.committed.bytes", "Heap memory committed in bytes."),
            Map.entry("jvm.nonheap.used.bytes", "Non-heap memory used in bytes."),
            Map.entry("jvm.threads.live", "Current live JVM platform threads including daemon threads."),
            Map.entry("jvm.gc.collections", "Completed garbage collections across all collectors."),
            Map.entry("jvm.gc.collection.seconds", "Accumulated collection time in seconds across all collectors."));

    private final List<GarbageCollectorMXBean> collectors;

    RuntimeMetrics(MeterRegistry registry) {
        registry.gauge(
                "process.uptime.seconds", ManagementFactory.getRuntimeMXBean(), bean -> bean.getUptime() / 1000.0);
        if (ManagementFactory.getOperatingSystemMXBean() instanceof OperatingSystemMXBean os) {
            registry.gauge("process.cpu.usage", os, bean -> available(bean.getProcessCpuLoad()));
            registry.gauge(
                    "process.memory.committed.virtual.bytes",
                    os,
                    bean -> available(bean.getCommittedVirtualMemorySize()));
        }
        var memory = ManagementFactory.getMemoryMXBean();
        registry.gauge(
                "jvm.heap.used.bytes", memory, bean -> bean.getHeapMemoryUsage().getUsed());
        registry.gauge("jvm.heap.committed.bytes", memory, bean -> bean.getHeapMemoryUsage()
                .getCommitted());
        registry.gauge("jvm.nonheap.used.bytes", memory, bean -> bean.getNonHeapMemoryUsage()
                .getUsed());
        registry.gauge("jvm.threads.live", ManagementFactory.getThreadMXBean(), bean -> bean.getThreadCount());
        collectors = ManagementFactory.getGarbageCollectorMXBeans();
        if (!collectors.isEmpty()) {
            FunctionCounter.builder(
                            "jvm.gc.collections",
                            collectors,
                            beans -> total(beans, GarbageCollectorMXBean::getCollectionCount))
                    .register(registry);
            FunctionCounter.builder(
                            "jvm.gc.collection.seconds",
                            collectors,
                            beans -> total(beans, GarbageCollectorMXBean::getCollectionTime) / 1000.0)
                    .register(registry);
        }
    }

    static Meter.Id describe(Meter.Id id) {
        String help = HELP.get(id.getName());
        return help == null
                ? id
                : new Meter.Id(id.getName(), Tags.of(id.getTags()), id.getBaseUnit(), help, id.getType());
    }

    private static double available(double value) {
        return value < 0 ? Double.NaN : value;
    }

    private static double total(
            List<GarbageCollectorMXBean> collectors, ToLongFunction<GarbageCollectorMXBean> metric) {
        double sum = 0;
        for (var collector : collectors) {
            sum += available(metric.applyAsLong(collector));
        }
        return sum;
    }
}
