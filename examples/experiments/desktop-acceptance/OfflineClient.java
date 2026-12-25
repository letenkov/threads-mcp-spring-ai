package ru.letenkov.threadsmcp.client;

import java.time.Clock;

import org.springframework.web.client.RestClient;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.token.TokenState;

public final class OfflineClient {
    private OfflineClient() {}

    public static ThreadsApiClient bind(ThreadsProperties api, RestClient mock, TokenState token) {
        return new ThreadsApiClient(api, mock, Clock.systemUTC(), () -> token);
    }
}
