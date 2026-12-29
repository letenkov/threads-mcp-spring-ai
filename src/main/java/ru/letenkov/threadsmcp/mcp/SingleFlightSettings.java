package ru.letenkov.threadsmcp.mcp;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("threads.resilience.single-flight")
record SingleFlightSettings(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("32") int maxKeys,
        @DefaultValue("8") int maxWaitersPerKey) {
    SingleFlightSettings {
        if (maxKeys < 1 || maxWaitersPerKey < 1) {
            throw new IllegalArgumentException("Single flight limits must be positive");
        }
    }
}
