package ru.letenkov.threadsmcp;

import io.micrometer.core.instrument.MeterRegistry;

import static org.junit.jupiter.api.Assertions.assertFalse;

public final class RedactionAssertions {
    private RedactionAssertions() {}

    public static void assertClean(String surface, String text, String... markers) {
        for (String marker : markers) {
            assertFalse(text.contains(marker), "Sensitive fixture value in " + surface);
        }
    }

    public static void assertCleanMeters(MeterRegistry registry, String... markers) {
        assertFalse(registry.getMeters().isEmpty(), "Expected registered meters");
        for (var meter : registry.getMeters()) {
            var id = meter.getId();
            assertClean(
                    "meter metadata", id.getName() + id.getTags() + id.getDescription() + id.getBaseUnit(), markers);
        }
    }
}
