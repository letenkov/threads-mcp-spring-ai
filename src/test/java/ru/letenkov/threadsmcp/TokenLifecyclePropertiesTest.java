package ru.letenkov.threadsmcp;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.config.TokenLifecycleConfiguration;
import ru.letenkov.threadsmcp.config.TokenLifecycleProperties;
import ru.letenkov.threadsmcp.token.ThreadsTokenProvider;
import ru.letenkov.threadsmcp.token.TokenState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenLifecyclePropertiesTest {
    private TokenLifecycleProperties bind(String... settings) throws IOException {
        var env = new MockEnvironment();
        for (String setting : settings) {
            var pair = setting.split("=", 2);
            env.setProperty(pair[0], pair[1]);
        }
        var yaml = new YamlPropertySourceLoader().load("test", new ClassPathResource("application.yml"));
        env.getPropertySources().addLast(yaml.getFirst());
        return Binder.get(env)
                .bind("threads.token", TokenLifecycleProperties.class)
                .get();
    }

    @Test
    void manualDefaults() throws IOException {
        var options = bind();
        assertFalse(options.managementEnabled());
        assertFalse(options.sharedEnabled());
        assertFalse(options.autoRefreshEnabled());
        assertEquals(TokenLifecycleProperties.Storage.ENVIRONMENT, options.storageType());
        assertEquals(TokenState.Kind.UNKNOWN, options.kind());
        assertEquals(7, options.refreshThresholdDays());
        assertEquals(Duration.ofHours(6), options.refreshCheckInterval());
        assertEquals(List.of(Duration.ofDays(7), Duration.ofDays(3), Duration.ofDays(1)), options.warningIntervals());
        var api = new ThreadsProperties("fixture", "", "v1.0", Duration.ofSeconds(5), Duration.ofSeconds(30));
        var provider =
                new ThreadsMcpApplication().threadsTokenProvider(api, options, new MockEnvironment(), Optional.empty());
        assertEquals("fixture", provider.current().accessToken());
    }

    private TokenLifecycleProperties sharedSettings() throws IOException {
        return bind(
                "threads.token.management-enabled=true",
                "threads.token.auto-refresh-enabled=true",
                "threads.token.shared-enabled=true",
                "threads.token.storage-type=file",
                "threads.token.storage-path="
                        + java.nio.file.Path.of("token.json").toAbsolutePath());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "spring.main.web-application-type=servlet",
                "spring.ai.mcp.server.stdio=false",
                "spring.ai.mcp.server.enabled=false",
                "threads.write-enabled=true",
                "threads.bootstrap.smoke-enabled=true"
            })
    void incompatibleSharedModeFailsBeforeOpeningStorage(String override) throws IOException {
        var settings = sharedSettings();
        var env = new MockEnvironment()
                .withProperty("threads.token.shared-enabled", "true")
                .withProperty("spring.main.web-application-type", "none")
                .withProperty("spring.ai.mcp.server.stdio", "true")
                .withProperty("spring.ai.mcp.server.enabled", "true");
        var pair = override.split("=", 2);
        env.setProperty(pair[0], pair[1]);
        var api = new ThreadsProperties("", "42", "v1.0", Duration.ofSeconds(5), Duration.ofSeconds(30));
        var failure = assertThrows(IllegalStateException.class, () -> new ThreadsMcpApplication()
                .threadsTokenProvider(api, settings, env, Optional.empty()));
        assertEquals("Shared tokens require read-only STDIO without ping or bootstrap", failure.getMessage());
    }

    @Test
    void desktopImportRequiresExplicitLaunchEvenWithSharedStorage() throws IOException {
        var options = sharedSettings();
        var api = new ThreadsProperties("", "42", "v1.0", Duration.ofSeconds(5), Duration.ofSeconds(30));
        var env = new MockEnvironment().withProperty("threads.desktop-import", "true");
        var failure = assertThrows(IllegalStateException.class, () -> new ThreadsMcpApplication()
                .threadsTokenProvider(api, options, env, Optional.empty()));
        assertTrue(failure.getMessage().contains("explicit shared STDIO launch"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "SHARED_ENABLED=true",
                "AUTO_REFRESH_ENABLED=true",
                "MANAGEMENT_ENABLED=true",
                "STORAGE_TYPE=file",
                "STORAGE_PATH=relative",
                "KIND=other",
                "REFRESH_THRESHOLD_DAYS=0",
                "REFRESH_CHECK_INTERVAL=PT0S",
                "REFRESH_CHECK_INTERVAL=P7D",
                "REFRESH_CHECK_INTERVAL=P8D",
                "WARNING_INTERVALS=PT0S"
            })
    void invalidSettings(String option) {
        assertThrows(BindException.class, () -> bind("THREADS_TOKEN_" + option));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "relative/path"})
    void fileRequiresAbsolutePath(String path) {
        assertThrows(
                BindException.class,
                () -> bind(
                        "THREADS_TOKEN_MANAGEMENT_ENABLED=true",
                        "THREADS_TOKEN_STORAGE_TYPE=file",
                        "THREADS_TOKEN_STORAGE_PATH=" + path));
    }

    @ParameterizedTest
    @ValueSource(strings = {"AUTO_REFRESH_ENABLED=false", "KIND=short"})
    void sharedRequiresRenewalWithoutExchange(String option) {
        assertThrows(
                BindException.class,
                () -> bind(
                        "THREADS_TOKEN_SHARED_ENABLED=true",
                        "THREADS_TOKEN_MANAGEMENT_ENABLED=true",
                        "THREADS_TOKEN_AUTO_REFRESH_ENABLED=true",
                        "THREADS_TOKEN_STORAGE_TYPE=file",
                        "THREADS_TOKEN_STORAGE_PATH=/private/fixture",
                        "THREADS_TOKEN_" + option));
    }

    @Test
    void schedulerDoesNotMaskProviderStartupFailure() {
        new ApplicationContextRunner()
                .withUserConfiguration(TokenLifecycleConfiguration.class)
                .withPropertyValues("threads.token.management-enabled=true")
                .withBean(ThreadsTokenProvider.class, () -> {
                    throw new IllegalStateException("Provider validation failed");
                })
                .run(context -> {
                    Throwable failure = context.getStartupFailure();
                    assertNotNull(failure);
                    while (failure.getCause() != null) {
                        failure = failure.getCause();
                    }
                    assertEquals("Provider validation failed", failure.getMessage());
                });
    }

    @Test
    void managedModeRequiresAccount() throws IOException {
        var path = java.nio.file.Path.of("private-fixture").toAbsolutePath().toString();
        var options = bind(
                "THREADS_TOKEN_MANAGEMENT_ENABLED=true",
                "THREADS_TOKEN_AUTO_REFRESH_ENABLED=true",
                "THREADS_TOKEN_STORAGE_TYPE=file",
                "THREADS_TOKEN_STORAGE_PATH=" + path,
                "THREADS_TOKEN_KIND=long",
                "THREADS_TOKEN_REFRESH_THRESHOLD_DAYS=5",
                "THREADS_TOKEN_REFRESH_CHECK_INTERVAL=PT1H",
                "THREADS_TOKEN_WARNING_INTERVALS=P2D,PT1H");
        assertTrue(options.autoRefreshEnabled());
        assertEquals(TokenState.Kind.LONG, options.kind());
        assertEquals(5, options.refreshThresholdDays());
        assertEquals(Duration.ofHours(1), options.refreshCheckInterval());
        assertEquals(List.of(Duration.ofDays(2), Duration.ofHours(1)), options.warningIntervals());
        assertFalse(options.toString().contains(path));
        var api = new ThreadsProperties("private-marker", "", "v1.0", Duration.ofSeconds(5), Duration.ofSeconds(30));
        var error = assertThrows(IllegalStateException.class, () -> new ThreadsMcpApplication()
                .threadsTokenProvider(api, options, new MockEnvironment(), Optional.empty()));
        assertFalse(error.getMessage().contains("private-marker"));
        assertTrue(error.getMessage().contains("THREADS_USER_ID"));
    }
}
