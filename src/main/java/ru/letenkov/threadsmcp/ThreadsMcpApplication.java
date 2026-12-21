package ru.letenkov.threadsmcp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point of the local STDIO MCP server.
 */
@SpringBootApplication
@EnableConfigurationProperties(ThreadsProperties.class)
public class ThreadsMcpApplication {

    @Bean
    ThreadsApiClient threadsApiClient(ThreadsProperties properties) {
        return ThreadsApiClient.create(properties);
    }

    public static void main(String[] args) {
        SpringApplication.run(ThreadsMcpApplication.class, args);
    }
}
