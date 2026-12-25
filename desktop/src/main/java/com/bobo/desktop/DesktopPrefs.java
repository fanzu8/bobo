package com.bobo.desktop;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * App-specific preferences for macOS, stored in:
 *   ~/Library/Application Support/bobo/prefs.properties
 * A dedicated file (instead of global Java Preferences) keeps app data isolated and
 * removable by desktop/uninstall-mac.sh.
 */
public final class DesktopPrefs {
    private static final Path DIR = Paths.get(System.getProperty("user.home"),
            "Library", "Application Support", "bobo");
    private static final Path FILE = DIR.resolve("prefs.properties");
    private static final Properties PROPS = new Properties();

    static {
        try {
            if (Files.isRegularFile(FILE)) {
                try (InputStream in = Files.newInputStream(FILE)) {
                    PROPS.load(in);
                }
            }
        } catch (Exception e) {
            System.err.println("bobo: failed to load preferences: " + e);
        }
    }

    private DesktopPrefs() {
    }

    public static synchronized String get(String key, String fallback) {
        return PROPS.getProperty(key, fallback);
    }

    public static synchronized int getInt(String key, int fallback) {
        try {
            String v = PROPS.getProperty(key);
            return v == null ? fallback : Integer.parseInt(v.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    public static synchronized boolean getBoolean(String key, boolean fallback) {
        String v = PROPS.getProperty(key);
        return v == null ? fallback : Boolean.parseBoolean(v.trim());
    }

    public static synchronized void put(String key, String value) {
        if (value == null) PROPS.remove(key);
        else PROPS.setProperty(key, value);
        save();
    }

    public static synchronized void putInt(String key, int value) {
        PROPS.setProperty(key, String.valueOf(value));
        save();
    }

    public static synchronized void putBoolean(String key, boolean value) {
        PROPS.setProperty(key, String.valueOf(value));
        save();
    }

    private static void save() {
        try {
            Files.createDirectories(DIR);
            try (OutputStream out = Files.newOutputStream(FILE)) {
                PROPS.store(out, "bobo desktop preferences");
            }
        } catch (Exception e) {
            System.err.println("bobo: failed to save preferences: " + e);
        }
    }
}
