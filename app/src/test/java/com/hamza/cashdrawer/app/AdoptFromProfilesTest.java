package com.hamza.cashdrawer.app;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Whose 0.1.0 files the installer's script brings over. The computer's list of users is a registry key of the test's
 * own, under HKCU, and their home folders are the test's. Unlike {@link DataFolderPermissionsTest} it does not depend
 * on who may write, so it also runs in an elevated process, as CI's is.
 */
@EnabledOnOs(OS.WINDOWS)
class AdoptFromProfilesTest {

    private static final Path SCRIPT = Path.of("..", "packaging", "protect-data.ps1");
    private static final String ADMIN = "S-1-5-21-1-2-3-500";
    private static final String CASHIER = "S-1-5-21-1-2-3-1001";
    private static final String OTHER = "S-1-12-1-11-22-33-44";

    @TempDir
    Path root;
    private Path folder;
    private String profiles;

    @BeforeEach
    void listOfUsers() throws Exception {
        folder = root.resolve("CashDrawer");
        profiles = "Software\\CashDrawerTest-" + UUID.randomUUID();
        run("reg", "add", "HKCU\\" + profiles, "/f");
    }

    @AfterEach
    void forget() throws Exception {
        run("reg", "delete", "HKCU\\" + profiles, "/f");
        if (Files.exists(folder)) {
            run("icacls", folder.toString(), "/reset", "/T", "/C", "/Q");
        }
    }

    @Test
    void anotherAdministratorInstallingBringsTheCashiersSettingsAndLog() throws Exception {
        Path admin = user(ADMIN);
        used(user(CASHIER), "CASHIER", "2026-11-20T10:00:00Z");

        install(admin);
        assertEquals("printer=CASHIER\n", settings());
        assertEquals("log of CASHIER\n", Files.readString(folder.resolve("openings.csv")));
    }

    @Test
    void theInstallingUsersOwnFilesComeFirst() throws Exception {
        Path admin = used(user(ADMIN), "ADMIN", "2026-11-01T10:00:00Z");
        used(user(CASHIER), "CASHIER", "2026-11-20T10:00:00Z");

        install(admin);
        assertEquals("printer=ADMIN\n", settings());
    }

    @Test
    void ofSeveralUsersTheOneWhoUsedItLastIsTaken() throws Exception {
        Path admin = user(ADMIN);
        used(user(OTHER), "OTHER", "2026-11-25T10:00:00Z");
        used(user(CASHIER), "CASHIER", "2026-11-20T10:00:00Z");

        install(admin);
        assertEquals("printer=OTHER\n", settings());
    }

    @Test
    void theLogSaysWhoUsedItLastThoughTheSettingsAreOlder() throws Exception {
        Path admin = user(ADMIN);
        Path cashier = used(user(CASHIER), "CASHIER", "2026-11-20T10:00:00Z");
        Files.setLastModifiedTime(cashier.resolve("settings.properties"),
                FileTime.from(Instant.parse("2026-11-01T10:00:00Z")));
        used(user(OTHER), "OTHER", "2026-11-10T10:00:00Z");

        install(admin);
        assertEquals("printer=CASHIER\n", settings());
    }

    @Test
    void aComputerThat020LeftWithoutSettingsGetsThemFromTheNextInstall() throws Exception {
        Path admin = user(ADMIN);
        used(user(CASHIER), "CASHIER", "2026-11-20T10:00:00Z");
        Files.createDirectories(folder);
        Files.createFile(folder.resolve("settings.properties"));
        Files.writeString(folder.resolve("openings.csv"), "log of 0.2.0\n");

        install(admin);
        assertEquals("printer=CASHIER\n", settings());
        assertEquals("log of 0.2.0\n", Files.readString(folder.resolve("openings.csv")), "the newer log is kept");
    }

