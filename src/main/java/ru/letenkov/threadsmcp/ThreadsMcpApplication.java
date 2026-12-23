package ru.letenkov.threadsmcp;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.config.TokenLifecycleProperties;
import ru.letenkov.threadsmcp.token.FileTokenStore;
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
    ThreadsTokenProvider threadsTokenProvider(ThreadsProperties api, TokenLifecycleProperties settings) {
        if (settings.managementEnabled()) {
            if (api.expectedUserId().isEmpty()) {
                throw new IllegalStateException("Managed tokens require THREADS_USER_ID");
            }
            try {
                return new ManagedTokenProvider(new FileTokenStore(Path.of(settings.storagePath()),
                        api.expectedUserId()), Clock.systemUTC());
            } catch (IOException | UnsupportedOperationException failure) {
                throw new IllegalStateException("Check token file location, private permissions and exclusive access");
            }
        }
        return ThreadsTokenProvider.environment(api, settings.kind());
    }

    @Bean
    ThreadsApiClient threadsApiClient(ThreadsProperties properties, ThreadsTokenProvider tokens) {
        return ThreadsApiClient.create(properties, tokens);
    }

    @Bean
    @ConditionalOnProperty(prefix = "threads.token", name = "management-enabled", havingValue = "true")
    TokenLifecycleService tokenLifecycleService(ThreadsTokenProvider tokens, ThreadsApiClient client,
                                                ThreadsProperties api, TokenLifecycleProperties settings) {
        return ((ManagedTokenProvider) tokens).start(client, api, settings, System::getenv);
    }

    @Bean
    @ConditionalOnProperty(prefix = "threads.token", name = "management-enabled", havingValue = "true")
    ThreadPoolTaskScheduler taskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setDaemon(true); // STDIO must terminate on EOF.
        scheduler.setThreadNamePrefix("threads-token-");
        return scheduler;
    }

    public static void main(String[] args) {
        SpringApplication.run(ThreadsMcpApplication.class, args);
    }
}
