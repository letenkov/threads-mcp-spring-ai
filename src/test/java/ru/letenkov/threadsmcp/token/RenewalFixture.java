package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

final class RenewalFixture {
    private RenewalFixture() {}

    static Path createStore(Path temp) throws IOException {
        var dir = Files.createDirectory(
                temp.toRealPath().resolve("private"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var file = Files.createFile(dir.resolve("token.json"), TokenFile.privateMode());
        try (var in = RenewalFixture.class.getResourceAsStream("/fixtures/store-v2.json")) {
            Files.write(file, in.readAllBytes());
        }
        return file;
    }

    static Path createStoreWithLocks(Path temp) throws IOException {
        var file = createStore(temp);
        Files.createFile(file.resolveSibling("token.json.lock"), TokenFile.privateMode());
        Files.createFile(file.resolveSibling("token.json.maintenance.lock"), TokenFile.privateMode());
        return file;
    }
}
