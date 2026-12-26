package ru.letenkov.threadsmcp;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Optional;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.config.TokenLifecycleProperties;
import ru.letenkov.threadsmcp.token.DesktopImport;
import ru.letenkov.threadsmcp.token.FileTokenStore;
import ru.letenkov.threadsmcp.token.ImageMaintenance;
import ru.letenkov.threadsmcp.token.ManagedTokenProvider;
import ru.letenkov.threadsmcp.token.PublishMaintenance;
import ru.letenkov.threadsmcp.token.ThreadsTokenProvider;
import ru.letenkov.threadsmcp.token.TokenLifecycleService;

/**
 * STDIO by default. The streamable-http profile enables authenticated HTTP.
 */
@SpringBootApplication
@EnableConfigurationProperties({ThreadsProperties.class, TokenLifecycleProperties.class})
public class ThreadsMcpApplication {

    @Bean
    ThreadsTokenProvider threadsTokenProvider(
            ThreadsProperties api,
            TokenLifecycleProperties settings,
            Environment env,
            Optional<ApplicationArguments> launch) {
        boolean desktop = launch.map(args -> DesktopImport.requested(args.getSourceArgs()))
                .orElse(false);
        if (desktop != env.getProperty("threads.desktop-import", Boolean.class, false)
                || desktop && !settings.sharedEnabled()) {
            throw new IllegalStateException("Desktop import requires explicit shared STDIO launch");
        }
        // The binder also accepts "yes" and "on", while the lifecycle conditions require literal booleans.
        if (!Boolean.toString(settings.sharedEnabled())
                .equalsIgnoreCase(env.getProperty("threads.token.shared-enabled", "false"))) {
            throw new IllegalStateException("Use true or false for shared token management");
        }
        if (settings.managementEnabled()) {
            if (api.expectedUserId().isEmpty()) {
                throw new IllegalStateException("Managed tokens require THREADS_USER_ID");
            }
            if (settings.sharedEnabled()) {
                if (env.matchesProfiles("streamable-http")
                        || !"none".equalsIgnoreCase(env.getProperty("spring.main.web-application-type"))
                        || !env.getProperty("spring.ai.mcp.server.stdio", Boolean.class, false)
                        || !env.getProperty("spring.ai.mcp.server.enabled", Boolean.class, false)
                        || env.getProperty("threads.write-enabled", Boolean.class, false)
                        || env.getProperty("threads.bootstrap.smoke-enabled", Boolean.class, false)
                        || !api.accessToken().isEmpty()) {
                    throw new IllegalStateException("Shared tokens require read-only STDIO without ping or bootstrap");
                }
                try {
                    if (desktop) {
                        try {
                            DesktopImport.initialize(api, settings);
                        } catch (IOException | RuntimeException failure) {
                            throw new IllegalStateException(
                                    "Desktop setup failed. Check private files, owner and long-lived token");
                        }
                    }
                    return ManagedTokenProvider.Shared.open(settings, api.expectedUserId(), Clock.systemUTC());
                } catch (IOException failure) {
                    throw new IllegalStateException("Check existing v2 storage, owner, locks and renewal policy");
                }
            }
            try {
                return new ManagedTokenProvider(
                        new FileTokenStore(Path.of(settings.storagePath()), api.expectedUserId()), Clock.systemUTC());
            } catch (IOException | UnsupportedOperationException failure) {
                throw new IllegalStateException("Check token file location, private permissions and exclusive access");
            }
        }
        return ThreadsTokenProvider.environment(api, settings.kind());
    }

    @Bean
    @ConditionalOnProperty(prefix = "threads", name = "desktop-import", havingValue = "true")
    DesktopImport.Permissions desktopPermissions(ThreadsProperties api, ThreadsTokenProvider tokens)
            throws IOException {
        // Resolve only after the importer has removed the one-time token and opened the shared store.
        if (!(tokens instanceof ManagedTokenProvider.Shared)) {
            throw new IllegalStateException("Expected shared tokens");
        }
        return DesktopImport.permissions(api.expectedUserId());
    }

    @Bean
    ThreadsApiClient threadsApiClient(ThreadsProperties properties, ThreadsTokenProvider tokens) {
        return ThreadsApiClient.create(properties, tokens);
    }

    @Bean
    @ConditionalOnProperty(prefix = "threads.token", name = "management-enabled", havingValue = "true")
    @ConditionalOnProperty(
            prefix = "threads.token",
            name = "shared-enabled",
            havingValue = "false",
            matchIfMissing = true)
    TokenLifecycleService tokenLifecycleService(
            ThreadsTokenProvider tokens,
            ThreadsApiClient client,
            ThreadsProperties api,
            TokenLifecycleProperties settings) {
        return ((ManagedTokenProvider) tokens).start(client, api, settings, System::getenv);
    }

    @Bean
    @ConditionalOnProperty(prefix = "threads.token", name = "management-enabled", havingValue = "true")
    @ConditionalOnProperty(
            prefix = "threads.token",
            name = "shared-enabled",
            havingValue = "false",
            matchIfMissing = true)
    ThreadPoolTaskScheduler taskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setDaemon(true); // STDIO must terminate on EOF.
        scheduler.setThreadNamePrefix("threads-token-");
        return scheduler;
    }

    @Bean
    @ConditionalOnProperty(prefix = "threads.token", name = "shared-enabled", havingValue = "true")
    InitializingBean sharedRenewal(
            ThreadsTokenProvider tokens, ThreadsApiClient client, Optional<DesktopImport.Permissions> desktop) {
        return () -> ((ManagedTokenProvider.Shared) tokens).startRenewal(client, desktop.isPresent());
    }

    public static void main(String[] args) {
        if (java.util.Arrays.asList(args).contains("--check-image-connection")) {
            System.exit(ru.letenkov.threadsmcp.token.ImageConnectionCommand.run(args));
            return;
        }
        if (args.length > 0
                && (args[0].equals("--inspect-image-simulations")
                        || args[0].equals("--inspect-image-publications")
                        || args[0].equals("--reconcile-image-publication"))) {
            ImageMaintenance.run(args);
            return;
        }
        if (args.length > 0 && args[0].equals("--reconcile-publication")) {
            PublishMaintenance.run(args);
            return;
        }
        SpringApplication.run(ThreadsMcpApplication.class, DesktopImport.arguments(args));
    }
}
