package ru.letenkov.threadsmcp.service;

import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

import static org.junit.jupiter.api.Assertions.assertThrows;

class DesktopPublishingConfigurationTest {
    @Test
    void rejectsMissingOrRepeatedLauncherOptIn() {
        var config = new DesktopPublishingConfiguration();
        String flag = "--threads.desktop-publishing=true";
        for (var args : new DefaultApplicationArguments[] {
            new DefaultApplicationArguments(), new DefaultApplicationArguments(flag, flag)
        }) {
            assertThrows(IllegalStateException.class, () -> config.desktopPublishing(null, null, args));
        }
    }
}
