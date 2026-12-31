package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import com.sun.security.auth.module.UnixSystem;

/** Acquire before opening any token store. Close only after all token operations have stopped. */
final class ProfileLock implements AutoCloseable {
    private final Path base;
    private final String name;
    private final long uid;
    private final Path file;
    private final TokenLock guard;

    private ProfileLock(Path base, String name, boolean shared) throws IOException {
        this.base = base;
        this.name = name;
        uid = new UnixSystem().getUid();
        file = base.resolve("profile-locks").resolve(name + ".lock");
        ProfileFiles.checkDirectories(base, base, uid);
        prepare(base);
        ProfileFiles.checkDirectories(base, file.getParent(), uid);
        prepare(file.getParent());
        ProfileFiles.checkDirectories(base, file, uid);
        guard = TokenLock.profile(file, uid, shared);
        try {
            checkHeld();
        } catch (IOException | RuntimeException failure) {
            guard.close();
            throw failure;
        }
    }

    static ProfileLock forUse(Path home, String name) throws IOException {
        return acquire(home, name, true);
    }

    static ProfileLock forChange(Path home, String name) throws IOException {
        return acquire(home, name, false);
    }

    private static ProfileLock acquire(Path home, String name, boolean shared) throws IOException {
        try {
            return new ProfileLock(ProfileFiles.base(home, name), name, shared);
        } catch (IOException | RuntimeException ignored) {
            throw new IOException("Local profile is busy or unsafe");
        }
    }

    private static void prepare(Path directory) throws IOException {
        try {
            Files.createDirectory(
                    directory, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        } catch (FileAlreadyExistsException existing) {
            // Validate existing directories without changing permissions.
        }
    }

    Path base() {
        return base;
    }

    String name() {
        return name;
    }

    LocalProfile read() throws IOException {
        return ProfileFiles.readLocked(this);
    }

    void checkHeld() throws IOException {
        ProfileFiles.checkDirectories(base, file, uid);
        guard.checkHeld();
        if ((long) TokenFile.checkedAttributes(file, uid, false).get("size") != 0) {
            throw new IOException("Invalid profile lock");
        }
    }

    void checkExclusive() throws IOException {
        checkHeld();
        guard.checkExclusive();
    }

    @Override
    public void close() throws IOException {
        guard.close();
    }
}
