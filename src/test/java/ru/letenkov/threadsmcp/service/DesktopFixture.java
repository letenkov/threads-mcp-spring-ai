package ru.letenkov.threadsmcp.service;

import java.nio.file.Path;
import java.time.Clock;

import org.springframework.context.annotation.Bean;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.token.DesktopImport;
import ru.letenkov.threadsmcp.token.PublishJournal;

/** Only loaded explicitly by ManagedFixture. No matching bean in the application JAR. */
public class DesktopFixture {
    public static final String TEXT = "private-marker 👋\n**literal**";

    @Bean
    DesktopPublishing simulatedPublication(ThreadsApiClient client, DesktopImport.Permissions permissions) {
        return bind(client, permissions, new PublishJournal(
                Path.of(System.getProperty("user.home"), ".threads-mcp"), Clock.systemUTC()));
    }

    public static DesktopPublishing bind(ThreadsApiClient client, DesktopImport.Permissions permissions,
                                          PublishJournal journal) {
        return new DesktopPublishing(client, permissions, journal);
    }
}
