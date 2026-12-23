package ru.letenkov.threadsmcp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.config.TokenLifecycleProperties;
import ru.letenkov.threadsmcp.token.ThreadsTokenProvider;
import org.springframework.boot.autoconfigure.SpringBootApplication;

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
            throw new IllegalStateException("Managed Threads tokens are not available in this build");
        }
        return ThreadsTokenProvider.environment(api, settings.kind());
    }

    @Bean
    ThreadsApiClient threadsApiClient(ThreadsProperties properties) {
        return ThreadsApiClient.create(properties);
    }

    public static void main(String[] args) {
        SpringApplication.run(ThreadsMcpApplication.class, args);
    }
}
