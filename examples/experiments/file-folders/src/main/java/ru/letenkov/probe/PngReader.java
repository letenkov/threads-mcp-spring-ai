package ru.letenkov.probe;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import java.util.zip.CRC32;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static ru.letenkov.probe.ConsentProbe.error;

final class PngReader {
    private static final int LIMIT = 8_000_000;

    private static PosixFileAttributes attributes(Path path, Map<Path, Object> roots) throws IOException {
        var root = path.getParent();
        if (!roots.containsKey(root) || !roots.equals(Folders.load())) throw new IOException();
        for (Path dir = root; dir != null; dir = dir.getParent()) {
            if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) throw new IOException();
        }
        var owner = root.getFileSystem().getUserPrincipalLookupService()
                .lookupPrincipalByName(System.getProperty("user.name"));
        var folder = Files.readAttributes(root, PosixFileAttributes.class, NOFOLLOW_LINKS);
        var file = Files.readAttributes(path, PosixFileAttributes.class, NOFOLLOW_LINKS);
        if (!roots.get(root).equals(folder.fileKey()) || !folder.owner().equals(owner)
                || !folder.permissions().equals(PosixFilePermissions.fromString("rwx------"))
                || !file.owner().equals(owner) || !file.isRegularFile() || file.fileKey() == null
                || !Integer.valueOf(1).equals(Files.getAttribute(path, "unix:nlink", NOFOLLOW_LINKS))) {
            throw new IOException();
        }
        return file;
    }

    static CallToolResult read(Path path, Map<Path, Object> roots) {
        try {
            var before = attributes(path, roots);
            if (before.size() > LIMIT) return error("FILE_TOO_LARGE");
            var data = ByteBuffer.allocate((int) before.size() + 1);
            try (var channel = Files.newByteChannel(path, StandardOpenOption.READ, NOFOLLOW_LINKS)) {
                while (data.hasRemaining() && channel.read(data) > 0) { /* bounded snapshot */ }
            }
            var after = attributes(path, roots);
            if (!before.fileKey().equals(after.fileKey()) || !before.lastModifiedTime().equals(after.lastModifiedTime())
                    || before.size() != after.size() || before.size() != data.position()) {
                return error("FILE_CHANGED");
            }
            return inspect(data.flip());
        } catch (IOException | UnsupportedOperationException | SecurityException unavailable) {
            return error("FILE_UNAVAILABLE");
        }
    }

    // Only the PNG signature and IHDR are checked. Do not decode pixels or expose metadata.
    static CallToolResult inspect(ByteBuffer data) {
        if (data.remaining() < 33 || data.getLong(0) != 0x89504E470D0A1A0AL
                || data.getInt(8) != 13 || data.getInt(12) != 0x49484452) return error("INVALID_PNG");
        CRC32 crc = new CRC32();
        crc.update(data.slice(12, 17));
        int depth = data.get(24);
        boolean validDepth = switch (data.get(25)) {
            case 0 -> depth == 1 || depth == 2 || depth == 4 || depth == 8 || depth == 16;
            case 3 -> depth == 1 || depth == 2 || depth == 4 || depth == 8;
            case 2, 4, 6 -> depth == 8 || depth == 16;
            default -> false;
        };
        if ((int) crc.getValue() != data.getInt(29) || !validDepth || data.get(26) != 0
                || data.get(27) != 0 || (data.get(28) & 0xfe) != 0) return error("INVALID_PNG");
        int width = data.getInt(16);
        int height = data.getInt(20);
        if (width <= 0 || height <= 0 || width > 4096 || height > 4096) return error("DIMENSIONS_NOT_ALLOWED");
        return CallToolResult.builder().isError(false).addTextContent("PNG_HEADER_OK")
                .structuredContent(Map.of("format", "PNG", "sizeBytes", data.remaining(),
                        "width", width, "height", height)).build();
    }
}
