package com.bobo.desktop;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * bobo stores no settings or other user data. Older builds kept preferences in
 * ~/Library/Application Support/bobo/prefs.properties; remove that legacy file
 * on startup so no old settings linger.
 */
public final class DesktopPrefs {
    private static final Path DIR = Paths.get(System.getProperty("user.home"),
            "Library", "Application Support", "bobo");
    private static final Path FILE = DIR.resolve("prefs.properties");

    private DesktopPrefs() {
    }

    public static void clearLegacy() {
        try {
            Files.deleteIfExists(FILE);
            try (java.util.stream.Stream<Path> entries = Files.list(DIR)) {
                if (!entries.findAny().isPresent()) {
                    Files.deleteIfExists(DIR);
                }
            }
        } catch (Exception ignored) {
            // No legacy data or not accessible: nothing else is written.
        }
    }
}
