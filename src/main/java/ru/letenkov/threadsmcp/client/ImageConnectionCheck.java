package ru.letenkov.threadsmcp.client;

import ru.letenkov.threadsmcp.token.ImageSettings;

/** Read-only identity check for the owner CLI. Publication verifies both identities independently. */
public final class ImageConnectionCheck {
    private ImageConnectionCheck() {}

    public static ImageConnection checkLiveIdentities(ImageSettings settings, Runnable guard) {
        guard.run();
        var wire = new LiveImageExchange(settings.pageToken(), settings.threadsToken(), guard);
        return checkIdentities(new ImageApi(wire, settings.page(), settings.account(), guard));
    }

    static ImageConnection checkIdentities(ImageApi api) {
        var stage = ImagePublication.Stage.THREADS_PROFILE;
        try {
            api.profile();
            stage = ImagePublication.Stage.FACEBOOK_PAGE;
            api.page();
            return new ImageConnection("IDENTITIES_VERIFIED", ImagePublication.Stage.COMPLETE, true, true, null);
        } catch (RuntimeException stopped) {
            return new ImageConnection(
                    "IDENTITY_CHECK_FAILED",
                    stage,
                    stage == ImagePublication.Stage.FACEBOOK_PAGE,
                    false,
                    ImageDiagnostic.from(stopped));
        }
    }

    public record ImageConnection(
            String code,
            ImagePublication.Stage stage,
            boolean threadsVerified,
            boolean pageVerified,
            ImageDiagnostic diagnostic) {}
}
