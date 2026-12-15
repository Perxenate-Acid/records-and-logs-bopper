package com.speedrunigtcleaner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Locates Minecraft screenshot folders:
 *  - the official launcher's .minecraft/screenshots folder;
 *  - the .minecraft/screenshots (or minecraft/screenshots) folder of every
 *    MultiMC / Prism Launcher instance.
 *
 * This class has NO dependency on Jingle, so it can be unit-tested standalone.
 */
public final class ScreenshotsDetector {

    /** Information about a detected screenshot folder. */
    public static final class FolderInfo {
        public final String name;
        public final Path screenshotsDir;
        public final long screenshotSize;
        public final int screenshotCount;

        public FolderInfo(String name, Path screenshotsDir, long screenshotSize, int screenshotCount) {
            this.name = name;
            this.screenshotsDir = screenshotsDir;
            this.screenshotSize = screenshotSize;
            this.screenshotCount = screenshotCount;
        }
    }

    private ScreenshotsDetector() {
    }

    /**
     * Returns the official launcher's screenshots folder
     * (%APPDATA%\.minecraft\screenshots on Windows, ~/.minecraft/screenshots elsewhere).
     *
     * @return the screenshots folder Path, or null if it cannot be determined
     */
    public static Path getDefaultScreenshotsDir() {
        String appData = System.getenv("APPDATA");
        Path minecraftDir;
        if (appData != null && !appData.trim().isEmpty()) {
            minecraftDir = Paths.get(appData, ".minecraft");
        } else {
            String home = System.getProperty("user.home");
            if (home == null || home.trim().isEmpty()) {
                return null;
            }
            if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
                minecraftDir = Paths.get(home, "AppData", "Roaming", ".minecraft");
            } else {
                minecraftDir = Paths.get(home, ".minecraft");
            }
        }
        return minecraftDir.resolve("screenshots");
    }

    /**
     * Lists all existing Minecraft screenshot folders:
     *  - the official launcher's .minecraft/screenshots folder, when it exists;
     *  - one entry per MultiMC / Prism Launcher instance that has a screenshots folder.
     * The official launcher folder comes first; instance folders are sorted by name.
     *
     * @param multimcPath the MultiMC / Prism Launcher installation directory (may be null or empty)
     * @return list of FolderInfo; empty if no screenshot folders were found
     */
    public static List<FolderInfo> getFolders(String multimcPath) {
        return getFolders(multimcPath, Collections.emptySet());
    }

    /**
     * Lists all existing Minecraft screenshot folders, skipping instance folders whose
     * instance name is in {@code excludedInstanceNames}. The official launcher folder is
     * never excluded (the exclusion list only applies to MultiMC / Prism instances).
     * Instance names are matched case-insensitively.
     *
     * @param multimcPath            the MultiMC / Prism Launcher installation directory (may be null or empty)
     * @param excludedInstanceNames names of instances whose screenshots must not be cleaned
     * @return list of FolderInfo; empty if no screenshot folders were found
     */
    public static List<FolderInfo> getFolders(String multimcPath, Set<String> excludedInstanceNames) {
        List<FolderInfo> folders = new ArrayList<>();
        Path defaultDir = getDefaultScreenshotsDir();
        if (defaultDir != null && Files.isDirectory(defaultDir)) {
            folders.add(createInfo("默认启动器 (.minecraft)", defaultDir));
        }
        if (multimcPath == null || multimcPath.trim().isEmpty()) {
            return folders;
        }
        Path multimcDir = Paths.get(multimcPath.trim());
        if (!MultiMCDetector.isValidMultiMCDir(multimcDir)) {
            return folders;
        }

        List<FolderInfo> instanceFolders = new ArrayList<>();
        Path instancesDir = multimcDir.resolve("instances");
        try (Stream<Path> dirs = Files.list(instancesDir)) {
            dirs.filter(Files::isDirectory).forEach(instanceDir -> {
                Path screenshotsDir = findScreenshotsDir(instanceDir);
                if (screenshotsDir != null) {
                    Path dirName = instanceDir.getFileName();
                    String name = dirName == null ? instanceDir.toString() : dirName.toString();
                    if (!isExcludedInstance(name, excludedInstanceNames)) {
                        instanceFolders.add(createInfo(name, screenshotsDir));
                    }
                }
            });
        } catch (IOException ignored) {
        }
        instanceFolders.sort(Comparator.comparing(f -> f.name));
        folders.addAll(instanceFolders);
        return folders;
    }

    /**
     * Lists the names of all MultiMC / Prism Launcher instance directories
     * (not only those that currently have a screenshots folder), sorted by name.
     * Used by the settings dialog so an instance can be excluded before it has screenshots.
     */
    public static List<String> getInstanceNames(String multimcPath) {
        List<String> names = new ArrayList<>();
        if (multimcPath == null || multimcPath.trim().isEmpty()) {
            return names;
        }
        Path multimcDir = Paths.get(multimcPath.trim());
        if (!MultiMCDetector.isValidMultiMCDir(multimcDir)) {
            return names;
        }
        try (Stream<Path> dirs = Files.list(multimcDir.resolve("instances"))) {
            dirs.filter(Files::isDirectory).forEach(instanceDir -> {
                Path dirName = instanceDir.getFileName();
                if (dirName != null) {
                    names.add(dirName.toString());
                }
            });
        } catch (IOException ignored) {
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    private static boolean isExcludedInstance(String name, Set<String> excludedInstanceNames) {
        if (excludedInstanceNames == null || excludedInstanceNames.isEmpty()) {
            return false;
        }
        for (String excluded : excludedInstanceNames) {
            if (excluded != null && excluded.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    private static FolderInfo createInfo(String name, Path screenshotsDir) {
        return new FolderInfo(
                name,
                screenshotsDir,
                ScreenshotsCleaner.getScreenshotsSize(screenshotsDir),
                ScreenshotsCleaner.countScreenshots(screenshotsDir));
    }

    /**
     * Finds the screenshots directory in an instance folder.
     * Checks .minecraft/screenshots first, then minecraft/screenshots.
     */
    private static Path findScreenshotsDir(Path instanceDir) {
        Path screenshotsDir = instanceDir.resolve(".minecraft").resolve("screenshots");
        if (Files.isDirectory(screenshotsDir)) {
            return screenshotsDir;
        }
        screenshotsDir = instanceDir.resolve("minecraft").resolve("screenshots");
        if (Files.isDirectory(screenshotsDir)) {
            return screenshotsDir;
        }
        return null;
    }
}
