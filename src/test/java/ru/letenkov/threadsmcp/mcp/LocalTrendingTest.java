package ru.letenkov.threadsmcp.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.micrometer.core.instrument.MeterRegistry;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.mock.env.MockEnvironment;

import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.token.AppAccessToken;
import ru.letenkov.threadsmcp.token.DesktopImport;

import static java.nio.file.attribute.PosixFilePermissions.fromString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@EnabledOnOs({OS.LINUX, OS.MAC})
class LocalTrendingTest {
    private final MockEnvironment env = new MockEnvironment()
            .withProperty("spring.main.web-application-type", "none")
            .withProperty("spring.ai.mcp.server.stdio", "true");
    private final ThreadsApiClient client = mock(ThreadsApiClient.class);
    private final ReadCalls reads = new ReadCalls(
            client,
            new ReadKeys(true),
            new ReadLoopSettings(2, Duration.ofSeconds(30), Duration.ofMinutes(1)),
            new ReadCircuitSettings(20, 10, 50, Duration.ofSeconds(30)),
            new SingleFlightSettings(false, 32, 8),
            Optional.of(Clock.systemUTC()),
            new DefaultListableBeanFactory().getBeanProvider(MeterRegistry.class));
    private final LocalTrending local = new LocalTrending(env, Optional.empty(), reads);
    private Path home;
    private Path file;

    @BeforeEach
    void prepare(@TempDir Path temp) throws IOException {
        home = temp.toRealPath();
        var directory = Files.createDirectories(home.resolve(".threads-mcp/apps/default"));
        Files.setPosixFilePermissions(directory, fromString("rwx------"));
        file = Files.writeString(directory.resolve("app.token"), "synthetic-app-token");
        Files.setPosixFilePermissions(file, fromString("rw-------"));
    }

    @Test
    void requiresLiteralOptInAndPrivateFile() throws IOException {
        assertTrue(local.specification(home).isEmpty());
        env.setProperty("threads.trending-enabled", "yes");
        assertTrue(local.specification(home).isEmpty());
        env.setProperty("threads.trending-enabled", "true");
        assertTrue(local.specification(home).isPresent());
        env.setProperty("threads.trending-application", "other");
        assertTrue(local.specification(home).isEmpty());
        env.setProperty("threads.trending-application", "../default");
        assertTrue(local.specification(home).isEmpty());
        env.setProperty("threads.trending-application", "default");
        Files.setPosixFilePermissions(file, fromString("rw-r--r--"));
        assertTrue(local.specification(home).isEmpty());
    }

    @Test
    void httpNeverRegistersEvenWithOptInAndValidFile() {
        env.setProperty("threads.trending-enabled", "true");
        env.setActiveProfiles("streamable-http");
        assertTrue(local.specification(home).isEmpty());
        env.setActiveProfiles("default");
        env.setProperty("spring.main.web-application-type", "servlet");
        assertTrue(local.specification(home).isEmpty());
    }

    @Test
    void desktopRequiresOwnGrantAndRechecksBeforeDispatch() {
        var permissions = mock(DesktopImport.Permissions.class);
        var desktop = new LocalTrending(env, Optional.of(permissions), reads);
        env.setProperty("threads.desktop-import", "true");
        env.setProperty("threads.trending-enabled", "true");
        assertTrue(desktop.specification(home).isEmpty());
        when(permissions.allowsTrending()).thenReturn(true, true, false);
        when(client.trendingTopics(eq("US"), any(AppAccessToken.class))).thenReturn(List.of());
        var spec = desktop.specification(home).orElseThrow();
        var request = new CallToolRequest("threads_get_trending_topics", Map.of("countryCode", "US"));
        assertEquals(false, spec.callHandler().apply(null, request).isError());
        assertTrue(spec.callHandler().apply(null, request).isError());
        verify(client, times(1)).trendingTopics(eq("US"), any(AppAccessToken.class));
    }
}
