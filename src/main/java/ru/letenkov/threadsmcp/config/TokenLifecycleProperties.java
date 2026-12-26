package ru.letenkov.threadsmcp.config;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

import ru.letenkov.threadsmcp.token.TokenState;

@ConfigurationProperties("threads.token")
public record TokenLifecycleProperties(
        boolean managementEnabled,
        boolean autoRefreshEnabled,
        boolean sharedEnabled,
        int refreshThresholdDays,
        Duration refreshCheckInterval,
        Storage storageType,
        String storagePath,
        TokenState.Kind kind,
        List<Duration> warningIntervals) {
    public enum Storage {
        ENVIRONMENT,
        FILE
    }

    public TokenLifecycleProperties {
        if (storageType == null
                || kind == null
                || autoRefreshEnabled && !managementEnabled
                || managementEnabled != (storageType == Storage.FILE)) {
            throw new IllegalArgumentException("Managed tokens require file storage, auto-refresh requires management");
        }
        if (sharedEnabled && (!autoRefreshEnabled || kind == TokenState.Kind.SHORT)) {
            throw new IllegalArgumentException("Shared tokens require auto-refresh without bootstrap");
        }
        if (storageType == Storage.FILE) {
            if (storagePath == null
                    || storagePath.isBlank()
                    || !Path.of(storagePath).isAbsolute()
                    || Path.of(storagePath).getFileName() == null) {
                throw new IllegalArgumentException("Token storage requires an absolute file path");
            }
        } else if (storagePath != null && !storagePath.isBlank()) {
            throw new IllegalArgumentException("A storage path requires file storage");
        }
        if (refreshThresholdDays <= 0
                || refreshCheckInterval == null
                || !refreshCheckInterval.isPositive()
                || refreshCheckInterval.compareTo(Duration.ofDays(refreshThresholdDays)) >= 0) {
            throw new IllegalArgumentException("Check interval must be positive and shorter than the refresh window");
        }
        if (warningIntervals == null
                || warningIntervals.isEmpty()
                || warningIntervals.stream().anyMatch(d -> d == null || !d.isPositive())) {
            throw new IllegalArgumentException("Expected positive warning intervals");
        }
        warningIntervals = List.copyOf(warningIntervals);
    }

    @Override
    public String toString() {
        return "TokenLifecycleProperties[redacted]";
    }
}
