package ru.letenkov.threadsmcp.service;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

@EnabledOnOs(OS.MAC)
class DarwinImageTest {
    @TempDir
    Path temp;

    private Path root;
    private Path original;
    private Path other;
    private LocalImage reader;

    @BeforeEach
    void setup() throws IOException {
        var mode = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"));
        root = Files.createDirectory(temp.toRealPath().resolve("media"), mode);
        original = root.resolve("тест.png");
        other = Files.createDirectory(root.resolveSibling("other"), mode).resolve(original.getFileName());
        for (Path path : new Path[] {original, other}) {
            var image = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
            image.setRGB(1, 1, path.equals(original) ? 0x86efd0 : 0x48216e);
            assertTrue(ImageIO.write(image, "png", path.toFile()));
        }
        reader = new LocalImage(root, System::nanoTime);
    }

    private static void move(Path from, Path to) {
        try {
            Files.move(from, to);
        } catch (IOException failed) {
            fail(failed);
        }
    }

    @Test
    void pinnedFolderSurvivesTemporaryNameSwap() throws IOException {
        byte[] expected = reader.prepare(original.toString(), p -> true);
        Path saved = root.resolveSibling("saved");
        boolean[] restored = {false};
        byte[] actual = reader.prepare(
                original.toString(),
                p -> true,
                () -> {
                    move(root, saved);
                    move(other.getParent(), root);
                },
                () -> {
                    move(root, other.getParent());
                    move(saved, root);
                    restored[0] = true;
                });
        assertTrue(restored[0]);
        assertArrayEquals(expected, actual);
    }

    @Test
    void differentInodeRejectedBeforeReading() {
        boolean[] switched = {false};
        assertThrows(
                IOException.class,
                () -> reader.prepare(
                        original.toString(),
                        p -> true,
                        () -> {
                            move(original, root.resolve("saved.png"));
                            move(other, original);
                            switched[0] = true;
                        },
                        () -> fail("replacement passed descriptor validation")));
        assertTrue(switched[0]);
    }

    @Test
    void leafSymlinkRejectedBeforeReading() {
        boolean[] switched = {false};
        assertThrows(
                IOException.class,
                () -> reader.prepare(
                        original.toString(),
                        p -> true,
                        () -> {
                            move(original, root.resolve("saved.png"));
                            try {
                                Files.createSymbolicLink(original, other);
                            } catch (IOException failed) {
                                fail(failed);
                            }
                            switched[0] = true;
                        },
                        () -> fail("followed a symlink")));
        assertTrue(switched[0]);
    }

    @Test
    void extraLinkAfterOpenRejectedEvenWhenFileSizeIsUnchanged() {
        boolean[] linked = {false};
        assertThrows(
                IOException.class,
                () -> reader.prepare(original.toString(), p -> true, () -> {
                    try {
                        Files.createLink(root.resolve("alias.png"), original);
                    } catch (IOException failed) {
                        fail(failed);
                    }
                    linked[0] = true;
                }));
        assertTrue(linked[0]);
    }

    @Test
    void folderPermissionChangeRejected() {
        boolean[] changed = {false};
        assertThrows(
                IOException.class,
                () -> reader.prepare(original.toString(), p -> true, () -> {
                    try {
                        Files.setPosixFilePermissions(root, PosixFilePermissions.fromString("rwxr-x---"));
                    } catch (IOException failed) {
                        fail(failed);
                    }
                    changed[0] = true;
                }));
        assertTrue(changed[0]);
    }
}
