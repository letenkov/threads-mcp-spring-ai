package ru.letenkov.threadsmcp;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;

import org.springframework.core.env.Environment;

import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.config.TokenLifecycleProperties;
import ru.letenkov.threadsmcp.token.DesktopImport;
import ru.letenkov.threadsmcp.token.FileTokenStore;
import ru.letenkov.threadsmcp.token.ManagedTokenProvider;
import ru.letenkov.threadsmcp.token.ThreadsTokenProvider;

final class TokenProviderFactory {
    private TokenProviderFactory() {}

    static ThreadsTokenProvider create(
            ThreadsProperties api, TokenLifecycleProperties settings, Environment env, boolean desktop) {
        validateLaunch(settings, env, desktop);
        if (!settings.managementEnabled()) {
            return ThreadsTokenProvider.environment(api, settings.kind());
        }
        String owner = api.expectedUserId();
        if (owner.isEmpty()) {
            throw new IllegalStateException("Managed tokens require THREADS_USER_ID");
        }
        if (!settings.sharedEnabled()) {
            return openExclusive(settings.storagePath(), owner);
        }
        requireSharedStdio(env, !api.accessToken().isEmpty());
        if (desktop) {
            initializeDesktop(api, settings);
        }
        return openShared(settings, owner);
    }

    private static void validateLaunch(TokenLifecycleProperties settings, Environment env, boolean desktop) {
        if (desktop != env.getProperty("threads.desktop-import", Boolean.class, false)
                || desktop && !settings.sharedEnabled()) {
            throw new IllegalStateException("Desktop import requires explicit shared STDIO launch");
        }
        // The binder also accepts "yes" and "on", while the lifecycle conditions require literal booleans.
        if (!Boolean.toString(settings.sharedEnabled())
                .equalsIgnoreCase(env.getProperty("threads.token.shared-enabled", "false"))) {
            throw new IllegalStateException("Use true or false for shared token management");
        }
    }

    private static void requireSharedStdio(Environment env, boolean hasBootstrapToken) {
        if (env.matchesProfiles("streamable-http")
                || !"none".equalsIgnoreCase(env.getProperty("spring.main.web-application-type"))
                || !env.getProperty("spring.ai.mcp.server.stdio", Boolean.class, false)
                || !env.getProperty("spring.ai.mcp.server.enabled", Boolean.class, false)
                || env.getProperty("threads.write-enabled", Boolean.class, false)
                || env.getProperty("threads.bootstrap.smoke-enabled", Boolean.class, false)
                || hasBootstrapToken) {
            throw new IllegalStateException("Shared tokens require read-only STDIO without ping or bootstrap");
        }
    }

    private static void initializeDesktop(ThreadsProperties api, TokenLifecycleProperties settings) {
        try {
            DesktopImport.initialize(api, settings);
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("Desktop setup failed. Check private files, owner and long-lived token");
        }
    }

    private static ManagedTokenProvider.Shared openShared(TokenLifecycleProperties settings, String owner) {
        try {
            return ManagedTokenProvider.Shared.open(settings, owner, Clock.systemUTC());
        } catch (IOException failure) {
            throw new IllegalStateException("Check existing v2 storage, owner, locks and renewal policy");
        }
    }

    private static ManagedTokenProvider openExclusive(String storagePath, String owner) {
        try {
            return new ManagedTokenProvider(new FileTokenStore(Path.of(storagePath), owner), Clock.systemUTC());
        } catch (IOException | UnsupportedOperationException failure) {
            throw new IllegalStateException("Check token file location, private permissions and exclusive access");
        }
    }
}
