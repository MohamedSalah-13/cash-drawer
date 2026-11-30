package com.hamza.cashdrawer.app;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * What the installer's script makes of a data folder somebody arranged before it ran: Windows lets every user make a
 * folder in {@code %ProgramData%}. Most of it does not depend on who may write, so it also runs in an elevated process,
 * as CI's is; a folder that belongs to another user can be made only there.
 */
@EnabledOnOs(OS.WINDOWS)
class PlantedDataFolderTest {

    private static final Path SCRIPT = Path.of("..", "packaging", "protect-data.ps1");
    /** 0.2.0's own script, as its installer ran it: what it left is what an upgrade meets. */
    private static final Path SCRIPT_020 = Path.of("src", "test", "resources", "protect-data-0.2.0.ps1");
    private static final List<String> FILES = List.of("settings.properties", "openings.csv", "openings.pending.csv",
            "openings.lock", "tray.lock");
    /** The script's exit code for "closed, but something that stood there was not copied". */
    private static final int NOT_CARRIED_OVER = 2;
    private static final String EVERYONE = "*S-1-1-0";
    private static final String SYSTEM = "*S-1-5-18";
    private static final String ADMINS = "*S-1-5-32-544";
    private static final String USERS = "*S-1-5-32-545";
    /** The permissions of Windows' own %ProgramData%: any user may make a folder in it. */
    private static final String PROGRAM_DATA = "D:PAI(A;OICIIO;GA;;;CO)(A;OICI;FA;;;SY)(A;OICI;FA;;;BA)"
            + "(A;OICI;0x1200a9;;;BU)(A;CI;DCLCRPCR;;;BU)";

    @TempDir
    Path root;
    private Path programData;
    private Path folder;

    @BeforeEach
    void paths() throws Exception {
        programData = Files.createDirectory(root.resolve("ProgramData"));
        folder = programData.resolve("CashDrawer");
    }

