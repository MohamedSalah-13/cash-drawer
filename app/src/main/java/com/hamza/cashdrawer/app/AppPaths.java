package com.hamza.cashdrawer.app;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Where this program keeps its files on a computer: {@code %ProgramData%\CashDrawer}, one folder for the whole
 * computer, as the program is installed for the whole computer. Every Windows user of the till sees the same drawer,
 * the same settings and one log; the installer lets a cashier read the settings and add to the log, nothing more.
 *
 * <p>Version 0.1.0 kept them in each user's own {@code %APPDATA%\CashDrawer}. {@link #adoptUserFiles()} copies that
 * user's files over once, when the computer's folder has none yet.
 */
public final class AppPaths {

    /** Names another folder, for a test or a second drawer on one computer. */
    public static final String DIRECTORY_PROPERTY = "cashdrawer.dir";
    private static final String FOLDER = "CashDrawer";
    private static final String SETTINGS = "settings.properties";
    private static final String LOG = "openings.csv";

    private AppPaths() {
    }

    public static Path directory() {
        String named = System.getProperty(DIRECTORY_PROPERTY);
        if (named != null && !named.isBlank()) {
            return Path.of(named);
        }
        String programData = System.getenv("ProgramData");
        if (programData != null && !programData.isBlank()) {
            return Path.of(programData).resolve(FOLDER);
        }
        return userDirectory();
    }

    /** This Windows user's own folder, where version 0.1.0 kept everything. */
    static Path userDirectory() {
        String appData = System.getenv("APPDATA");
        Path base = appData == null || appData.isBlank() ? Path.of(System.getProperty("user.home")) : Path.of(appData);
        return base.resolve(FOLDER);
    }

    public static Path settingsFile() {
        return directory().resolve(SETTINGS);
    }

    public static Path logFile() {
        return directory().resolve(LOG);
    }

    public static Path lockFile() {
        return directory().resolve("tray.lock");
    }

    /**
     * Copies this user's settings and log from the folder version 0.1.0 used, when the computer's folder has none of
     * its own yet. The old files stay where they are. A failure is said on the console and changes nothing: the
     * program then starts with its defaults, as on a new computer.
     *
     * <p>In an installed copy the cashier may not write the computer's settings, so this succeeds only where nobody
     * protected the folder - a developer's run. The installer does the same copy, as an administrator, with
     * {@code protect-data.ps1}: the installing user's files, or else those of the user who used 0.1.0 last.
     */
    public static void adoptUserFiles() {
        String named = System.getProperty(DIRECTORY_PROPERTY);
        Path to = directory();
        Path from = userDirectory();
        if ((named != null && !named.isBlank()) || from.equals(to)) {
            return;
        }
        try {
            adopt(from, to);
        } catch (IOException e) {
            System.err.println("The settings of " + from + " were not copied to " + to + ": " + e.getMessage());
        }
    }

    /** Copies the settings and the log from {@code from} where {@code to} lacks them; answers what was copied. */
    static List<Path> adopt(Path from, Path to) throws IOException {
        List<Path> copied = new ArrayList<>();
        // The installer makes the computer's files empty; empty is none yet.
        if (!Files.isRegularFile(from.resolve(SETTINGS)) || filled(to.resolve(SETTINGS))) {
            return copied;
        }
        Files.createDirectories(to);
        // The log first: settings that arrived without their log would make the next start skip it.
        for (String name : List.of(LOG, SETTINGS)) {
            Path source = from.resolve(name);
            Path target = to.resolve(name);
            if (Files.isRegularFile(source) && !filled(target)) {
                Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                copied.add(target);
            }
        }
        return copied;
    }

    private static boolean filled(Path file) throws IOException {
        return Files.exists(file) && Files.size(file) > 0;
    }
}
