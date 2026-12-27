package ru.letenkov.threadsmcp.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("threads.api")
public record ThreadsProperties(
        String accessToken, String expectedUserId, String version, Duration connectTimeout, Duration readTimeout) {
    public ThreadsProperties {
        if (!"v1.0".equals(version)
                || (!expectedUserId.isEmpty() && !expectedUserId.matches("[0-9]{1,32}"))
                || !valid(connectTimeout)
                || !valid(readTimeout)) {
            throw new IllegalArgumentException("Invalid Threads version, account or timeout");
        }
    }

    private static boolean valid(Duration duration) {
        return duration.compareTo(Duration.ofMillis(1)) >= 0 && duration.compareTo(Duration.ofMinutes(5)) <= 0;
    }

    @Override
    public String toString() {
        return "ThreadsProperties[redacted]";
    }
}
