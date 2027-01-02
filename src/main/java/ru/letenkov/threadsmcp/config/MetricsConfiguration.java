package ru.letenkov.threadsmcp.config;

import java.util.Set;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.config.MeterFilterReply;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

@Configuration(proxyBeanMethods = false)
@Profile("streamable-http")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "threads.metrics", name = "enabled", havingValue = "true")
class MetricsConfiguration {
    @Bean
    PrometheusMeterRegistry metricsRegistry() {
        var registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        registry.config().meterFilter(new ExportFilter());
        return registry;
    }

    @Bean
    RuntimeMetrics runtimeMetrics(PrometheusMeterRegistry registry) {
        return new RuntimeMetrics(registry);
    }

    @Bean
    @Order(1)
    SecurityFilterChain metricsSecurity(
            HttpSecurity http,
            PrometheusMeterRegistry registry,
            ObjectProvider<MeterRegistry> registries,
            @Value("${threads.metrics.token-file:}") String file)
            throws Exception {
        if (registries.getIfUnique() != registry || registries.stream().count() != 1) {
            throw new IllegalStateException("Expected one metrics registry");
        }
        var endpoint = new MetricsEndpoint(file, registry);
        return http.securityMatcher(request ->
                        "GET".equals(request.getMethod()) && "/internal/metrics".equals(request.getRequestURI()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .addFilterBefore(endpoint, AuthorizationFilter.class)
                .authorizeHttpRequests(auth -> auth.anyRequest().denyAll())
                .build();
    }

    @Bean
    McpRequestMetrics mcpRequestMetrics(PrometheusMeterRegistry registry) {
        return new McpRequestMetrics(registry);
    }

    private static final class ExportFilter implements MeterFilter {
        private static final Set<String> TOOLS = Set.of(
                "threads_get_profile",
                "threads_get_threads",
                "threads_get_thread",
                "threads_get_replies",
                "threads_get_conversation",
                "threads_get_mentions",
                "threads_get_insights",
                "threads_search_posts");

        @Override
        public Meter.Id map(Meter.Id id) {
            return RuntimeMetrics.describe(id);
        }

        @Override
        public MeterFilterReply accept(Meter.Id id) {
            int size = id.getTags().size();
            String tool = id.getTag("tool");
            boolean read = tool != null && TOOLS.contains(tool);
            boolean allowed =
                    switch (id.getName()) {
                        case "threads.read.calls" -> read && size == 2 && matches(id, "outcome", "success", "error");
                        case "threads.read.duration", "threads.read.joined" -> read && size == 1;
                        case "threads.read.dispatches" -> read
                                && size == 2
                                && matches(id, "phase", "owner", "main", "retry");
                        case "threads.read.active",
                                "threads_token_expires_in_seconds",
                                "process.uptime.seconds",
                                "process.cpu.usage",
                                "process.memory.committed.virtual.bytes",
                                "jvm.heap.used.bytes",
                                "jvm.heap.committed.bytes",
                                "jvm.nonheap.used.bytes",
                                "jvm.threads.live" -> size == 0 && id.getType() == Meter.Type.GAUGE;
                        case "jvm.gc.collections", "jvm.gc.collection.seconds" -> size == 0
                                && id.getType() == Meter.Type.COUNTER;
                        case "threads.read.rejected" -> size == 1
                                && matches(id, "reason", "quota", "loop", "concurrency", "circuit");
                        case "threads.read.retry.skipped" -> size == 1 && matches(id, "reason", "budget");
                        case "threads.mcp.http.requests" -> size == 1
                                && matches(id, "result", "2xx", "3xx", "4xx", "5xx", "aborted", "other");
                        case "threads.read.upstream" -> size == 1
                                && matches(
                                        id,
                                        "result",
                                        "success",
                                        "rate_limit",
                                        "api_error",
                                        "timeout",
                                        "transport_error");
                        default -> false;
                    };
            return allowed ? MeterFilterReply.ACCEPT : MeterFilterReply.DENY;
        }

        private static boolean matches(Meter.Id id, String key, String... values) {
            String tag = id.getTag(key);
            return tag != null && Set.of(values).contains(tag);
        }

        @Override
        public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
            if (!"threads.read.duration".equals(id.getName())) {
                return config;
            }
            // Micrometer configures timers in nanoseconds.
            return DistributionStatisticConfig.builder()
                    .serviceLevelObjectives(
                            10e6, 25e6, 50e6, 100e6, 250e6, 500e6, 1e9, 2.5e9, 5e9, 10e9, 15e9, 30e9, 60e9, 120e9,
                            300e9)
                    .build()
                    .merge(config);
        }
    }
}
