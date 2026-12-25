package ru.letenkov.probe;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Local macOS experiment. Only the owner edits the list, never the MCP caller. */
final class Folders {
    static final Path HOME = Path.of(System.getProperty("user.home"));
    private static final Path CONFIG = HOME.resolve(".threads-file-test4");
    private static final Pattern NAME = Pattern.compile("[\\p{L}0-9_-][\\p{L}0-9_ -]{0,62}[\\p{L}0-9_-]");
    private static final Set<String> RESERVED = Set.of("library", "applications", "desktop",
            "documents", "downloads", "public", "movies", "music", "pictures", "sites",
            "dropbox", "icloud drive", "google drive", "onedrive");

    private static PosixFileAttributes owned(Path path, String perms) throws IOException {
        var attrs = Files.readAttributes(path, PosixFileAttributes.class, NOFOLLOW_LINKS);
        if (!attrs.owner().getName().equals(System.getProperty("user.name"))
                || !attrs.permissions().equals(PosixFilePermissions.fromString(perms))
                || attrs.fileKey() == null) throw new IOException();
        return attrs;
    }

    private static Object directory(Path path) throws IOException {
        var dir = owned(path, "rwx------");
        if (!dir.isDirectory() || !path.equals(path.toRealPath())
                || !Files.getFileStore(path).type().equalsIgnoreCase("apfs")
                || !Files.getFileStore(HOME).equals(Files.getFileStore(path))) throw new IOException();
        return dir.fileKey();
    }

    static Map<Path, Object> load() throws IOException {
        if (!HOME.isAbsolute() || !HOME.equals(HOME.toRealPath())) throw new IOException();
        directory(CONFIG);
        Path file = CONFIG.resolve("folders.txt");
        var attrs = owned(file, "rw-------");
        if (!attrs.isRegularFile() || attrs.size() > 4096
                || !Integer.valueOf(1).equals(Files.getAttribute(file, "unix:nlink", NOFOLLOW_LINKS))) {
            throw new IOException();
        }
        var bytes = ByteBuffer.allocate((int) attrs.size() + 1);
        try (var channel = Files.newByteChannel(file, StandardOpenOption.READ, NOFOLLOW_LINKS)) {
            while (bytes.hasRemaining() && channel.read(bytes) > 0) { /* bounded config */ }
        }
        if (bytes.position() != attrs.size()) throw new IOException();
        var lines = StandardCharsets.UTF_8.newDecoder().decode(bytes.flip()).toString().lines().toList();
        if (lines.isEmpty() || lines.size() > 2) throw new IOException();
        var result = new HashMap<Path, Object>();
        for (String line : lines) {
            var path = Path.of(line);
            if (!HOME.equals(path.getParent()) || !line.equals(path.toString())
                    || !NAME.matcher(path.getFileName().toString()).matches()
                    || RESERVED.contains(path.getFileName().toString().toLowerCase(Locale.ROOT))) {
                throw new IOException();
            }
            var key = directory(path);
            if (result.containsValue(key)) throw new IOException();
            result.put(path, key);
        }
        return Map.copyOf(result);
    }
}
