package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerException;
import com.hamza.cashdrawer.core.DrawerKick;
import com.hamza.cashdrawer.core.DrawerStatus;
import com.hamza.cashdrawer.core.SerialConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.MissingResourceException;
import java.util.Optional;
import java.util.ResourceBundle;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppTest {

    @TempDir
    Path folder;

    @AfterEach
    void forgetTheFolder() {
        System.clearProperty(AppPaths.DIRECTORY_PROPERTY);
    }

    @Test
    void aHotkeyIsReadAsWindowsTakesIt() {
        assertEquals(Optional.of(new Hotkey(Hotkey.MOD_CONTROL, 0x7B)), Hotkey.parse("ctrl+f12"));
        assertEquals(Optional.of(new Hotkey(Hotkey.MOD_CONTROL | Hotkey.MOD_ALT, 'D')), Hotkey.parse("CTRL + ALT + D"));
        assertEquals(Optional.of(new Hotkey(0, 0x78)), Hotkey.parse("F9"));
    }

    @Test
    void aHotkeyThatCannotBeRegisteredIsNone() {
        assertEquals(Optional.empty(), Hotkey.parse(""));
        assertEquals(Optional.empty(), Hotkey.parse("CTRL"));
        assertEquals(Optional.empty(), Hotkey.parse("CTRL+A+B"));
        assertEquals(Optional.empty(), Hotkey.parse("CTRL+F25"));
        assertEquals(Optional.empty(), Hotkey.parse("F12"), "Windows keeps F12 alone for a debugger");
    }

    @Test
    void settingsComeBackAsTheyWereSaved() throws Exception {
        Settings saved = new Settings(new DrawerConfig(DrawerConfig.Type.SERIAL, "XP-80C", "192.168.1.50", 9100,
                "COM4", 19200, new DrawerKick(DrawerKick.Pin.FIVE, 200)), "ctrl+alt+d");
        Path file = folder.resolve("nested").resolve("settings.properties");
        saved.save(file);
        assertEquals(saved, Settings.load(file));
        assertEquals("CTRL+ALT+D", Settings.load(file).hotkey());
    }

    @Test
    void savingReplacesTheSettingsWholeAndLeavesNothingBeside() throws Exception {
        Path file = folder.resolve("settings.properties");
        Settings first = new Settings(new DrawerConfig(DrawerConfig.Type.PRINTER, "XP-80C", "", 0, "", 0,
                DrawerKick.standard()), "F9");
        Settings second = new Settings(new DrawerConfig(DrawerConfig.Type.NETWORK, "", "10.0.0.7", 9100, "", 0,
                DrawerKick.standard()), "CTRL+F12");
        first.save(file);
        second.save(file);
        assertEquals(second, Settings.load(file));
        try (var left = Files.list(folder)) {
            assertEquals(List.of(file), left.toList(), "no half-written file is left beside the settings");
        }
    }

    @Test
    void theWatchedPrinterComesBackAndIsTheDrawersOwnWhenUnnamed() throws Exception {
        DrawerConfig drawer = new DrawerConfig(DrawerConfig.Type.PRINTER, "XP-80C", "", 0, "", 0, DrawerKick.standard());
        Path file = folder.resolve("watch.properties");
        new Settings(drawer, "", true, "Receipts").save(file);
        assertEquals("Receipts", Settings.load(file).watchedPrinter());
        assertEquals("XP-80C", new Settings(drawer, "", true, "").watchedPrinter());
        assertEquals("", new Settings(drawer, "", false, "Receipts").watchedPrinter());
        assertEquals(false, Settings.defaults().watch());
    }

    @Test
    void aComputerNobodySetUpHasTheDefaults() throws Exception {
        assertEquals(Settings.defaults(), Settings.load(folder.resolve("none.properties")));
        Path damaged = folder.resolve("damaged.properties");
        Files.writeString(damaged, "connection=telepathy\nport=abc\npulse=\n");
        Settings read = Settings.load(damaged);
        assertEquals(DrawerConfig.Type.PRINTER, read.drawer().type());
        assertEquals(9100, read.drawer().port());
        assertEquals(DrawerKick.DEFAULT_PULSE_MILLIS, read.drawer().kick().pulseMillis());
    }

    @Test
    void theOpenCommandOpensTheSavedDrawerAndWritesItsLine() throws Exception {
        System.setProperty(AppPaths.DIRECTORY_PROPERTY, folder.toString());
        try (ServerSocket printer = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<byte[]> received = CompletableFuture.supplyAsync(() -> {
                try (Socket socket = printer.accept(); InputStream in = socket.getInputStream()) {
                    return in.readAllBytes();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            new Settings(new DrawerConfig(DrawerConfig.Type.NETWORK, "", "127.0.0.1", printer.getLocalPort(), "", 0,
                    DrawerKick.standard()), "").save(AppPaths.settingsFile());

            int code = Main.run(new String[]{"open", "sale, no receipt"}, new DrawerService(new OpenLog(AppPaths.logFile())),
                    quiet(), quiet());

            assertEquals(Main.OK, code);
            assertArrayEquals(DrawerKick.standard().command(), received.get(5, TimeUnit.SECONDS));
        }
        List<String> lines = Files.readAllLines(AppPaths.logFile(), StandardCharsets.UTF_8);
        assertEquals(2, lines.size());
        assertTrue(lines.get(1).contains(",command,") && lines.get(1).endsWith(",OPENED,\"sale, no receipt\""), lines.get(1));
    }

    @Test
    void theTextAfterOpenNeverSaysHowTheDrawerWasOpened() throws Exception {
        System.setProperty(AppPaths.DIRECTORY_PROPERTY, folder.toString());
        List<String> texts = List.of("print", "http", "hotkey", "tray", "test", "drawer", "INV\u202E-1\t2", "x".repeat(500));
        OpenLog log = new OpenLog(AppPaths.logFile());
        try (ServerSocket printer = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                while (true) {
                    try (Socket socket = printer.accept(); InputStream in = socket.getInputStream()) {
                        in.readAllBytes();
                    } catch (Exception closed) {
                        return;
                    }
                }
            });
            new Settings(new DrawerConfig(DrawerConfig.Type.NETWORK, "", "127.0.0.1", printer.getLocalPort(), "", 0,
                    DrawerKick.standard()), "").save(AppPaths.settingsFile());
            for (String text : texts) {
                assertEquals(Main.OK, Main.run(new String[]{"open", text}, new DrawerService(log), quiet(), quiet()));
            }
            assertEquals(Main.OK, Main.run(new String[]{"open"}, new DrawerService(log), quiet(), quiet()));
        }
        List<OpenLog.Entry> entries = log.entries();
        assertTrue(entries.stream().allMatch(entry -> entry.reason().equals(DrawerService.REASON_COMMAND)), entries.toString());
        assertEquals(List.of("print", "http", "hotkey", "tray", "test", "drawer", "INV -1 2",
                "x".repeat(DrawerService.LONGEST_REFERENCE), ""), entries.stream().map(OpenLog.Entry::detail).toList());

        OpenReport report = OpenReport.of(entries, entries.getFirst().time().toLocalDate());
        assertEquals(entries.size(), report.command(), report.text());
        assertEquals(report.command(), report.opened(), "none passes for a print, a web program's or one by hand");
        assertEquals(1, report.unnumbered());
    }

    @Test
    void aDrawerThatDoesNotOpenFailsTheCommandAndIsLogged() throws Exception {
        System.setProperty(AppPaths.DIRECTORY_PROPERTY, folder.toString());
        ByteArrayOutputStream said = new ByteArrayOutputStream();

        int code = Main.run(new String[]{"open"}, new DrawerService(new OpenLog(AppPaths.logFile())), quiet(),
                new PrintStream(said, true, StandardCharsets.UTF_8));

        assertEquals(Main.FAILED, code);
        assertTrue(said.toString(StandardCharsets.UTF_8).contains("NO_PRINTER"), said.toString(StandardCharsets.UTF_8));
        assertTrue(Files.readString(AppPaths.logFile()).contains(",FAILED,"));
    }

    @Test
    void aCommandWhoseOpeningNoFileTakesSaysSo() throws Exception {
        System.setProperty(AppPaths.DIRECTORY_PROPERTY, folder.toString());
        // Folders where the two files should be: no system lets a line be appended to either.
        Files.createDirectories(AppPaths.logFile());
        Files.createDirectories(new OpenLog(AppPaths.logFile()).pendingFile());
        ByteArrayOutputStream said = new ByteArrayOutputStream();

        int code = Main.run(new String[]{"open"}, new DrawerService(new OpenLog(AppPaths.logFile())), quiet(),
                new PrintStream(said, true, StandardCharsets.UTF_8));

        assertEquals(Main.FAILED, code, "still what the drawer did");
        assertTrue(said.toString(StandardCharsets.UTF_8).contains("in no log"), said.toString(StandardCharsets.UTF_8));
    }

    @Test
    void theSettingsFileReachesTheAdministratorsRunWhole() {
        assertEquals("apply-settings", AsAdministrator.quoted("apply-settings"));
        assertEquals("\"C:\\Users\\Cashier One\\AppData\\Local\\Temp\\s.properties\"",
                AsAdministrator.quoted("C:\\Users\\Cashier One\\AppData\\Local\\Temp\\s.properties"));
        assertEquals("\"ends in a folder\\\\\"", AsAdministrator.quoted("ends in a folder\\"));
        assertEquals("\"say \\\"hi\\\"\"", AsAdministrator.quoted("say \"hi\""));
        assertEquals("\"\"", AsAdministrator.quoted(""));
    }

    @Test
    void theAdministratorsRunPutsTheSettingsInPlace() throws Exception {
        System.setProperty(AppPaths.DIRECTORY_PROPERTY, folder.resolve("data").toString());
        Settings chosen = new Settings(new DrawerConfig(DrawerConfig.Type.NETWORK, "", "10.0.0.9", 9100, "", 0,
                DrawerKick.standard()), "F9");
        Path written = folder.resolve("from-the-window.properties");
        chosen.save(written);
        assertEquals(Main.OK, Main.run(new String[]{"apply-settings", written.toString()},
                new DrawerService(new OpenLog(folder.resolve("l.csv"))), quiet(), quiet()));
        assertEquals(chosen, Settings.load(AppPaths.settingsFile()));
        assertEquals(Main.USAGE, Main.run(new String[]{"apply-settings"},
                new DrawerService(new OpenLog(folder.resolve("l.csv"))), quiet(), quiet()));

        // Read as no settings, a file that is not there, or is empty, would put the defaults in place of these.
        Path empty = Files.createFile(folder.resolve("empty.properties"));
        for (Path none : List.of(folder.resolve("not-there.properties"), empty)) {
            assertEquals(Main.FAILED, Main.run(new String[]{"apply-settings", none.toString()},
                    new DrawerService(new OpenLog(folder.resolve("l.csv"))), quiet(), quiet()), none.toString());
            assertEquals(chosen, Settings.load(AppPaths.settingsFile()));
        }
    }

    @Test
    void settingsThatCannotBeReadAreAnErrorAndNotTheDefaults() throws Exception {
        // A printer's share written by hand: a backslash and a u, and no four hex digits after them.
        Path escape = Files.writeString(folder.resolve("escape.properties"), "printer=\\\\server\\users\n");
        assertThrows(IOException.class, () -> Settings.load(escape));

        // As an editor saves it in Arabic Windows' code page.
        Path ansi = folder.resolve("ansi.properties");
        Files.write(ansi, "printer=طابعة\n".getBytes(Charset.forName("windows-1256")));
        IOException notUtf8 = assertThrows(IOException.class, () -> Settings.load(ansi));
        assertTrue(notUtf8.getMessage().contains("UTF-8"), notUtf8.getMessage());
    }

    @Test
    void theCommandsSayWhenTheSettingsCannotBeRead() throws Exception {
        System.setProperty(AppPaths.DIRECTORY_PROPERTY, folder.toString());
        Files.writeString(AppPaths.settingsFile(), "printer=\\\\server\\users\n");
        for (String command : List.of("open", "watch")) {
            ByteArrayOutputStream said = new ByteArrayOutputStream();
            assertEquals(Main.FAILED, Main.run(new String[]{command}, new DrawerService(new OpenLog(AppPaths.logFile())),
                    quiet(), new PrintStream(said, true, StandardCharsets.UTF_8)), command);
            assertTrue(said.toString(StandardCharsets.UTF_8).contains("could not be read"),
                    command + ": " + said.toString(StandardCharsets.UTF_8));
        }
    }

    @Test
    void anUnknownCommandIsNotRun() {
        assertEquals(Main.USAGE, Main.run(new String[]{"explode"}, new DrawerService(new OpenLog(folder.resolve("l.csv"))),
                quiet(), quiet()));
    }

    @Test
    void aLogCellIsNeverAFormulaNorASecondColumn() {
        assertEquals("'=cmd()", OpenLog.cell("=cmd()"));
        assertEquals("\"a,b\"", OpenLog.cell("a,b"));
        assertEquals("one two", OpenLog.cell("one\ntwo"));
    }

    @Test
    void theTwoLanguagesSayTheSameThings() {
        ResourceBundle arabic = Messages.bundle(true);
        ResourceBundle english = Messages.bundle(false);
        assertEquals(new java.util.TreeSet<>(arabic.keySet()), new java.util.TreeSet<>(english.keySet()));
        java.util.regex.Pattern value = java.util.regex.Pattern.compile("%.");
        for (String key : arabic.keySet()) {
            // A word missing from the English file would be answered by the Arabic one, its parent.
            assertEquals(value.matcher(arabic.getString(key)).results().map(r -> r.group()).toList(),
                    value.matcher(english.getString(key)).results().map(r -> r.group()).toList(), key);
            assertTrue(key.equals("settings.language.ARABIC") || english.getString(key).chars()
                    .noneMatch(c -> Character.UnicodeBlock.of(c) == Character.UnicodeBlock.ARABIC), key);
        }
    }

    @Test
    void theWindowsSpeakTheLanguageTheyAreToldWhateverWindowsSpeaks() {
        java.util.Locale windows = java.util.Locale.getDefault();
        try {
            for (java.util.Locale locale : List.of(java.util.Locale.US, java.util.Locale.forLanguageTag("ar-EG"))) {
                java.util.Locale.setDefault(locale);
                Messages.use(Language.ENGLISH);
                assertEquals("Cash Drawer", Messages.text("app.name"));
                assertEquals(javafx.geometry.NodeOrientation.LEFT_TO_RIGHT, Messages.orientation());
                Messages.use(Language.ARABIC);
                assertEquals("درج الكاشير", Messages.text("app.name"));
                assertEquals(javafx.geometry.NodeOrientation.RIGHT_TO_LEFT, Messages.orientation());
            }
        } finally {
            java.util.Locale.setDefault(windows);
            Messages.use(Language.ARABIC);
        }
    }

    @Test
    void everyRefusalHasItsArabicSentence() {
        ResourceBundle bundle = Messages.bundle(true);
        for (DrawerException.Reason reason : DrawerException.Reason.values()) {
            assertDoesNotThrow(() -> bundle.getString("error." + reason.name()), reason.name());
            assertTrue(!Messages.of(new DrawerException(reason, "X")).startsWith("error."), reason.name());
        }
        for (DrawerConfig.Type type : DrawerConfig.Type.values()) {
            assertDoesNotThrow(() -> bundle.getString("settings.connection." + type.name()));
        }
        for (DrawerKick.Pin pin : DrawerKick.Pin.values()) {
            assertDoesNotThrow(() -> bundle.getString("settings.pin." + pin.name()));
        }
        for (DrawerKick.Language language : DrawerKick.Language.values()) {
            assertDoesNotThrow(() -> bundle.getString("settings.command." + language.name()));
        }
        for (SerialConnection.Opening opening : SerialConnection.Opening.values()) {
            assertDoesNotThrow(() -> bundle.getString("settings.serial.opening." + opening.name()));
        }
        for (DrawerStatus.Line line : DrawerStatus.Line.values()) {
            assertDoesNotThrow(() -> bundle.getString("settings.sense.open." + line.name()));
        }
        for (Language language : Language.values()) {
            assertDoesNotThrow(() -> bundle.getString("settings.language." + language.name()));
        }
    }

    @Test
    void everyWordTheProgramAsksForIsInTheBundle() throws Exception {
        // Messages.text answers a missing key with the key itself, so a typo shows on screen instead of failing.
        ResourceBundle bundle = Messages.bundle(true);
        // Every literal shaped like a key; a prefix that a name is added to ends with a dot and is left out. AppPaths
        // names files - settings.properties, tray.lock - not words.
        java.util.regex.Pattern asked = java.util.regex.Pattern.compile("\"((?:app|tray|settings|pin|dialog|cashiers|report|page)\\.[A-Za-z.]*[A-Za-z])\"");
        try (var sources = Files.walk(Path.of("src/main/java"))) {
            for (Path source : sources.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> !p.endsWith("AppPaths.java")).toList()) {
                var found = asked.matcher(Files.readString(source));
                while (found.find()) {
                    String key = found.group(1);
                    assertDoesNotThrow(() -> bundle.getString(key), source.getFileName() + ": " + key);
                }
            }
        }
    }

    private static PrintStream quiet() {
        return new PrintStream(new ByteArrayOutputStream());
    }
}
