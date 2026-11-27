package com.hamza.cashdrawer.app;

import java.nio.file.Path;

/** Where this program keeps its files on a computer: {@code %APPDATA%\CashDrawer}. */
public final class AppPaths {

    /** Names another folder, for a test or a second drawer on one computer. */
    public static final String DIRECTORY_PROPERTY = "cashdrawer.dir";

    private AppPaths() {
    }

    public static Path directory() {
        String named = System.getProperty(DIRECTORY_PROPERTY);
        if (named != null && !named.isBlank()) {
            return Path.of(named);
        }
        String appData = System.getenv("APPDATA");
        Path base = appData == null || appData.isBlank() ? Path.of(System.getProperty("user.home")) : Path.of(appData);
        return base.resolve("CashDrawer");
    }

    public static Path settingsFile() {
        return directory().resolve("settings.properties");
    }

    public static Path logFile() {
        return directory().resolve("openings.csv");
    }

    public static Path lockFile() {
        return directory().resolve("tray.lock");
    }
}
