package ru.letenkov.threadsmcp;

import java.io.IOException;
import java.util.Optional;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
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
import ru.letenkov.threadsmcp.token.ManagedTokenProvider;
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
        return TokenProviderFactory.create(api, settings, env, desktop);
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
    ThreadsApiClient threadsApiClient(
            ThreadsProperties properties,
            ThreadsTokenProvider tokens,
            @Value("${threads.resilience.concurrency.max-concurrent-reads:4}") int maxReads,
            @Value("${threads.resilience.retry.max-retries-per-minute:5}") int maxRetries) {
        return ThreadsApiClient.create(properties, tokens, maxReads, maxRetries);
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
        if (OwnerCommands.runIfRequested(args)) {
            return;
        }
        SpringApplication.run(ThreadsMcpApplication.class, DesktopImport.arguments(args));
    }
}
