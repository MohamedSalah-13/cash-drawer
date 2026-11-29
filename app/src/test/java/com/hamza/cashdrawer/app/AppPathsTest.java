package com.hamza.cashdrawer.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppPathsTest {

    @TempDir
    Path root;

    @Test
    void aUsersSettingsAndLogMoveToTheComputersEmptyFolderAndStayWhereTheyWere() throws Exception {
        Path user = Files.createDirectories(root.resolve("user"));
        Path computer = root.resolve("computer");
        Files.writeString(user.resolve("settings.properties"), "printer=XP-80C\n");
        Files.writeString(user.resolve("openings.csv"), "time,reason\n");

        List<Path> copied = AppPaths.adopt(user, computer);

        assertEquals(2, copied.size());
        assertEquals("printer=XP-80C\n", Files.readString(computer.resolve("settings.properties")));
        assertEquals("time,reason\n", Files.readString(computer.resolve("openings.csv")));
        assertTrue(Files.exists(user.resolve("settings.properties")), "the old files are kept");
    }

    @Test
    void aComputerThatHasItsOwnSettingsTakesNothing() throws Exception {
        Path user = Files.createDirectories(root.resolve("user"));
        Path computer = Files.createDirectories(root.resolve("computer"));
        Files.writeString(user.resolve("settings.properties"), "printer=OLD\n");
        Files.writeString(user.resolve("openings.csv"), "old log\n");
        Files.writeString(computer.resolve("settings.properties"), "printer=NEW\n");

        assertTrue(AppPaths.adopt(user, computer).isEmpty());
        assertEquals("printer=NEW\n", Files.readString(computer.resolve("settings.properties")));
        assertFalse(Files.exists(computer.resolve("openings.csv")), "a log is not joined to another computer's settings");
    }

    @Test
    void theInstallersEmptyFilesAreNoSettingsYet() throws Exception {
        Path user = Files.createDirectories(root.resolve("user"));
        Path computer = Files.createDirectories(root.resolve("computer"));
        Files.writeString(user.resolve("settings.properties"), "printer=XP-80C\n");
        Files.writeString(user.resolve("openings.csv"), "time,reason\n");
        Files.createFile(computer.resolve("settings.properties"));
        Files.createFile(computer.resolve("openings.csv"));

        assertEquals(2, AppPaths.adopt(user, computer).size());
        assertEquals("time,reason\n", Files.readString(computer.resolve("openings.csv")));
        assertEquals("printer=XP-80C\n", Files.readString(computer.resolve("settings.properties")));
    }

    @Test
    void aUserWhoNeverSetItUpGivesNothing() throws Exception {
        Path computer = root.resolve("computer");
        assertTrue(AppPaths.adopt(root.resolve("nobody"), computer).isEmpty());
        assertFalse(Files.exists(computer), "no folder is made for nothing");
    }

    @Test
    void theComputersFolderIsUnderProgramData() {
        String programData = System.getenv("ProgramData");
        org.junit.jupiter.api.Assumptions.assumeTrue(programData != null && !programData.isBlank());
        System.clearProperty(AppPaths.DIRECTORY_PROPERTY);
        assertEquals(Path.of(programData, "CashDrawer"), AppPaths.directory());
    }
}
