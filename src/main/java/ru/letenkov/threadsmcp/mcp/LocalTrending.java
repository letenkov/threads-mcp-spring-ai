package ru.letenkov.threadsmcp.mcp;

import java.nio.file.Path;
import java.util.Optional;

import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import ru.letenkov.threadsmcp.token.AppAccessToken;
import ru.letenkov.threadsmcp.token.DesktopImport;

/** The startup catalog is a ceiling. HTTP never opens the app token file. */
@Component
record LocalTrending(Environment env, Optional<DesktopImport.Permissions> desktop, ReadCalls reads) {
    private static final Logger LOG = LoggerFactory.getLogger(LocalTrending.class);

    Optional<SyncToolSpecification> specification() {
        return specification(Path.of(System.getProperty("user.home")));
    }

    Optional<SyncToolSpecification> specification(Path home) {
        var access = access();
        if (!access.allowed()) {
            return Optional.empty();
        }
        LOG.warn("Trending Topics: use at your own risk. Meta permits display in business apps only. "
                + "Do not transfer or modify trend data. Restrict users from doing so. "
                + "Disable trends if your client cannot enforce these rules.");
        String application =
                desktop.isPresent() ? "default" : env.getProperty("threads.trending-application", "default");
        if (!application.matches("[a-z][a-z0-9_]{0,31}")) {
            LOG.warn("Trending Topics unavailable: invalid application name");
            return Optional.empty();
        }
        var file = home.resolve(".threads-mcp/apps").resolve(application).resolve("app.token");
        var store = env.getProperty("threads.token.storage-path", "");
        return AppAccessToken.load(access, file, store.isBlank() ? null : Path.of(store))
                .map(token -> reads.trending(token, () -> access().allowed()).specification());
    }

    private AppAccessToken.Access access() {
        boolean local = !env.matchesProfiles("streamable-http")
                && "none".equalsIgnoreCase(env.getProperty("spring.main.web-application-type"))
                && "true".equals(env.getProperty("spring.ai.mcp.server.stdio"));
        boolean enabled = local
                && desktop.map(DesktopImport.Permissions::allowsTrending)
                        .orElseGet(() -> "true".equals(env.getProperty("threads.trending-enabled")));
        boolean mode = desktop.isPresent() == env.getProperty("threads.desktop-import", Boolean.class, false);
        return new AppAccessToken.Access(enabled, mode, local);
    }
}
