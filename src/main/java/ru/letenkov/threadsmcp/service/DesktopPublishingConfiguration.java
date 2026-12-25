package ru.letenkov.threadsmcp.service;

import ru.letenkov.threadsmcp.token.ImageJournal;
import java.nio.file.Path;
import java.time.Clock;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.config.TokenLifecycleProperties;
import ru.letenkov.threadsmcp.token.DesktopImport;
import ru.letenkov.threadsmcp.token.PublishJournal;

/** The packaged STDIO launcher opts in. Private account permissions still gate each operation. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "threads", name = {"desktop-publishing", "desktop-import"}, havingValue = "true")
class DesktopPublishingConfiguration {
    @Bean
    DesktopImages desktopImages(DesktopImport.Permissions permissions,
                                TokenLifecycleProperties lifecycle, ThreadsApiClient client) {
        var directory = Path.of(System.getProperty("user.home"), ".threads-mcp");
        return new DesktopImages(() -> permissions.images(lifecycle), new ImageJournal(directory, Clock.systemUTC()), client);
    }

    @Bean
    DesktopPublishing desktopPublishing(ThreadsApiClient client, DesktopImport.Permissions permissions,
                                         ApplicationArguments args) {
        if (!java.util.List.of("true").equals(args.getOptionValues("threads.desktop-publishing"))) {
            throw new IllegalStateException("Desktop publishing requires an explicit launch option");
        }
        var directory = Path.of(System.getProperty("user.home"), ".threads-mcp");
        return new DesktopPublishing(client, permissions, new PublishJournal(directory, Clock.systemUTC()),
                DesktopPublishing.Mode.LIVE);
    }
}
