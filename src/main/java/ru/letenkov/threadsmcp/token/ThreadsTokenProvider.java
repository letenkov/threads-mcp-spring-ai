package ru.letenkov.threadsmcp.token;

import ru.letenkov.threadsmcp.config.ThreadsProperties;

@FunctionalInterface
public interface ThreadsTokenProvider {
    TokenState current();

    default void authorizationRejected(TokenState snapshot) {}

    static ThreadsTokenProvider environment(ThreadsProperties api, TokenState.Kind kind) {
        var state = new TokenState(api.accessToken(), kind, null, null, null, null);
        return () -> state;
    }
}
