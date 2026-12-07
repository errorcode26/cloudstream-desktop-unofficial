package xyz.nulldev.androidcompat.replace.java.io;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Objects;

/**
 * Replaces java.io.File.createTempFile / kotlin.io temp-file helpers inside sandboxed extensions.
 * Uses NIO Files.createTempFile to avoid OpenJDK WinNTFileSystem.getNameMax0 querying the drive root
 * (GetVolumeInformationW), which fails with Access Denied inside Windows AppContainer.
 */
public final class TempFileCompat {
    private TempFileCompat() {}

    public static File createTempFile(String prefix, String suffix) throws IOException {
        return createTempFile(prefix, suffix, null);
    }

    public static File createTempFile(String prefix, String suffix, File directory) throws IOException {
        Objects.requireNonNull(prefix, "prefix");
        if (prefix.length() < 3) {
            throw new IllegalArgumentException("Prefix string \"" + prefix + "\" too short: length must be at least 3");
        }
        String effectiveSuffix = (suffix == null) ? ".tmp" : suffix;
        Path dirPath = resolveTargetDir(directory);
        try {
            return Files.createTempFile(dirPath, prefix, effectiveSuffix).toFile();
        } catch (InvalidPathException e) {
            throw new IllegalArgumentException("Invalid temp file prefix or suffix", e);
        }
    }

    public static File createTempFileKt(String prefix, String suffix, File directory) throws IOException {
        Objects.requireNonNull(prefix, "prefix");
        return createTempFile(prefix, suffix, directory);
    }

    public static File createTempFileKtDefault(
        String prefix,
        String suffix,
        File directory,
        int mask,
        Object marker
    ) throws IOException {
        String p = ((mask & 1) != 0) ? "tmp" : prefix;
        String s = ((mask & 2) != 0) ? null : suffix;
        File d = ((mask & 4) != 0) ? null : directory;
        return createTempFileKt(p, s, d);
    }

    public static File createTempDirKt(String prefix, String suffix, File directory) throws IOException {
        Objects.requireNonNull(prefix, "prefix");
        if (prefix.length() < 3) {
            throw new IllegalArgumentException("Prefix string \"" + prefix + "\" too short: length must be at least 3");
        }
        Path dirPath = resolveTargetDir(directory);
        try {
            return Files.createTempDirectory(dirPath, prefix).toFile();
        } catch (InvalidPathException e) {
            throw new IllegalArgumentException("Invalid temp directory prefix", e);
        }
    }

    public static File createTempDirKtDefault(
        String prefix,
        String suffix,
        File directory,
        int mask,
        Object marker
    ) throws IOException {
        String p = ((mask & 1) != 0) ? "tmp" : prefix;
        String s = ((mask & 2) != 0) ? null : suffix;
        File d = ((mask & 4) != 0) ? null : directory;
        return createTempDirKt(p, s, d);
    }

    private static Path resolveTargetDir(File directory) throws IOException {
        if (directory != null) {
            String raw = directory.getPath();
            return raw.isEmpty() ? Paths.get(".") : directory.toPath();
        }
        String tmpProp = System.getProperty("java.io.tmpdir");
        Path tmpPath = (tmpProp == null || tmpProp.isBlank())
            ? Paths.get("tmp")
            : Paths.get(tmpProp);
        Files.createDirectories(tmpPath);
        return tmpPath;
    }
}
