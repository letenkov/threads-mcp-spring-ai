package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

/** Keep credential construction and header access inside the token package, even for fixture requests. */
public final class TrendCredentialFixture {
    private static final String APP = "synthetic-trend-app";

    private TrendCredentialFixture() {}

    public static AppAccessToken create(Path temp) throws IOException {
        var dir = Files.createDirectory(temp.toRealPath().resolve("app"));
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
        var file = Files.writeString(dir.resolve("credential"), APP);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        return AppAccessToken.load(new AppAccessToken.Access(true, true, true), file, null)
                .orElseThrow();
    }

    public static boolean matches(AppAccessToken credential) {
        return ("Bearer " + APP).equals(credential.authorizationHeader());
    }
}
