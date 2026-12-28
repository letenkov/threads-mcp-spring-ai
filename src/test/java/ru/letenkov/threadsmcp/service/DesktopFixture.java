package ru.letenkov.threadsmcp.service;

import java.time.Duration;

import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.token.DesktopImport;
import ru.letenkov.threadsmcp.token.PublishJournal;

/** Simulation for isolated service tests and the offline acceptance harness. */
public class DesktopFixture {
    public static final String TEXT = "private-marker 👋\n**literal**";

    public static DesktopPublishing bind(
            ThreadsApiClient client, DesktopImport.Permissions permissions, PublishJournal journal) {
        return new DesktopPublishing(
                client,
                permissions,
                journal,
                DesktopPublishing.Mode.SIMULATION,
                new DesktopContainerWait(Duration.ofMillis(50), Duration.ofSeconds(1)));
    }
}
