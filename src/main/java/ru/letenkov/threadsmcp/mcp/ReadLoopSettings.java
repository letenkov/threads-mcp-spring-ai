package ru.letenkov.threadsmcp.mcp;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("threads.loop")
record ReadLoopSettings(
        @DefaultValue("2") int threshold, @DefaultValue("30s") Duration window, @DefaultValue("60s") Duration block) {
    ReadLoopSettings {
        if (threshold < 2 || threshold > 100 || !valid(window) || !valid(block)) {
            throw new IllegalArgumentException("Expected a loop threshold of 2–100 and durations from 1ms to 24h");
        }
    }

    private static boolean valid(Duration value) {
        return value != null && value.compareTo(Duration.ofMillis(1)) >= 0 && value.compareTo(Duration.ofDays(1)) <= 0;
    }
}