    @AfterEach
    void unprotect() throws Exception {
        // Links before anything goes through the folders: icacls /T would follow them. The folder one is in must first
        // let it be deleted.
        if (Files.isDirectory(folder) && !isLink(folder)) {
            run("icacls", folder.toString(), "/reset");
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path link : walk.filter(PlantedDataFolderTest::isLink).toList()) {
                Files.delete(link);
            }
        }
        if (elevated()) {
            run("icacls", root.toString(), "/setowner", ADMINS, "/T", "/C", "/Q");
        }
        run("icacls", root.toString(), "/reset", "/T", "/C", "/Q");
    }

    @Test
    void aJunctionInThePlaceOfTheFolderIsNotFollowed() throws Exception {
        Path elsewhere = Files.createDirectory(root.resolve("elsewhere"));
        Path victim = Files.writeString(elsewhere.resolve("openings.csv"), "somebody else's\n");
        List<AclEntry> folderBefore = permissions(elsewhere);
        List<AclEntry> fileBefore = permissions(victim);
        junction(folder, elsewhere);

        installLosing();
        assertFolderIsClosed();
        assertEquals(List.of("openings.csv"), names(elsewhere), "nothing was made where the link leads");
        assertEquals("somebody else's\n", Files.readString(victim));
        assertEquals(fileBefore, permissions(victim));
        assertEquals(folderBefore, permissions(elsewhere));
        assertEquals("", read("openings.csv"), "and nothing was copied from there");
    }

    /** What 0.2.0 made of a junction: icacls closed the link itself, and the files it led to. */
    @Test
    void aJunction020ClosedIsNotKept() throws Exception {
        Path elsewhere = Files.createDirectory(root.resolve("elsewhere"));
        junction(folder, elsewhere);
        if (elevated()) {
            run("icacls", folder.toString(), "/setowner", ADMINS, "/L");
        }
        run("icacls", folder.toString(), "/inheritance:r", "/grant:r", SYSTEM + ":(OI)(CI)F", ADMINS + ":(OI)(CI)F",
                USERS + ":(OI)(CI)RX", "/L");

        installLosing();
        assertFolderIsClosed();
        assertEquals(List.of(), names(elsewhere));
    }

    @Test
    void whatIsNotAFolderIsPutAside() throws Exception {
        Files.writeString(folder, "a file\n");
        install();
        assertFolderIsClosed();
        assertEquals("a file\n", Files.readString(putAside(programData, "CashDrawer")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"settings.properties", "openings.csv", "openings.pending.csv", "openings.lock", "tray.lock"})
    void aFileThatIsASecondNameOfAnotherIsLeftAlone(String name) throws Exception {
        Files.createDirectory(folder);
        Path victim = secret();
        List<AclEntry> before = permissions(victim);
        Files.createLink(folder.resolve(name), victim);

        if (name.endsWith(".lock")) {
            install();
        } else {
            installLosing();
        }
        assertFolderIsClosed();
        assertEquals("", read(name), "a file users may not read was not copied to where they may");
        assertEquals("SECRET\n", Files.readString(victim));
        assertEquals(before, permissions(victim));
    }

    @Test
    void theSettingsOf010AreNotWrittenThroughASecondName() throws Exception {
        Path user = Files.createDirectory(root.resolve("user-0.1.0"));
        Files.writeString(user.resolve("settings.properties"), "printer=XP-80C\n");
        Path victim = Files.createFile(root.resolve("victim.conf"));
        Files.createDirectory(folder);
        Files.createLink(folder.resolve("settings.properties"), victim);
        run("icacls", victim.toString(), "/inheritance:r", "/grant:r", "*" + me() + ":F");

        installLosing("-AdoptFrom", user.toString());
        assertEquals("printer=XP-80C\n", read("settings.properties"));
        assertEquals("", Files.readString(victim));
    }

    @Test
    void anEntryThePreCreatorGaveDoesNotSurvive() throws Exception {
        Files.createDirectory(folder);
        run("icacls", folder.toString(), "/grant", EVERYONE + ":(OI)(CI)F");
        install();
        assertFolderIsClosed();
    }

    @Test
    void theSettingsAndTheLogOfAFolderPutAsideAreCopied() throws Exception {
        Files.createDirectory(folder);
        for (String name : List.of("settings.properties", "openings.csv", "openings.pending.csv")) {
            Files.writeString(folder.resolve(name), "own " + name + "\n");
        }
        Files.writeString(folder.resolve("accounts.xlsx"), "a person's\n");

        install();
        assertFolderIsClosed();
        for (String name : List.of("settings.properties", "openings.csv", "openings.pending.csv")) {
            assertEquals("own " + name + "\n", read(name));
        }
        Path aside = putAside(programData, "CashDrawer");
        assertEquals("a person's\n", Files.readString(aside.resolve("accounts.xlsx")), "nothing is lost");
        assertEquals("own settings.properties\n", Files.readString(aside.resolve("settings.properties")));
    }

    @Test
    void aLinkedFolderInAFolderPutAsideIsNotFollowed() throws Exception {
        Files.createDirectory(folder);
        Path elsewhere = Files.createDirectory(root.resolve("elsewhere"));
        junction(folder.resolve("settings.properties"), elsewhere);
        installLosing();
        assertFolderIsClosed();
        assertEquals("", read("settings.properties"));
        assertEquals(List.of(), names(elsewhere));
    }

    /** The other tests of an upgrade stand on this: what they start from is what an install of 0.2.0 leaves. */
    @Test
    void whatAnInstallOf020LeavesIsClosedAndTheAdministrators() throws Exception {
        made020();
        closed020();
        assertEquals("D:PAI(A;OICI;FA;;;SY)(A;OICI;FA;;;BA)(A;OICI;0x1200a9;;;BU)", sddl(folder));
        if (elevated()) {
            assertEquals("O:BA", security(folder, "Owner"), "the folder");
            for (String name : FILES) {
                assertEquals("O:BA", security(folder.resolve(name), "Owner"), name);
            }
        }
    }

    /**
     * A folder of 0.2.0's in which an account kept an entry of its own: 0.2.0's commands take away what was inherited,
     * and replace the entries of three groups, but nobody else's. It is not closed, so it is replaced; what the program
     * keeps goes with it, and the rest stays where it was.
     */
    @Test
    void aFolderOf020InWhichAnAccountKeptAnEntryIsReplacedWithWhatTheProgramKeeps() throws Exception {
        made020();
        Files.writeString(folder.resolve("settings.properties"), "printer=XP-80C\n");
        Files.writeString(folder.resolve("openings.csv"), "log\n");
        Files.writeString(folder.resolve("openings.pending.csv"), "waiting\n");
        Files.writeString(folder.resolve("accounts.xlsx"), "an administrator's\n");
        closed020();
        run("icacls", folder.toString(), "/grant", "*" + me() + ":(OI)(CI)F");

        String said = install();
        assertFolderIsClosed();
        assertEquals("printer=XP-80C\n", read("settings.properties"));
        assertEquals("log\n", read("openings.csv"));
        assertEquals("waiting\n", read("openings.pending.csv"));
        assertEquals(FILES.size(), names(folder).size());
        assertEquals("an administrator's\n",
                Files.readString(putAside(programData, "CashDrawer").resolve("accounts.xlsx")));
        assertTrue(said.contains("others may write to it"), said);
    }

    @Test
    void anUpgradeFrom020KeepsTheFolderTheSettingsAndTheLog() throws Exception {
        made020();
        Files.writeString(folder.resolve("settings.properties"), "printer=XP-80C\n");
        Files.writeString(folder.resolve("openings.csv"), "log\n");
        Files.writeString(folder.resolve("openings.pending.csv"), "waiting\n");
        Files.writeString(folder.resolve("accounts.xlsx"), "an administrator's\n");
        Path user = Files.createDirectory(root.resolve("user-0.1.0"));
        Files.writeString(user.resolve("settings.properties"), "printer=OLD\n");
        closed020();

        String said = install("-AdoptFrom", user.toString());
        assertEquals(List.of("CashDrawer"), names(programData), () -> "the same folder: none was put aside. " + said);
        assertFolderIsClosed();
        assertEquals("printer=XP-80C\n", read("settings.properties"));
        assertEquals("log\n", read("openings.csv"));
        assertEquals("waiting\n", read("openings.pending.csv"));
        assertEquals("an administrator's\n", read("accounts.xlsx"));
        assertEquals(FILES.size() + 1, names(folder).size(), "the same files: none was put aside");
    }

    @Test
    void theEmptySettingsOf020AreFilledFromAUserOf010() throws Exception {
        made020();
        Files.writeString(folder.resolve("openings.csv"), "log of 0.2.0\n");
        closed020();
        Path user = Files.createDirectory(root.resolve("user-0.1.0"));
        Files.writeString(user.resolve("settings.properties"), "printer=XP-80C\n");
        Files.writeString(user.resolve("openings.csv"), "log of 0.1.0\n");

        install("-AdoptFrom", user.toString());
        assertFolderIsClosed();
        assertEquals("printer=XP-80C\n", read("settings.properties"));
        assertEquals("log of 0.2.0\n", read("openings.csv"), "the newer log is kept");
        assertEquals(FILES.size(), names(folder).size());
    }

    @Test
    void aLogTheCashierGaveASecondNameIsStillTheLog() throws Exception {
        made020();
        Files.writeString(folder.resolve("openings.csv"), "log\n");
        closed020();
        Files.createLink(root.resolve("mine.csv"), folder.resolve("openings.csv"));

        install();
        assertFolderIsClosed();
        assertEquals("log\n", read("openings.csv"));
    }

    @Test
    void linksPlantedBefore020ClosedTheFolderGo() throws Exception {
        made020();
        Path elsewhere = Files.createDirectory(root.resolve("elsewhere"));
        junction(folder.resolve("openings.csv"), elsewhere);
        closed020();
        Path victim = secret();
        List<AclEntry> before = permissions(victim);
        run("icacls", folder.toString(), "/grant", "*" + me() + ":F");
        Files.delete(folder.resolve("tray.lock"));
        Files.createLink(folder.resolve("tray.lock"), victim);
        Files.createLink(folder.resolve("settings.properties.new"), victim);
        run("icacls", folder.toString(), "/remove:g", "*" + me());

        installLosing();
        assertFolderIsClosed();
        assertEquals(List.of(), names(elsewhere));
        assertEquals(before, permissions(victim));
        assertEquals("SECRET\n", Files.readString(victim));
        assertFalse(Files.exists(folder.resolve("settings.properties.new")),
                "an administrator's Save writes to this name first");
        assertEquals(List.of("CashDrawer"), names(programData), "the folder itself is kept");
    }

    /**
     * Another folder is put in the place of the one renamed, before the script has made its own: the script under test
     * says when it is there, and waits.
     */
    @Test
    void aJunctionMadeMeanwhileIsNotFollowed() throws Exception {
        Path elsewhere = Files.createDirectory(root.resolve("elsewhere"));
        Files.createDirectory(folder);
        Files.writeString(folder.resolve("settings.properties"), "printer=XP-80C\n");

        Path renamed = root.resolve("renamed");
        Path goOn = root.resolve("go-on");
        Process install = waitingAt("                MakeFolder();", renamed, goOn);
        try {
            await(install, renamed);
            junction(folder, elsewhere);
            Files.createFile(goOn);
            assertTrue(install.waitFor(60, TimeUnit.SECONDS), "the script ended");
            assertEquals(0, install.exitValue(), output());
        } finally {
            install.destroyForcibly().waitFor();
        }
        assertFolderIsClosed();
        assertEquals(List.of(), names(elsewhere));
        assertEquals("printer=XP-80C\n", read("settings.properties"));
    }

    /** The same for the settings to copy: between the rename and the copy their folder is still its owner's. */
    @Test
    void aFolderPutAsideThatBecomesAJunctionIsNotFollowed() throws Exception {
        Path elsewhere = Files.createDirectory(root.resolve("elsewhere"));
        Files.writeString(elsewhere.resolve("settings.properties"), "SECRET\n");
        Files.createDirectory(folder);
        Files.writeString(folder.resolve("settings.properties"), "printer=XP-80C\n");

        Path renamed = root.resolve("renamed");
        Path goOn = root.resolve("go-on");
        Process install = waitingAt("                MakeFolder();", renamed, goOn);
        try {
            await(install, renamed);
            Path aside = putAside(programData, "CashDrawer");
            Files.move(aside, root.resolve("moved"));
            junction(aside, elsewhere);
            Files.createFile(goOn);
            assertTrue(install.waitFor(60, TimeUnit.SECONDS), "the script ended");
            assertEquals(NOT_CARRIED_OVER, install.exitValue(), output());
        } finally {
            install.destroyForcibly().waitFor();
        }
        assertFolderIsClosed();
        assertEquals("", read("settings.properties"));
    }

    /** An empty settings file has no secret number: nobody may be left to find that out at the till. */
    @ParameterizedTest
    @ValueSource(strings = {"settings.properties", "openings.csv", "openings.pending.csv"})
    void aFileThatCannotBeReadIsSaid(String name) throws Exception {
        Files.createDirectory(folder);
        Files.writeString(folder.resolve("settings.properties"), "secret=1\n");
        Files.writeString(folder.resolve("openings.csv"), "log\n");
        Files.writeString(folder.resolve("openings.pending.csv"), "waiting\n");
        run("icacls", folder.resolve(name).toString(), "/deny", EVERYONE + ":(RD)");

        String said = installLosing();
        assertFolderIsClosed();
        assertEquals("", read(name));
        assertTrue(said.contains(name), said);
        for (String other : List.of("settings.properties", "openings.csv", "openings.pending.csv")) {
            assertTrue(other.equals(name) || !read(other).isEmpty(), other + " was copied all the same");
        }
        Path old = putAside(programData, "CashDrawer").resolve(name);
        run("icacls", old.toString(), "/remove:d", EVERYONE);
        assertFalse(Files.readString(old).isEmpty(), "and nothing was lost");
    }

    @Test
    void theInstallingUsersSettingsThatCannotBeReadAreSaid() throws Exception {
        Path user = Files.createDirectory(root.resolve("user-0.1.0"));
        Path settings = Files.writeString(user.resolve("settings.properties"), "secret=1\n");
        run("icacls", settings.toString(), "/deny", EVERYONE + ":(RD)");
        try {
            installLosing("-AdoptFrom", user.toString());
        } finally {
            run("icacls", settings.toString(), "/remove:d", EVERYONE);
        }
        assertFolderIsClosed();
        assertEquals("", read("settings.properties"));
    }

    /** 0.2.0's empty settings are open somewhere, so 0.1.0's cannot take their place. */
    @Test
    void aCopyThatFailsIsSaid() throws Exception {
        made020();
        closed020();
        Path user = Files.createDirectory(root.resolve("user-0.1.0"));
        Files.writeString(user.resolve("settings.properties"), "secret=1\n");
        try (InputStream open = Files.newInputStream(folder.resolve("settings.properties"))) {
            assertEquals(-1, open.read());
            installLosing("-AdoptFrom", user.toString());
        }
        assertFolderIsClosed();
        assertEquals("", read("settings.properties"));
    }

    /** A lock holds nothing: one that cannot be read is no reason to alarm anybody. */
    @Test
    void aLockThatCannotBeReadIsNotSaid() throws Exception {
        Files.createDirectory(folder);
        Files.writeString(folder.resolve("settings.properties"), "secret=1\n");
        Files.writeString(folder.resolve("tray.lock"), "x");
        run("icacls", folder.resolve("tray.lock").toString(), "/deny", EVERYONE + ":(RD)");

        install();
        assertFolderIsClosed();
        assertEquals("secret=1\n", read("settings.properties"));
    }

    /** An error is one thing and a loss another: Setup tells them apart by the number alone. */
    @Test
    void aNewComputerLosesNothing() throws Exception {
        install("-AdoptFrom", root.resolve("nobody").toString());
        assertFolderIsClosed();
    }

    @Test
    void aFolderThatCannotBeRenamedIsAnErrorSetupShows() throws Exception {
        Files.createDirectory(folder);
        Path held = folder.resolve("held.txt");
        Path ready = root.resolve("ready");
        Process holder = new ProcessBuilder("powershell.exe", "-NoProfile", "-Command",
                "$f = [IO.File]::Open('" + held + "', 'Create', 'Write', 'None'); New-Item '" + ready
                        + "' | Out-Null; Start-Sleep 60").redirectErrorStream(true)
                .redirectOutput(root.resolve("holder.txt").toFile()).start();
        try {
            await(holder, ready);
            Process install = new ProcessBuilder(command(SCRIPT)).redirectErrorStream(true)
                    .redirectOutput(root.resolve("output.txt").toFile()).start();
            assertTrue(install.waitFor(60, TimeUnit.SECONDS), "the script ended");
            assertNotEquals(0, install.exitValue(), "never quietly left as it was");
            assertNotEquals(NOT_CARRIED_OVER, install.exitValue(), "that would say the folder is closed");
            assertEquals(List.of("held.txt"), names(folder));
        } finally {
            holder.destroyForcibly().waitFor();
        }
    }

    @Test
    void whatTheScriptMakesBelongsToTheAdministrators() throws Exception {
        assumeTrue(elevated(), "only an elevated process may name the administrators as an owner");
        install();
        assertOwnedByAdministrators();
    }

    @Test
    void aFolderOfAnotherUserIsPutAsideThoughClosed() throws Exception {
        assumeTrue(elevated(), "only an elevated process may give a folder to another user");
        made020();
        Files.writeString(folder.resolve("settings.properties"), "printer=XP-80C\n");
        Files.writeString(folder.resolve("openings.csv"), "log\n");
        closed020();
        run("icacls", folder.toString(), "/setowner", USERS);

        install();
        assertFolderIsClosed();
        assertOwnedByAdministrators();
        assertEquals("printer=XP-80C\n", read("settings.properties"), "0.2.0's settings go on in the new folder");
        assertEquals("log\n", read("openings.csv"));
        putAside(programData, "CashDrawer");
    }

    @Test
    void aFileOfAnotherUserIsPutAsideInAFolderThatIsKept() throws Exception {
        assumeTrue(elevated(), "only an elevated process may give a file to another user");
        made020();
        Files.writeString(folder.resolve("openings.csv"), "log\n");
        closed020();
        run("icacls", folder.resolve("openings.csv").toString(), "/setowner", USERS);

        String said = install();
        assertEquals(List.of("CashDrawer"), names(programData), () -> "the folder is kept. " + said);
        assertFolderIsClosed();
        assertOwnedByAdministrators();
        assertEquals("log\n", read("openings.csv"));
        assertEquals("log\n", Files.readString(putAside(folder, "openings.csv")));
    }

    /**
     * The folder as 0.2.0's Setup made it, before its script ran: by Windows alone, in a folder with the permissions of
     * %ProgramData%. Whoever runs the test may also clean up in that one, which its folders do not inherit.
     */
    private void made020() throws Exception {
        likeProgramData(programData);
        run("cmd", "/c", "mkdir", folder.toString());
    }

    private static void likeProgramData(Path parent) throws Exception {
        run("powershell.exe", "-NoProfile", "-Command", "$s = [Security.AccessControl.DirectorySecurity]::new(); "
                + "$s.SetSecurityDescriptorSddlForm('" + PROGRAM_DATA + "(A;;FA;;;" + me() + ")', 'Access'); "
                + "[IO.Directory]::SetAccessControl('" + parent + "', $s)");
        assertTrue(sddl(parent).startsWith("D:PAI("), "as Windows' own: " + sddl(parent));
    }

    /** What 0.2.0's Setup ran next. */
    private void closed020() throws Exception {
        run(command(SCRIPT_020));
    }

    /** A file only this user may read. */
    private Path secret() throws Exception {
        Path file = Files.writeString(root.resolve("secret.txt"), "SECRET\n");
        run("icacls", file.toString(), "/inheritance:r", "/grant:r", "*" + me() + ":F");
        return file;
    }

    /** The folder and every file of the program's are plain, and give what the script promises and nothing more. */
    private void assertFolderIsClosed() throws Exception {
        assertFalse(isLink(folder), "a folder, not a link");
        assertEquals("D:P(A;OICI;FA;;;SY)(A;OICI;FA;;;BA)(A;OICI;0x1200a9;;;BU)", sddl(folder));
        for (String name : FILES) {
            Path file = folder.resolve(name);
            assertTrue(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && !isLink(file), name);
            String users = switch (name) {
                case "settings.properties" -> "0x1200a9";
                case "openings.csv" -> "0x12019d";
                default -> "0x1301bf";
            };
            assertEquals("D:P(A;;FA;;;SY)(A;;FA;;;BA)(A;;" + users + ";;;BU)", sddl(file), name);
        }
    }

    private void assertOwnedByAdministrators() throws Exception {
        assertEquals("O:BA", security(folder, "Owner"), "the folder");
        for (String name : FILES) {
            assertEquals("O:BA", security(folder.resolve(name), "Owner"), name);
        }
    }

    private static String sddl(Path file) throws Exception {
        return security(file, "Access");
    }

    /**
     * Asked of .NET, not of Get-Acl: started from PowerShell 7, as CI's steps are, Windows PowerShell looks for that
     * command's module among PowerShell 7's and cannot load it.
     */
    private static String security(Path file, String part) throws Exception {
        String type = Files.isDirectory(file) ? "Directory" : "File";
        return run("powershell.exe", "-NoProfile", "-Command", "[IO." + type + "]::GetAccessControl('" + file + "', '"
                + part + "').GetSecurityDescriptorSddlForm('" + part + "')").strip();
    }

    private static List<AclEntry> permissions(Path file) throws IOException {
        return Files.getFileAttributeView(file, AclFileAttributeView.class).getAcl();
    }

    /** A junction is neither a symbolic link nor a plain folder to Java: it is "other". */
    private static boolean isLink(Path path) {
        try {
            BasicFileAttributes now = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return now.isOther() || now.isSymbolicLink();
        } catch (IOException e) {
            return false;
        }
    }

    private static Path putAside(Path in, String name) throws IOException {
        try (Stream<Path> inside = Files.list(in)) {
            List<Path> found = inside.filter(p -> p.getFileName().toString().startsWith(name + ".old-")).toList();
            assertEquals(1, found.size(), "one was put aside");
            return found.getFirst();
        }
    }

    private static List<String> names(Path in) throws IOException {
        try (Stream<Path> inside = Files.list(in)) {
            return inside.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    private String read(String name) throws IOException {
        return Files.readString(folder.resolve(name));
    }

    private static void junction(Path link, Path target) throws Exception {
        run("cmd", "/c", "mklink", "/J", link.toString(), target.toString());
    }

    private static String me() throws Exception {
        String line = run("whoami", "/user", "/fo", "csv", "/nh");
        return line.substring(line.indexOf("S-1-")).replace("\"", "").strip();
    }

    /** Answers what the script said. */
    private String install(String... more) throws Exception {
        return run(Stream.concat(Stream.of(command(SCRIPT)), Stream.of(more)).toArray(String[]::new));
    }

    /** As {@code install}, where something could not be carried over: the folder is closed, and Setup says so. */
    private String installLosing(String... more) throws Exception {
        return runFor(NOT_CARRIED_OVER, Stream.concat(Stream.of(command(SCRIPT)), Stream.of(more)).toArray(String[]::new));
    }

    private String[] command(Path script) {
        return new String[]{"powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                script.toAbsolutePath().toString(), "-Folder", folder.toString()};
    }

    /** Starts a copy of the script that, at this line of its C#, makes one file and waits for the other. */
    private Process waitingAt(String line, Path there, Path goOn) throws IOException {
        String script = Files.readString(SCRIPT);
        assertEquals(2, script.split(Pattern.quote(line), -1).length, "one place to wait at");
        Path waiting = Files.writeString(root.resolve("waiting.ps1"), script.replace(line,
                "if (!File.Exists(@\"" + there + "\")) File.WriteAllText(@\"" + there + "\", \"\");\r\n"
                        + "while (!File.Exists(@\"" + goOn + "\")) Thread.Sleep(20);\r\n" + line));
        return new ProcessBuilder(command(waiting)).redirectErrorStream(true)
                .redirectOutput(root.resolve("output.txt").toFile()).start();
    }

    private static void await(Process process, Path file) throws Exception {
        Instant until = Instant.now().plusSeconds(60);
        while (!Files.exists(file)) {
            assertTrue(process.isAlive() && Instant.now().isBefore(until), "the process came as far as " + file);
            Thread.sleep(20);
        }
    }

    private String output() throws IOException {
        return Files.readString(root.resolve("output.txt"), StandardCharsets.ISO_8859_1);
    }

    private static boolean elevated() throws Exception {
        // S-1-16-12288 is the high integrity level: a process an administrator elevated.
        return run("whoami", "/groups").contains("S-1-16-12288");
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
