package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.sun.security.auth.module.UnixSystem;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardOpenOption.WRITE;

/** Mutations require the same exclusive guard from inspection through commit. */
final class ProfileEditor {
    private static final Set<String> KNOWN =
            Set.of("config.json", "token.json", "token.json.lock", "token.json.maintenance.lock");
    private final ProfileLock lock;
    private final Path dir;
    private final Path config;
    private final long uid = new UnixSystem().getUid();

    ProfileEditor(ProfileLock lock) {
        this.lock = lock;
        dir = lock.base().resolve("profiles").resolve(lock.name());
        config = dir.resolve("config.json");
    }

    static List<String> list(Path home) throws IOException {
        Path base = ProfileFiles.base(home);
        Path profiles = base.resolve("profiles");
        if (Files.notExists(profiles, NOFOLLOW_LINKS)) {
            return List.of();
        }
        ProfileFiles.checkDirectories(base, profiles.resolve("config.json"), new UnixSystem().getUid());
        var names = new ArrayList<String>();
        try (var entries = Files.newDirectoryStream(profiles)) {
            for (Path entry : entries) {
                String name = entry.getFileName().toString();
                if (LocalProfile.validName(name)) {
                    ProfileFiles.read(home, name);
                    names.add(name);
                }
            }
        }
        return names.stream().sorted().toList();
    }

    void create(LocalProfile profile) throws IOException {
        lock.checkExclusive();
        var mode = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"));
        try {
            Files.createDirectory(dir.getParent(), mode);
        } catch (FileAlreadyExistsException existing) {
            // Validate the existing hierarchy before creating the profile.
        }
        ProfileFiles.checkDirectories(lock.base(), dir, uid);
        Files.createDirectory(dir, mode);
        try {
            save(profile, null);
        } catch (IOException failure) {
            Files.delete(dir);
            throw failure;
        }
    }

    void update(byte[] patch) throws IOException {
        lock.checkExclusive();
        ProfileFiles.checkDirectories(lock.base(), config, uid);
        var expected = TokenFile.checkedAttributes(config, uid, false);
        var previous = lock.read();
        var next = previous.patch(patch);
        if (!previous.tokenMode().equals(next.tokenMode())
                && !Files.notExists(dir.resolve("token.json"), NOFOLLOW_LINKS)) {
            throw new IOException("Resolve stored token before changing mode");
        }
        save(next, expected);
    }

    private void save(LocalProfile profile, Map<String, Object> expected) throws IOException {
        ProfileFiles.checkDirectories(lock.base(), config, uid);
        Path temp = Files.createTempFile(dir, ".config-", ".tmp", TokenFile.privateMode());
        try {
            try (var channel = FileChannel.open(temp, WRITE, NOFOLLOW_LINKS)) {
                var buffer = ByteBuffer.wrap(profile.encode());
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
            lock.checkExclusive();
            ProfileFiles.checkDirectories(lock.base(), config, uid);
            TokenFile.checkFile(temp, uid);
            if (expected == null) {
                // A hard link publishes a complete file and cannot replace an existing destination.
                Files.createLink(config, temp);
            } else {
                if (!expected.equals(TokenFile.checkedAttributes(config, uid, false))) {
                    throw new IOException("Settings changed");
                }
                Files.move(temp, config, ATOMIC_MOVE);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    Map<String, Map<String, Object>> inventory() throws IOException {
        lock.checkExclusive();
        lock.read();
        var files = new TreeMap<String, Map<String, Object>>();
        try (var entries = Files.newDirectoryStream(dir)) {
            for (Path path : entries) {
                String name = path.getFileName().toString();
                if (!KNOWN.contains(name)) {
                    throw new IOException("Unexpected profile entry");
                }
                var attributes = TokenFile.checkedAttributes(path, uid, false);
                if (name.endsWith(".lock") && (long) attributes.get("size") != 0) {
                    throw new IOException("Invalid token lock");
                }
                files.put(name, attributes);
            }
        }
        if (!files.containsKey("config.json")) {
            throw new IOException("Missing profile settings");
        }
        return files;
    }

    void delete(Map<String, Map<String, Object>> confirmed) throws IOException {
        var current = inventory();
        if (!current.equals(confirmed)) {
            throw new IOException("Profile changed");
        }
        try {
            // Remove config first so a partially deleted profile cannot be launched.
            for (var entry : current.entrySet()) {
                lock.checkExclusive();
                ProfileFiles.checkDirectories(lock.base(), config, uid);
                Path file = dir.resolve(entry.getKey());
                if (!entry.getValue().equals(TokenFile.checkedAttributes(file, uid, false))) {
                    throw new PartialDelete();
                }
                Files.delete(file);
            }
            Files.delete(dir);
        } catch (IOException | RuntimeException failure) {
            throw new PartialDelete();
        }
    }

    static final class PartialDelete extends IOException {}
}
