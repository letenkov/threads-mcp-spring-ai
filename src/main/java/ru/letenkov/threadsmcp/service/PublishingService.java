package ru.letenkov.threadsmcp.service;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ImageDiagnostic;
import ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason;
import ru.letenkov.threadsmcp.client.ImagePublication;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.token.ImageJournal;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.CONTAINER_FAILED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.CONTAINER_NOT_READY;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.INVALID_ARGUMENT;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_OUTCOME_UNKNOWN;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_ERROR;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.WRITE_DISABLED;

@Service
public class PublishingService {
    public record PublishedPost(String postId, String containerId) {}

    private static final int TEXT_LIMIT = 500;
    private static final Pattern GRAPHEME = Pattern.compile("\\X");
    private final ThreadsApiClient client;
    private final boolean enabled;

    public PublishingService(
            ThreadsApiClient client,
            @Value("${threads.write-enabled:false}") String mode,
            @Value("${threads.token.shared-enabled:false}") boolean shared) {
        this.client = client;
        // Shared Desktop calls must never enter the standalone, client-confirmed write path.
        this.enabled = !shared && "true".equalsIgnoreCase(mode);
    }

    public PublishedPost create(String text) {
        requireEnabled();
        return publish(null, text);
    }

    public PublishedPost reply(String threadId, String text) {
        requireEnabled();
        if (threadId == null) {
            throw new Failure(INVALID_ARGUMENT);
        }
        return publish(threadId, text);
    }

    private void requireEnabled() {
        if (!enabled) {
            throw new Failure(WRITE_DISABLED);
        }
    }

    private PublishedPost publish(String threadId, String text) {
        validateText(text);
        String containerId = null;
        try {
            containerId = client.createTextContainer(text, threadId);
            requireReady(client.containerStatus(containerId));
            return new PublishedPost(client.publishContainer(containerId), containerId);
        } catch (Failure failure) {
            // Never instruct a client to replay either POST, even on a rate limit.
            throw failure.forWrite(containerId);
        }
    }

    static void requireReady(String status) {
        switch (status) {
            case "FINISHED" -> {}
            case "PUBLISHED" -> throw new Failure(PUBLISH_OUTCOME_UNKNOWN);
            case "IN_PROGRESS" -> throw new Failure(CONTAINER_NOT_READY);
            case "ERROR", "EXPIRED" -> throw new Failure(CONTAINER_FAILED);
            default -> throw new Failure(UPSTREAM_ERROR);
        }
    }

    static ImagePublication.Result submitImage(
            ThreadsApiClient client,
            ru.letenkov.threadsmcp.token.ImageSettings settings,
            ImageJournal journal,
            DesktopImages.Details details,
            byte[] png,
            Runnable permission) {
        if (settings.live()) {
            return client.publishImage(
                    journal,
                    settings,
                    png,
                    details.width(),
                    details.height(),
                    details.text(),
                    permission,
                    bytes -> matchesRemote(png, bytes));
        }
        return ThreadsApiClient.simulateImage(
                journal,
                details.page(),
                details.account(),
                png,
                details.width(),
                details.height(),
                details.text(),
                permission,
                bytes -> matchesRemote(png, bytes));
    }

    private static boolean matchesRemote(byte[] png, byte[] received) {
        return switch (ImageSnapshot.compare(png, received)) {
            case MATCH -> true;
            case PIXELS_MISMATCH -> false;
            case INVALID_IMAGE -> throw ImageDiagnostic.rejectedImage(Reason.IMAGE_DECODE_FAILED);
            case UNSUPPORTED_PROFILE -> throw ImageDiagnostic.rejectedImage(Reason.UNSUPPORTED_PROFILE);
            case DIMENSIONS_MISMATCH -> throw ImageDiagnostic.rejectedImage(Reason.DIMENSIONS_MISMATCH);
        };
    }

    static void validateCaption(String text) {
        if (text == null) {
            return;
        }
        validateText(text);
        if (text.codePoints()
                .anyMatch(c -> c != '\n' && Character.isISOControl(c)
                        || c == 0x2028
                        || c == 0x2029
                        || Character.getType(c) == Character.FORMAT && c != 0x200D)) {
            throw new Failure(INVALID_ARGUMENT);
        }
    }

    static void validateText(String text) {
        if (text == null
                || text.length() > 2 * TEXT_LIMIT
                || text.codePoints().allMatch(cp -> Character.isWhitespace(cp) || Character.isSpaceChar(cp))
                || !StandardCharsets.UTF_8.newEncoder().canEncode(text)) {
            throw new Failure(INVALID_ARGUMENT);
        }
        // Meta counts emoji by UTF-8 bytes. Preserve the exact approved text on the wire.
        int length = 0;
        var matcher = GRAPHEME.matcher(text);
        while (matcher.find()) {
            String cluster = matcher.group();
            boolean emoji = cluster.codePoints().anyMatch(cp -> Character.isEmoji(cp) || cp == 0x20E3);
            length += emoji
                    ? cluster.getBytes(StandardCharsets.UTF_8).length
                    : cluster.codePointCount(0, cluster.length());
            if (length > TEXT_LIMIT) {
                throw new Failure(INVALID_ARGUMENT);
            }
        }
    }
}