    @Test
    void settingsTheComputerAlreadyHasAreKept() throws Exception {
        Path admin = user(ADMIN);
        used(user(CASHIER), "CASHIER", "2026-11-20T10:00:00Z");
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("settings.properties"), "printer=NEW\n");

        install(admin);
        assertEquals("printer=NEW\n", settings());
    }

    @Test
    void aFolderThatIsALinkIsNotFollowed() throws Exception {
        Path admin = user(ADMIN);
        Path elsewhere = used(root.resolve("elsewhere"), "SECRET", "2026-11-20T10:00:00Z");
        Path cashier = user(CASHIER);
        Files.createDirectories(cashier.getParent());
        run("cmd", "/c", "mklink", "/J", cashier.toString(), elsewhere.toString());
        assertTrue(Files.exists(cashier.resolve("settings.properties")), "the link leads there");
        try {
            installLosing(admin);
            assertEquals("", settings());
        } finally {
            Files.delete(cashier);
        }
    }

    @Test
    void aLinkHigherUpIsNotFollowed() throws Exception {
        Path admin = user(ADMIN);
        Path elsewhere = root.resolve("elsewhere");
        used(elsewhere.resolve("CashDrawer"), "SECRET", "2026-11-20T10:00:00Z");
        Path roaming = user(CASHIER).getParent();
        Files.createDirectories(roaming.getParent());
        run("cmd", "/c", "mklink", "/J", roaming.toString(), elsewhere.toString());
        try {
            installLosing(admin);
            assertEquals("", settings());
        } finally {
            Files.delete(roaming);
        }
    }

    @Test
    void aSecondNameOfAnotherFileIsNotCopied() throws Exception {
        Path admin = user(ADMIN);
        Path secret = Files.writeString(root.resolve("secret.txt"), "SECRET\n");
        Path cashier = used(user(CASHIER), "CASHIER", "2026-11-20T10:00:00Z");
        Files.delete(cashier.resolve("settings.properties"));
        Files.createLink(cashier.resolve("settings.properties"), secret);

        installLosing(admin);
        assertEquals("", settings());
    }

    @Test
    void oneUsersLinkDoesNotHideAnotherUsersSettings() throws Exception {
        Path admin = user(ADMIN);
        used(user(CASHIER), "CASHIER", "2026-11-20T10:00:00Z");
        Path secret = Files.writeString(root.resolve("secret.txt"), "SECRET\n");
        Path other = Files.createDirectories(user(OTHER));
        Files.createLink(other.resolve("settings.properties"), secret);

        install(admin);
        assertEquals("printer=CASHIER\n", settings());
    }

    /**
     * The folder is changed for a link after the script has chosen it and before it copies: the script under test says
     * when it is there, and waits.
     */
    @Test
    void aFolderChangedForALinkMeanwhileIsNotFollowed() throws Exception {
        Path admin = user(ADMIN);
        Path elsewhere = used(root.resolve("elsewhere"), "SECRET", "2026-11-20T10:00:00Z");
        Path cashier = used(user(CASHIER), "CASHIER", "2026-11-20T10:00:00Z");
        Path chosen = root.resolve("chosen");
        Path goOn = root.resolve("go-on");
        String script = Files.readString(SCRIPT);
        String afterChoosing = "        if ($adopted) {";
        assertEquals(2, script.split(Pattern.quote(afterChoosing), -1).length, "one place to wait at");
        Path waiting = Files.writeString(root.resolve("waiting.ps1"), script.replace(afterChoosing,
                "        New-Item '" + chosen + "' | Out-Null\r\n"
                        + "        while (-not (Test-Path '" + goOn + "')) { Start-Sleep -Milliseconds 20 }\r\n"
                        + afterChoosing));

        Process install = new ProcessBuilder(command(waiting, admin)).redirectErrorStream(true)
                .redirectOutput(root.resolve("output.txt").toFile()).start();
        Path moved = cashier.resolveSibling("moved");
        try {
            Instant until = Instant.now().plusSeconds(60);
            while (!Files.exists(chosen)) {
                assertTrue(install.isAlive() && Instant.now().isBefore(until), "the script chose a folder");
                Thread.sleep(20);
            }
            try {
                Files.move(cashier, moved);
                run("cmd", "/c", "mklink", "/J", cashier.toString(), elsewhere.toString());
            } catch (IOException refused) {
                // Windows does not move a folder whose files are open: that is an answer too.
            }
            Files.createFile(goOn);
            assertTrue(install.waitFor(60, TimeUnit.SECONDS), "the script ended");
            assertEquals(0, install.exitValue(), Files.readString(root.resolve("output.txt"), StandardCharsets.ISO_8859_1));
            assertEquals("printer=CASHIER\n", settings());
        } finally {
            install.destroyForcibly().waitFor();
            if (Files.exists(moved)) {
                Files.deleteIfExists(cashier);
            }
        }
    }

    @Test
    void aServicesAccountIsNotAUser() throws Exception {
        Path admin = user(ADMIN);
        used(user("S-1-5-18"), "SYSTEM", "2026-11-20T10:00:00Z");

        install(admin);
        assertEquals("", settings());
    }

    @Test
    void aFileThatCannotBeCopiedStillLeavesTheFolderClosed() throws Exception {
        Path admin = user(ADMIN);
        Path settings = used(user(CASHIER), "CASHIER", "2026-11-20T10:00:00Z").resolve("settings.properties");
        String everyone = "*S-1-1-0";
        run("icacls", settings.toString(), "/deny", everyone + ":(RD)");
        try {
            installLosing(admin);
        } finally {
            run("icacls", settings.toString(), "/remove:d", everyone);
        }
        assertEquals("", settings(), "nothing was copied");
        assertFalse(run("icacls", folder.toString()).contains("(I)"), "nothing is inherited from the folder above");
    }

    /** A user of the computer with this SID; answers where 0.1.0 would keep that user's files, not made yet. */
    private Path user(String sid) throws Exception {
        Path home = Files.createDirectories(root.resolve("Users").resolve(sid));
        run("reg", "add", "HKCU\\" + profiles + "\\" + sid, "/v", "ProfileImagePath", "/t", "REG_EXPAND_SZ", "/d",
                home.toString(), "/f");
        return home.resolve("AppData").resolve("Roaming").resolve("CashDrawer");
    }

    private static Path used(Path files, String name, String lastUse) throws IOException {
        Files.createDirectories(files);
        Files.writeString(files.resolve("settings.properties"), "printer=" + name + "\n");
        Files.writeString(files.resolve("openings.csv"), "log of " + name + "\n");
        for (String file : List.of("settings.properties", "openings.csv")) {
            Files.setLastModifiedTime(files.resolve(file), FileTime.from(Instant.parse(lastUse)));
        }
        return files;
    }

    private String settings() throws IOException {
        return Files.readString(folder.resolve("settings.properties"));
    }

    /** As setup.iss runs it: the installing user's folder, and the list of users. */
    private void install(Path installingUser) throws Exception {
        run(command(SCRIPT, installingUser));
    }

    /** As {@link #install}, where a user's settings were there and none could be taken: Setup says so. */
    private void installLosing(Path installingUser) throws Exception {
        runFor(2, command(SCRIPT, installingUser));
    }

    private String[] command(Path script, Path installingUser) {
        return new String[]{"powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                script.toAbsolutePath().toString(), "-Folder", folder.toString(),
                "-AdoptFrom", installingUser.toString(), "-AdoptFromProfiles", "HKCU:\\" + profiles};
    }

    private static String run(String... command) throws IOException, InterruptedException {
        return runFor(0, command);
    }

    private static String runFor(int expected, String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = process.waitFor();
        if (code != expected) {
            throw new IOException(String.join(" ", command) + " ended with " + code + ": " + output);
        }
        return output;
    }
}
