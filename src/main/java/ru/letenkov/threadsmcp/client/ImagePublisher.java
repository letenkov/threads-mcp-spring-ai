package ru.letenkov.threadsmcp.client;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ImagePublication.Input;
import ru.letenkov.threadsmcp.client.ImagePublication.Result;
import ru.letenkov.threadsmcp.token.ImageJournal;
import ru.letenkov.threadsmcp.token.ImageSettings;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PERMISSION_DENIED;

/** Builds a fresh transport and a single-use operation for each approved image. */
public final class ImagePublisher {
    private ImagePublisher() {}

    public static Result publish(
            ThreadsApiClient client, ImageSettings settings, ImageJournal journal, Input input, Runnable permission) {
        if (!settings.live()) {
            throw new Failure(PERMISSION_DENIED);
        }
        var guard = client.desktopWriteGuard(settings.account(), settings.threadsToken(), permission);
        var quotas = client.quotas();
        quotas.threads().check();
        quotas.page().check();
        var budget = new ImageBudget(System::nanoTime);
        var wire = new LiveImageExchange(settings.pageToken(), settings.threadsToken(), guard, budget, quotas);
        return new ImagePublication(wire, settings.page(), settings.account(), guard, budget).execute(journal, input);
    }

    public static Result simulate(String page, String account, ImageJournal journal, Input input, Runnable permission) {
        var wire = new SimulatedMeta(page, account, input.caption(), input.png(), input.width(), input.height());
        return new ImagePublication(wire, page, account, permission, System::nanoTime)
                .execute(journal, input)
                .withoutPostId();
    }
}
