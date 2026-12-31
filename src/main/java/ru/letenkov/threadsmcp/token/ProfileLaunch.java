package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Own the read lock for the lifetime of the selected STDIO process. */
public final class ProfileLaunch implements AutoCloseable {
    public static final class Incomplete extends IOException {
        private Incomplete() {}
    }

    private final ProfileLock lock;
    private final Map<String, Object> settings = new HashMap<>();

    private ProfileLaunch(ProfileLock lock) {
        this.lock = lock;
    }

    public static ProfileLaunch open(Path home, String name, Map<String, String> env) throws IOException {
        Path directory = ProfileFiles.base(home, name).resolve("profiles").resolve(name);
        if (name.equals("default") && Files.notExists(directory, NOFOLLOW_LINKS)) {
            try (var change = ProfileLock.forChange(home, name)) {
                if (Files.notExists(directory, NOFOLLOW_LINKS)) {
                    new ProfileEditor(change).create(LocalProfile.DRAFT);
                }
            }
        }
        var launch = new ProfileLaunch(ProfileLock.forUse(home, name));
        try {
            launch.configure(directory, env);
            return launch;
        } catch (IOException | RuntimeException error) {
            launch.close();
            throw error;
        }
    }

    private void configure(Path directory, Map<String, String> env) throws IOException {
        var profile = lock.read();
        if (profile.userId().isEmpty()) {
            throw new Incomplete();
        }
        String prefix = "THREADS_PROFILE_" + lock.name().toUpperCase(Locale.ROOT) + "_";
        settings.put("THREADS_USER_ID", profile.userId());
        settings.put("THREADS_WRITE_ENABLED", Boolean.toString(profile.writeEnabled()));
        settings.put("THREADS_TRENDING_ENABLED", Boolean.toString(profile.trendingEnabled()));
        settings.put(
                "THREADS_TRENDING_APPLICATION", profile.application() == null ? lock.name() : profile.application());
        boolean managed = profile.tokenMode().equals("managed");
        if (managed) {
            var store = directory.resolve("token.json");
            settings.put("THREADS_TOKEN_MANAGEMENT_ENABLED", "true");
            settings.put("THREADS_TOKEN_STORAGE_TYPE", "file");
            settings.put("THREADS_TOKEN_STORAGE_PATH", store.toString());
            settings.put("THREADS_TOKEN_AUTO_REFRESH_ENABLED", Boolean.toString(profile.autoRefresh()));
            if (Files.exists(store, NOFOLLOW_LINKS)) {
                return;
            }
            if (!Files.notExists(store, NOFOLLOW_LINKS)) {
                throw new IOException("Unknown token store");
            }
            settings.put("THREADS_TOKEN_KIND", "long");
            for (String key : new String[] {"TOKEN_ISSUED_AT", "TOKEN_EXPIRES_AT"}) {
                var value = env.get(prefix + key);
                if (value != null || profile.autoRefresh()) {
                    if (value == null || !value.matches("[0-9T:.-]+Z")) {
                        throw new IOException("Missing profile token dates");
                    }
                    settings.put("THREADS_" + key, value);
                }
            }
        }
        var token = env.get(prefix + (managed ? "LONG_TOKEN" : "ACCESS_TOKEN"));
        if (token == null || !token.matches("[A-Za-z0-9._~+|/=-]+")) {
            throw new IOException("Missing profile token");
        }
        settings.put("THREADS_ACCESS_TOKEN", token);
    }

    public Map<String, Object> settings() {
        return Map.copyOf(settings);
    }

    @Override
    public void close() throws IOException {
        lock.close();
    }
}
