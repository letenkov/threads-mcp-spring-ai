package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

import com.sun.security.auth.module.UnixSystem;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Read an existing profile on a trusted local POSIX filesystem. Never import or read credentials here. */
final class ProfileFiles {
    private ProfileFiles() {}

    static Path base(Path home, String name) throws IOException {
        if (!LocalProfile.validName(name)) {
            throw invalid();
        }
        return base(home);
    }

    static Path base(Path home) throws IOException {
        if (home == null
                || !home.isAbsolute()
                || !home.equals(home.normalize())
                || home.toString().contains("$")
                || !home.getFileSystem().supportedFileAttributeViews().contains("unix")) {
            throw invalid();
        }
        return home.resolve(".threads-mcp");
    }

    static LocalProfile read(Path home, String name) throws IOException {
        try (var lock = ProfileLock.forUse(home, name)) {
            return lock.read();
        } catch (IOException ignored) {
            throw invalid();
        }
    }

    static LocalProfile readLocked(ProfileLock lock) throws IOException {
        try {
            lock.checkHeld();
            long uid = new UnixSystem().getUid();
            Path base = lock.base();
            String name = lock.name();
            Path config = base.resolve("profiles").resolve(name).resolve("config.json");
            checkDirectories(base, config, uid);
            var before = TokenFile.checkedAttributes(config, uid, false);
            long size = (long) before.get("size");
            if (size > LocalProfile.MAX_BYTES) {
                throw invalid();
            }
            byte[] data;
            try (var in = Files.newInputStream(config, NOFOLLOW_LINKS)) {
                data = in.readNBytes(LocalProfile.MAX_BYTES + 1);
            }
            checkDirectories(base, config, uid);
            if (data.length != size || !before.equals(TokenFile.checkedAttributes(config, uid, false))) {
                throw invalid();
            }
            LocalProfile profile = name.equals("default") ? LocalProfile.readDefault(data) : LocalProfile.parse(data);
            if (profile.userId().isEmpty() && !Files.notExists(config.resolveSibling("token.json"), NOFOLLOW_LINKS)) {
                throw invalid();
            }
            if (profile.tokenMode().equals("managed")) {
                checkStore(config.resolveSibling("token.json"), uid);
            }
            lock.checkHeld();
            return profile;
        } catch (IOException | UnsupportedOperationException | SecurityException ignored) {
            throw invalid();
        }
    }

    static void checkDirectories(Path base, Path config, long uid) throws IOException {
        // A non-secret config can belong to a profile named "target". Token storage has stricter rules.
        Path dir = base.getRoot();
        while (true) {
            var attrs = TokenFile.unixAttributes(dir, NOFOLLOW_LINKS);
            long owner = ((Number) attrs.get("uid")).longValue();
            int mode = (int) attrs.get("mode");
            boolean trustedSticky = owner == 0 && (mode & 01000) != 0;
            if (!(boolean) attrs.get("isDirectory")
                    || (owner != uid && owner != 0)
                    || ((mode & 0022) != 0 && !trustedSticky)
                    || (dir.startsWith(base) && (owner != uid || (mode & 07777) != 0700))) {
                throw invalid();
            }
            if (dir.equals(config.getParent())) {
                return;
            }
            dir = dir.resolve(config.getName(dir.getNameCount()));
        }
    }

    private static void checkStore(Path file, long uid) throws IOException {
        try {
            TokenFile.checkFile(file, uid);
        } catch (NoSuchFileException missing) {
            // First import is handled by the launcher.
        }
    }

    private static IOException invalid() {
        return new IOException("Cannot read local profile");
    }
}
