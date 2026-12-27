package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Set;

/** Immutable configuration. Only live mode retains credentials, excluded from serialization. */
public record ImageSettings(
        Path directory,
        String account,
        String page,
        String revision,
        @com.fasterxml.jackson.annotation.JsonIgnore String pageToken,
        @com.fasterxml.jackson.annotation.JsonIgnore String threadsToken) {
    public boolean live() {
        return pageToken != null;
    }

    @Override
    public String toString() {
        return "ImageSettings[redacted]";
    }

    static ImageSettings read(Path dir, String owner, RenewalSnapshot.Policy policy) {
        try {
            byte[] bytes = new TokenFile(dir.resolve("images.properties"), owner).read();
            if (bytes == null) {
                return null;
            }
            ImageSettings settings;
            try {
                settings = parse(dir.getParent(), owner, bytes);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
            if (settings == null) {
                return null;
            }
            var state = new RenewalReader(dir.resolve("token.json"), owner, policy).load();
            // Imported Desktop tokens can have unknown scopes. No remote permission is inferred.
            if (!state.usable(Clock.systemUTC())
                    || state.phase() == RenewalSnapshot.Phase.REAUTHORIZE
                    || state.token().scopes() != null
                            && !state.token()
                                    .scopes()
                                    .containsAll(Set.of("threads_basic", "threads_content_publish"))) {
                throw TokenFile.invalid();
            }
            // A replacement token invalidates an outstanding approval even with unchanged scopes.
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(settings.revision.getBytes(StandardCharsets.US_ASCII));
            byte[] credential = state.token().accessToken().getBytes(StandardCharsets.US_ASCII);
            try {
                return new ImageSettings(
                        settings.directory,
                        owner,
                        settings.page,
                        Base64.getEncoder().encodeToString(digest.digest(credential)),
                        settings.pageToken,
                        settings.live() ? state.token().accessToken() : null);
            } finally {
                Arrays.fill(credential, (byte) 0);
            }
        } catch (IOException | RuntimeException | NoSuchAlgorithmException failure) {
            System.err.println("Desktop images disabled. Check private image settings and Threads permissions.");
            return null;
        }
    }

    static ImageSettings parse(Path home, String owner, byte[] bytes) throws IOException, NoSuchAlgorithmException {
        var fields = new HashMap<String, String>();
        for (String line : StandardCharsets.UTF_8
                .newDecoder()
                .decode(ByteBuffer.wrap(bytes))
                .toString()
                .lines()
                .toList()) {
            if (line.isBlank()) {
                continue;
            }
            int split = line.indexOf('=');
            if (split < 1 || fields.put(line.substring(0, split), line.substring(split + 1)) != null) {
                throw TokenFile.invalid();
            }
        }
        if ("false".equals(fields.get("images.enabled"))) {
            return null;
        }
        String page = fields.get("facebook.page-id");
        String token = fields.get("facebook.page-access-token");
        String path = fields.get("images.directory");
        String mode = fields.getOrDefault("images.mode", "simulation");
        boolean live = "live".equals(mode);
        if (!live && !"simulation".equals(mode)
                || live && token != null && token.startsWith("synthetic-")
                || fields.size() != (fields.containsKey("images.mode") ? 5 : 4)
                || !"true".equals(fields.get("images.enabled"))
                || page == null
                || !page.matches("[1-9][0-9]{0,31}")
                || token == null
                || !token.matches("[A-Za-z0-9._~+/-]{20,8192}={0,2}")
                || token.equals("YOUR_PAGE_ACCESS_TOKEN")
                || path == null) {
            throw TokenFile.invalid();
        }
        Path folder = Path.of(path);
        if (!folder.isAbsolute()
                || !home.equals(folder.getParent())
                || !folder.toString().equals(path)
                || !folder.getFileName().toString().matches("[\\p{L}0-9_-][\\p{L}0-9_ -]{0,95}")) {
            throw TokenFile.invalid();
        }
        return new ImageSettings(
                folder,
                owner,
                page,
                Base64.getEncoder()
                        .encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes)),
                live ? token : null,
                null);
    }
}
