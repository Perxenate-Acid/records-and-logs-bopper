package com.speedrunigtcleaner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Core logic for cleaning Minecraft screenshots in a screenshots folder.
 * This class has NO dependency on Jingle, so it can be unit-tested standalone.
 *
 * Minecraft-generated screenshot files:
 *  - yyyy-MM-dd_HH.mm.ss.png        (normal screenshot)
 *  - yyyy-MM-dd_HH.mm.ss_N.png      (second and later screenshot in the same second)
 *
 * Only files matching the Minecraft naming pattern above are ever deleted.
 * Anything else — including user-placed images that merely end in ".png"
 * (e.g. "my-favorite-build.png") — is skipped, and directories are never touched.
 */
public final class ScreenshotsCleaner {

    /**
     * Matches Minecraft-generated screenshot files:
     *  - yyyy-MM-dd_HH.mm.ss.png
     *  - yyyy-MM-dd_HH.mm.ss_N.png
     * Deliberately does NOT match user-placed images like "my-build.png".
     */
    private static final Pattern MC_SCREENSHOT_PATTERN = Pattern.compile(
            "^\\d{4}-\\d{2}-\\d{2}_\\d{2}\\.\\d{2}\\.\\d{2}(?:_\\d+)?\\.png$",
            Pattern.CASE_INSENSITIVE);

    /** Result of a cleaning operation. */
    public static final class CleanResult {
        public final int filesDeleted;
        public final long bytesFreed;
        public final int failures;
        public final int filesSkipped;

        public CleanResult(int filesDeleted, long bytesFreed, int failures, int filesSkipped) {
            this.filesDeleted = filesDeleted;
            this.bytesFreed = bytesFreed;
            this.failures = failures;
            this.filesSkipped = filesSkipped;
        }
    }

    private ScreenshotsCleaner() {
    }

    /**
     * Returns true if the file name matches Minecraft's screenshot naming pattern.
     * Does NOT read file content — safe to call on many files.
     */
    public static boolean isScreenshotFileName(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            return false;
        }
        Path name = file.getFileName();
        if (name == null) {
            return false;
        }
        return MC_SCREENSHOT_PATTERN.matcher(name.toString()).matches();
    }

    /**
     * Returns true if the file is a deletable screenshot — i.e. a regular file
     * whose name matches Minecraft's screenshot naming pattern. User-placed files
     * (even ones named like "my-build.png") are NOT deletable.
     */
    public static boolean isDeletableScreenshot(Path file) {
        return isScreenshotFileName(file);
    }

    /**
     * Total size in bytes of all deletable screenshot files under the given directory
     * (0 if it does not exist).
     */
    public static long getScreenshotsSize(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return 0;
        }
        final long[] total = {0};
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.filter(Files::isRegularFile)
                .filter(ScreenshotsCleaner::isDeletableScreenshot)
                .forEach(p -> {
                    try {
                        total[0] += Files.size(p);
                    } catch (IOException ignored) {
                    }
                });
        } catch (IOException ignored) {
        }
        return total[0];
    }

    /**
     * Number of deletable screenshot files under the given directory
     * (0 if it does not exist).
     */
    public static int countScreenshots(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return 0;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            return (int) walk.filter(Files::isRegularFile)
                             .filter(ScreenshotsCleaner::isDeletableScreenshot)
                             .count();
        } catch (IOException ignored) {
            return 0;
        }
    }

    /**
     * Deletes deletable screenshot files inside the given directory.
     * Only files matching Minecraft's screenshot naming pattern are deleted;
     * user-placed files and directories are never touched (non-matching files
     * are counted in filesSkipped).
     * If {@code keepRecent > 0}, the most recently modified {@code keepRecent}
     * deletable screenshot files are preserved.
     *
     * @param dir        the screenshots directory (e.g. .minecraft/screenshots)
     * @param keepRecent number of newest screenshot files to keep (0 = delete all deletable screenshots)
     * @return CleanResult with deletion statistics
     */
    public static CleanResult cleanScreenshots(Path dir, int keepRecent) {
        if (dir == null || !Files.exists(dir)) {
            return new CleanResult(0, 0, 0, 0);
        }

        // Determine which screenshot files to keep (most recently modified first).
        Set<Path> keepSet = new HashSet<>();
        if (keepRecent > 0) {
            List<Path> screenshotFiles = new ArrayList<>();
            try (Stream<Path> walk = Files.walk(dir)) {
                walk.filter(Files::isRegularFile)
                    .filter(ScreenshotsCleaner::isDeletableScreenshot)
                    .forEach(screenshotFiles::add);
            } catch (IOException ignored) {
            }
            screenshotFiles.sort((a, b) -> {
                try {
                    FileTime ta = Files.getLastModifiedTime(a);
                    FileTime tb = Files.getLastModifiedTime(b);
                    return tb.compareTo(ta); // newest first
                } catch (IOException e) {
                    return 0;
                }
            });
            int limit = Math.min(keepRecent, screenshotFiles.size());
            for (int i = 0; i < limit; i++) {
                keepSet.add(screenshotFiles.get(i));
            }
        }

        int deleted = 0;
        int failures = 0;
        long freed = 0;
        int skipped = 0;

        List<Path> paths = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.forEach(paths::add);
        } catch (IOException ignored) {
        }

        for (Path p : paths) {
            if (p.equals(dir)) {
                continue; // keep the root folder
            }
            if (Files.isDirectory(p)) {
                continue; // never touch directories (user may have placed them)
            }
            // Regular file: only delete if it's a Minecraft-generated screenshot.
            if (!isDeletableScreenshot(p)) {
                skipped++;
                continue;
            }
            if (keepSet.contains(p)) {
                continue; // preserve this screenshot file
            }
            try {
                long size = Files.size(p);
                Files.delete(p);
                freed += size;
                deleted++;
            } catch (IOException ignored) {
                // File is locked or in use (e.g. game is running and writing to it).
                failures++;
            }
        }
        return new CleanResult(deleted, freed, failures, skipped);
    }

    /** Convenience: delete ALL deletable screenshot files (keepRecent = 0). */
    public static CleanResult cleanAllScreenshots(Path dir) {
        return cleanScreenshots(dir, 0);
    }
}
