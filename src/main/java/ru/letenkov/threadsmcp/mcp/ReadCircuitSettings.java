package ru.letenkov.threadsmcp.mcp;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("threads.resilience.circuit")
record ReadCircuitSettings(
        @DefaultValue("20") int windowSize,
        @DefaultValue("10") int minimumCalls,
        @DefaultValue("50") int failureRatePercent,
        @DefaultValue("30s") Duration openDuration) {
    ReadCircuitSettings {
        if (minimumCalls < 1
                || minimumCalls > windowSize
                || failureRatePercent < 1
                || failureRatePercent > 100
                || openDuration == null
                || !openDuration.isPositive()
                || openDuration.compareTo(Duration.ofNanos(Long.MAX_VALUE)) > 0) {
            throw new IllegalArgumentException("Invalid Threads read circuit settings");
        }
    }
}
