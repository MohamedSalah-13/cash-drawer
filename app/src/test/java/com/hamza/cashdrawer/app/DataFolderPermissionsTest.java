package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerKick;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * The installer's own permissions script, run on a folder of the test's, then the program at work in it as a cashier
 * with a standard Windows account. That is the test's own process when it is not elevated: Windows takes the
 * administrator's rights out of an unelevated process, as UAC does for every program a person starts.
 */
@EnabledOnOs(OS.WINDOWS)
class DataFolderPermissionsTest {

    private static final Path SCRIPT = Path.of("..", "packaging", "protect-data.ps1");

    @TempDir
    Path root;
    private Path folder;

    @BeforeEach
    void protect() throws Exception {
        assumeFalse(elevated(), "an elevated process is an administrator, whom the permissions let do anything");
        folder = root.resolve("CashDrawer");
        run("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", SCRIPT.toAbsolutePath().toString(),
                "-Folder", folder.toString());
    }

    @AfterEach
    void unprotect() throws Exception {
        if (folder != null && Files.exists(folder)) {
            // The test made the files, so it owns them, and an owner may always change who else may write them.
            run("icacls", folder.toString(), "/reset", "/T", "/C", "/Q");
        }
    }

    @Test
    void theScriptMakesEveryFileTheProgramWrites() {
        for (String name : List.of("settings.properties", "openings.csv", "openings.pending.csv", "openings.lock",
                "tray.lock")) {
            assertTrue(Files.isRegularFile(folder.resolve(name)), name);
        }
    }

    @Test
    void theCashierAddsToTheLogButCannotRewriteOrDeleteIt() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"));
        log.record("tray", true, "");
        log.record("hotkey", false, "WRONG_PIN");
        List<String> lines = Files.readAllLines(log.file(), StandardCharsets.UTF_8);
        assertEquals(3, lines.size(), "the header and two openings");
        assertTrue(lines.get(2).contains("WRONG_PIN"));

        assertThrows(AccessDeniedException.class, () -> Files.writeString(log.file(), "nothing happened\n"));
        assertThrows(AccessDeniedException.class, () -> Files.delete(log.file()));
        assertThrows(AccessDeniedException.class, () -> Files.move(log.file(), folder.resolve("old.csv")));
        assertEquals(lines, Files.readAllLines(log.file(), StandardCharsets.UTF_8), "the log is as it was");
    }

    @Test
    void theCashierReadsTheSettingsButCannotChangeThem() throws Exception {
        Settings mine = new Settings(new DrawerConfig(DrawerConfig.Type.PRINTER, "XP-80C", "", 0, "", 0,
                DrawerKick.standard()), "F9");
        assertThrows(AccessDeniedException.class, () -> mine.save(folder.resolve("settings.properties")),
                "the settings window answers this by asking Windows for an administrator");
        assertThrows(AccessDeniedException.class,
                () -> Files.writeString(folder.resolve("settings.properties"), "secret=\n"));
        assertThrows(AccessDeniedException.class, () -> Files.delete(folder.resolve("settings.properties")));
        assertNotNull(Settings.load(folder.resolve("settings.properties")), "read: an empty file is the defaults");
    }

    @Test
    void theWorkingFilesStayTheCashiersAndNoOtherFileCanBeMade() throws Exception {
        Path pending = folder.resolve("openings.pending.csv");
        Files.writeString(pending, "a line waiting\n", StandardOpenOption.APPEND);
        Files.write(pending, new byte[0]);
        assertEquals(0, Files.size(pending));
        for (String lock : List.of("tray.lock", "openings.lock")) {
            try (FileChannel channel = FileChannel.open(folder.resolve(lock), StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE); FileLock held = channel.tryLock()) {
                assertNotNull(held, lock);
            }
        }
        assertThrows(AccessDeniedException.class, () -> Files.createFile(folder.resolve("openings (2).csv")));
    }

    @Test
    void anUpgradeFrom010BringsTheUsersSettingsAndLogBeforeClosingTheFolder() throws Exception {
        Path user = Files.createDirectories(root.resolve("user-0.1.0"));
        Files.writeString(user.resolve("settings.properties"), "printer=XP-80C\n");
        Files.writeString(user.resolve("openings.csv"), "﻿time,reason,user,result,detail\n");
        Path upgraded = root.resolve("upgraded");
        try {
            run("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                    SCRIPT.toAbsolutePath().toString(), "-Folder", upgraded.toString(), "-AdoptFrom", user.toString());
            assertEquals("printer=XP-80C\n", Files.readString(upgraded.resolve("settings.properties")));
            assertTrue(Files.readString(upgraded.resolve("openings.csv"), StandardCharsets.UTF_8).contains("time,reason"));
            assertThrows(AccessDeniedException.class,
                    () -> Files.writeString(upgraded.resolve("settings.properties"), "secret=\n"), "and closed after");

            // A second install finds settings of its own and copies nothing over them.
            Files.writeString(user.resolve("settings.properties"), "printer=OLD\n");
            run("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                    SCRIPT.toAbsolutePath().toString(), "-Folder", upgraded.toString(), "-AdoptFrom", user.toString());
            assertEquals("printer=XP-80C\n", Files.readString(upgraded.resolve("settings.properties")));
        } finally {
            run("icacls", upgraded.toString(), "/reset", "/T", "/C", "/Q");
        }
    }

    private static boolean elevated() throws Exception {
        // S-1-16-12288 is the high integrity level: a process an administrator elevated.
        return run("whoami", "/groups").contains("S-1-16-12288");
    }

    private static String run(String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = process.waitFor();
        if (code != 0) {
            throw new IOException(String.join(" ", command) + " ended with " + code + ": " + output);
        }
        return output;
    }
}
