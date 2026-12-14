package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerException;
import com.hamza.cashdrawer.core.DrawerKick;
import com.hamza.cashdrawer.core.DrawerStatus;
import com.hamza.cashdrawer.core.SerialConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the owner is told: which documents open the drawer, for what, by whom, how often, and whether it was closed. */
class OversightTest {

    private static final DrawerConfig NOWHERE = DrawerConfig.unset();

    @TempDir
    Path folder;

    @AfterEach
    void forgetTheFolder() {
        System.clearProperty(AppPaths.DIRECTORY_PROPERTY);
    }

    // ---- which documents open the drawer ----

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "''                  | anything          | true",
            "' ; ;'              | anything          | true",
            "Receipt*            | Receipt 1024      | true",
            "Receipt*            | receipt 1024      | true",
            "Receipt*            | My Receipt        | false",
            "Receipt*; فاتورة*   | فاتورة 77         | true",
            "Receipt*؛فاتورة*    | فاتورة 77         | true",
            "Receipt*; فاتورة*   | تقرير الجرد       | false",
            "INV-????            | INV-1024          | true",
            "INV-????            | INV-10245         | false",
            "a.c                 | abc               | false",
            "(x)[1]*             | (x)[1] page       | true",
            "\\E*                | \\Equ             | true",
            "Receipt*            | ''                | false",
            "*                   | ''                | true"})
    void aDocumentOpensTheDrawerOnlyWhenAPatternNamesIt(String patterns, String document, boolean opens) {
        assertEquals(opens, new DocumentFilter(patterns).accepts(document));
    }

    @Test
    void aPatternOfManyStarsDoesNotHangThePrintWatch() {
        long start = System.nanoTime();
        assertFalse(new DocumentFilter("*".repeat(40) + "x").accepts("a".repeat(300)));
        assertTrue(System.nanoTime() - start < 2_000_000_000L);
        assertTrue(new DocumentFilter(null).accepts(null));
    }

    // ---- what the log says ----

    @Test
    void anOpeningCarriesWhatItWasForAndWho() throws Exception {
        OpenLog log = log();
        DrawerService service = new DrawerService(log);
        assertThrows(DrawerException.class, () -> service.open(NOWHERE, DrawerService.REASON_PRINT, "Invoice, 12", "منى"));
        OpenLog.Entry entry = log.entries().getFirst();
        assertEquals(DrawerService.REASON_PRINT, entry.reason());
        assertEquals("منى", entry.user());
        assertEquals(OpenLog.FAILED, entry.result());
        assertTrue(entry.detail().startsWith("Invoice, 12 - NO_PRINTER"), entry.detail());

        assertThrows(DrawerException.class, () -> service.open(NOWHERE, DrawerService.REASON_TRAY));
        assertEquals(System.getProperty("user.name"), log.entries().get(1).user(), "nobody's number: the Windows user");
    }

    @Test
    void whatAProgramSendsIsCleanedAndCutBeforeItIsWritten() throws Exception {
        OpenLog log = log();
        assertThrows(DrawerException.class, () -> new DrawerService(log).open(NOWHERE, DrawerService.REASON_HTTP,
                "INV\u202E-1\n" + "x".repeat(500), ""));
        String detail = log.entries().getFirst().detail();
        assertTrue(detail.startsWith("INV -1 xxx"), detail);
        assertEquals(DrawerService.LONGEST_REFERENCE, detail.indexOf(" - NO_PRINTER"), detail);
    }

    @Test
    void textFromOutsideStaysOneCellOfOneLine() throws Exception {
        assertEquals("INV 1 2", OpenLog.plain(" INV\r\n1\t2 ", 80));
        assertEquals("evil exe", OpenLog.plain("evil‮exe", 80), "nothing that turns the text around");
        assertEquals("a b", OpenLog.plain("a \u0085b", 80));
        assertEquals(80, OpenLog.plain("x".repeat(5000), 80).length());
        assertEquals("😀😀", OpenLog.plain("😀😀😀", 2), "a character is not cut in half");
        assertEquals("", OpenLog.plain(null, 80));

        OpenLog log = log();
        log.record("http", "", OpenLog.OPENED, OpenLog.plain("a\n2026-01-01T00:00:00,tray,x,OPENED,", 80));
        assertEquals(1, log.entries().size(), "no second line was written by what was sent");
    }

    @Test
    void whatIsWrittenIsReadBack() throws Exception {
        OpenLog log = log();
        log.record("tray", "منى \"م\"", OpenLog.OPENED, "a, \"b\", c");
        OpenLog.Entry entry = log.entries().getFirst();
        assertEquals("منى \"م\"", entry.user());
        assertEquals("a, \"b\", c", entry.detail());
        assertEquals(List.of("a", "", "b,c", "\""), OpenLog.cells("a,,\"b,c\",\"\"\"\""));
    }

    @Test
    void aDamagedLogIsReadAsFarAsItIsOne() throws Exception {
        Path file = folder.resolve("openings.csv");
        Files.write(file, concat("﻿time,reason,user,result,detail\r\nnonsense\r\nyesterday,tray,x,OPENED,\r\n\r\n"
                        .getBytes(StandardCharsets.UTF_8), new byte[]{(byte) 0xFF, '\n'},
                "2026-11-30T10:00:00,tray,x,OPENED,\r\n".getBytes(StandardCharsets.UTF_8)));
        Files.writeString(folder.resolve("openings.pending.csv"), "2026-11-30T10:00:05,hotkey,x,OPENED,\n");
        List<OpenLog.Entry> entries = new OpenLog(file).entries();
        assertEquals(List.of("tray", "hotkey"), entries.stream().map(OpenLog.Entry::reason).toList(), "the waiting line too");
        assertEquals(List.of(), new OpenLog(folder.resolve("none.csv")).entries());
    }

    // ---- the day's report ----

    @Test
    void aDayIsCountedByWhatOpenedTheDrawer() throws Exception {
        Path file = folder.resolve("openings.csv");
        Files.writeString(file, """
                time,reason,user,result,detail
                2026-11-29T23:59:59,tray,till,OPENED,
                2026-11-30T00:00:00,print,till,OPENED,Receipt 1
                2026-11-30T09:00:00,http,till,OPENED,INV-7
                2026-11-30T09:01:00,INV-1234,till,OPENED,
                2026-11-30T09:02:00,command,till,OPENED,
                2026-11-30T09:03:00,hotkey,منى,OPENED,
                2026-11-30T09:04:00,tray,منى,OPENED,
                2026-11-30T09:05:00,test,till,OPENED,
                2026-11-30T09:06:00,hotkey,till,FAILED,WRONG_PIN
                2026-11-30T09:07:00,settings,till,FAILED,WRONG_PIN
                2026-11-30T09:08:00,print,till,FAILED,Receipt 2 - PRINTER_NOT_READY
                2026-11-30T09:09:00,drawer,till,LEFT_OPEN,after 60 s
                2026-11-30T09:10:00,drawer,till,CLOSED,after 95 s
                2026-12-01T00:00:00,tray,till,OPENED,
                """);
        OpenReport report = OpenReport.of(new OpenLog(file).entries(), LocalDate.of(2026, 11, 30));
        assertEquals(new OpenReport(LocalDate.of(2026, 11, 30), 1, 1, 2, 1, 1, 1, 1, 1, 2, 1, Map.of("منى", 2, "till", 1)), report);
        assertEquals(7, report.opened());
        assertEquals(3, report.withoutSale());
    }

    @Test
    void anOpeningByAnotherProgramThatNamesNoInvoiceIsCountedApartAndIsNotWithoutASale() throws Exception {
        Path file = folder.resolve("openings.csv");
        Files.writeString(file, """
                time,reason,user,result,detail
                2026-11-30T09:00:00,http,till,OPENED,INV-7
                2026-11-30T09:01:00,http,till,OPENED,
                2026-11-30T09:02:00,command,till,OPENED,INV-8
                2026-11-30T09:03:00,command,till,OPENED,
                2026-11-30T09:04:00,INV-9,till,OPENED,
                2026-11-30T09:05:00,print,till,OPENED,
                2026-11-30T09:06:00,command,till,FAILED,NO_PRINTER
                2026-11-30T09:07:00,,till,OPENED,
                2026-11-30T09:08:00,http,till,OPENED,\u200F
                2026-11-30T09:09:00,command,till,OPENED,-
                """);
        OpenReport report = OpenReport.of(new OpenLog(file).entries(), LocalDate.of(2026, 11, 30));
        assertEquals(5, report.unnumbered(), "not the print, not a failure, and not the invoice an older version wrote "
                + "as a reason; but its empty one, and a mark or a dash alone, are no number");
        assertEquals(0, report.withoutSale(), "a program that gives no number does not use up the owner's limit");
        assertEquals(9, report.opened());
        assertTrue(report.text().contains("with no invoice number: 5"), report.text());
    }

    @Test
    void theReportCommandCountsTheDayItIsGiven() throws Exception {
        Path file = folder.resolve("openings.csv");
        Files.writeString(file, "time,reason,user,result,detail\n2026-11-30T09:04:00,tray,mona,OPENED,\n");
        DrawerService service = new DrawerService(new OpenLog(file));
        String said = run(service, Main.OK, "report", "2026-11-30");
        assertTrue(said.contains("Openings on 2026-11-30: 1") && said.contains("by mona: 1"), said);
        assertTrue(run(service, Main.OK, "report").contains("Openings on " + LocalDate.now() + ": 0"));
        assertTrue(run(service, Main.USAGE, "report", "30/11/2026").contains("Not a day"));
    }

    // ---- the cashiers ----

    @Test
    void aNumberIsItsCashiersAndTheOwnersIsNobodysName() {
        Settings settings = with(List.of(new Cashier("منى", Pin.encode("1111".toCharArray())),
                new Cashier("Ali", Pin.encode("2222".toCharArray()))), Pin.encode("9999".toCharArray()));
        assertEquals(Optional.of("منى"), settings.whose("1111".toCharArray()));
        assertEquals(Optional.of("Ali"), settings.whose("2222".toCharArray()));
        assertEquals(Optional.of(""), settings.whose("9999".toCharArray()));
        assertEquals(Optional.empty(), settings.whose("3333".toCharArray()));
        assertEquals(Optional.empty(), settings.whose(new char[0]));
        assertTrue(settings.asksToOpen());
        assertTrue(with(settings.cashiers(), "").asksToOpen(), "cashiers alone are asked too");
        assertFalse(with(settings.cashiers(), "").hasPin(), "and guard no settings: those are the owner's");
        assertEquals(Optional.empty(), with(List.of(), "").whose(new char[0]), "no number set is not an empty number");
    }

    @Test
    void cashiersComeBackAsTheyWereSavedAndHalfOfOneIsNone() throws Exception {
        Path file = folder.resolve("settings.properties");
        List<Cashier> cashiers = List.of(new Cashier("منى", Pin.encode("1111".toCharArray())),
                new Cashier("Ali", Pin.encode("2222".toCharArray())));
        with(cashiers, "").save(file);
        assertEquals(cashiers, Settings.load(file).cashiers());
        assertFalse(Files.readString(file).contains("1111"));

        Files.writeString(file, "cashier.1.name=nobody\ncashier.2.secret=x\ncashier.3.name=Ali\ncashier.3.secret=y\n");
        assertEquals(List.of(new Cashier("Ali", "y")), Settings.load(file).cashiers());
        List<Cashier> crowd = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            crowd.add(new Cashier("c" + i, "s"));
        }
        assertEquals(Cashier.MOST, with(crowd, "").cashiers().size());
    }

    @Test
    void aRemovedCashierIsNotLeftInTheFile() throws Exception {
        Path file = folder.resolve("settings.properties");
        with(List.of(new Cashier("A", "s1"), new Cashier("B", "s2")), "").save(file);
        with(List.of(new Cashier("B", "s2")), "").save(file);
        assertEquals(List.of(new Cashier("B", "s2")), Settings.load(file).cashiers());
    }

    @Test
    void aCashierIsAddedOnlyWithANameAndANumberOfTheirOwn() {
        List<Cashier> there = List.of(new Cashier("منى", Pin.encode("1111".toCharArray())));
        String owners = Pin.encode("9999".toCharArray());
        assertNull(refusal("Ali", "2222", "2222", there, owners));
        assertEquals("cashiers.unnamed", refusal(" \t", "2222", "2222", there, owners));
        assertEquals("cashiers.named", refusal(" منى ", "2222", "2222", there, owners));
        assertEquals("settings.secret.differ", refusal("Ali", "2222", "2223", there, owners));
        assertEquals("settings.secret.short", refusal("Ali", "222", "222", there, owners));
        assertEquals("cashiers.taken", refusal("Ali", "1111", "1111", there, owners));
        assertEquals("cashiers.taken", refusal("Ali", "9999", "9999", there, owners));
    }

    @Test
    void theOwnersNumberStaysWhileACashierHasOne() {
        List<Cashier> there = List.of(new Cashier("منى", Pin.encode("1111".toCharArray())));
        assertEquals("settings.secret.needed", pinRefusal("", "", there));
        assertNull(pinRefusal("", "", List.of()), "with no cashier it can be removed");
        assertNull(pinRefusal("9999", "9999", there));
        assertEquals("settings.secret.differ", pinRefusal("9999", "", there));
        assertEquals("settings.secret.differ", pinRefusal("", "9999", List.of()));
        assertEquals("cashiers.taken", pinRefusal("1111", "1111", there));
        assertEquals("settings.secret.short", pinRefusal("999", "999", there));

        String owners = Pin.encode("9999".toCharArray());
        assertTrue(with(there, "").cashiersWithoutOwner(), "settings written by hand are not saved as they are");
        assertFalse(with(there, owners).cashiersWithoutOwner());
        assertFalse(with(List.of(), "").cashiersWithoutOwner());
        assertFalse(with(List.of(), owners).cashiersWithoutOwner());
    }

    // ---- the settings' other new fields ----

    @Test
    void theNewSettingsComeBackAsTheyWereSaved() throws Exception {
        Settings saved = new Settings(new DrawerConfig(DrawerConfig.Type.SERIAL, "XP-80C", "10.0.0.7", 9100, "COM4", 19200,
                new DrawerKick(DrawerKick.Pin.FIVE, 120, DrawerKick.Language.CUSTOM, "1b 07"), SerialConnection.Opening.RTS),
                "F9", true, "XP-80C", "secret", new Settings.Web(true, 18000, "abc"), "Receipt*; فاتورة*",
                List.of(new Cashier("منى", "s")), 5, new Settings.Sense(true, DrawerStatus.Line.HIGH, 0), Language.ENGLISH);
        Path file = folder.resolve("settings.properties");
        saved.save(file);
        assertEquals(saved, Settings.load(file));
    }

    @Test
    void settingsOfAnEarlierVersionGoOnAsTheyWere() throws Exception {
        Path file = folder.resolve("settings.properties");
        Files.writeString(file, "connection=SERIAL\nserialPort=COM3\nbaud=9600\npin=TWO\npulse=50\nhotkey=F9\nwatch=true\nsecret=x\n");
        Settings read = Settings.load(file);
        assertEquals(DrawerKick.standard(), read.drawer().kick());
        assertEquals(SerialConnection.Opening.DATA, read.drawer().serialOpening());
        assertTrue(new DocumentFilter(read.watchDocuments()).accepts("any"));
        assertEquals(List.of(), read.cashiers());
        assertEquals(0, read.noSaleLimit());
        assertFalse(read.sense().asks());
        assertEquals(Settings.Sense.DEFAULT_ALERT_SECONDS, read.sense().alertSeconds());
        assertEquals(Language.ARABIC, read.language(), "an update does not change the windows' language");
    }

    @Test
    void theInstallersEmptySettingsAreANewComputers() throws Exception {
        assertEquals(Settings.defaults(), Settings.load(Files.createFile(folder.resolve("settings.properties"))));
        assertEquals(Language.AUTO, Settings.defaults().language());
        assertTrue(Language.AUTO.arabic(java.util.Locale.forLanguageTag("ar-EG")));
        assertFalse(Language.AUTO.arabic(java.util.Locale.US));
        assertTrue(Language.ARABIC.arabic(java.util.Locale.US));
        assertFalse(Language.ENGLISH.arabic(java.util.Locale.forLanguageTag("ar")));
    }

    // ---- whether the drawer was closed ----

    /** A printer that gives these answers in turn - null: it does not say - and a clock each wait moves. */
    private static final class Printer {
        final Deque<Optional<DrawerStatus.Line>> answers = new ArrayDeque<>();
        final List<String> events = new ArrayList<>();
        DrawerException.Reason failure = DrawerException.Reason.NO_STATUS;
        long nanos;
        int asked;
        boolean stopped;

        Printer(DrawerStatus.Line... lines) {
            Arrays.stream(lines).map(Optional::ofNullable).forEach(answers::add);
        }

        Printer follow(int alertSeconds) throws Exception {
            DrawerSense.follow(() -> {
                asked++;
                Optional<DrawerStatus.Line> answer = answers.size() > 1 ? answers.poll() : answers.peek();
                return answer.orElseThrow(() -> new DrawerException(failure, "P"));
            }, DrawerStatus.Line.LOW, alertSeconds, () -> nanos, millis -> nanos += millis * 1_000_000L, () -> stopped,
                    new DrawerSense.Events() {
                        @Override
                        public void closed(long seconds) {
                            events.add("closed " + seconds);
                        }

                        @Override
                        public void leftOpen(long seconds) {
                            events.add("left open " + seconds);
                        }

                        @Override
                        public void noStatus() {
                            events.add("no status");
                        }
                    });
            return this;
        }
    }

    private static final DrawerStatus.Line OPEN = DrawerStatus.Line.LOW;
    private static final DrawerStatus.Line SHUT = DrawerStatus.Line.HIGH;

    @Test
    void theDrawerIsFollowedUntilItIsClosed() throws Exception {
        assertEquals(List.of("closed 3"), new Printer(OPEN, OPEN, OPEN, SHUT).follow(60).events);
        assertEquals(List.of("closed 3"), new Printer(SHUT, OPEN, OPEN, SHUT).follow(60).events, "slow to spring open");
    }

    @Test
    void aDrawerLeftOpenIsSaidOnceAndItsClosingToo() throws Exception {
        assertEquals(List.of("left open 2", "closed 5"), new Printer(OPEN, OPEN, OPEN, OPEN, OPEN, SHUT).follow(2).events);
        assertEquals(List.of("closed 5"), new Printer(OPEN, OPEN, OPEN, OPEN, OPEN, SHUT).follow(0).events, "no warning asked for");
    }

    @Test
    void aPrinterThatSaysNothingIsAskedOnceOnly() throws Exception {
        Printer trigger = new Printer((DrawerStatus.Line) null).follow(60);
        assertEquals(List.of("no status"), trigger.events);
        assertEquals(1, trigger.asked, "on a trigger every question opens the drawer again");
    }

    @Test
    void aBusyPrinterIsAskedAgainAndOneThatIsGoneIsGivenUp() throws Exception {
        assertEquals(List.of("closed 4"), new Printer(OPEN, null, null, OPEN, SHUT).follow(60).events);
        Printer gone = new Printer(OPEN, null).follow(0);
        assertEquals(List.of(), gone.events);
        assertEquals(31, gone.asked);
        Printer unreachable = new Printer((DrawerStatus.Line) null);
        unreachable.failure = DrawerException.Reason.NETWORK_FAILED;
        assertEquals(List.of(), unreachable.follow(60).events, "busy with a receipt is no printer that cannot answer");
    }

    @Test
    void aDrawerThatNeverShowsAsOpenAndOneLeftForTheNightAreNotAskedForEver() throws Exception {
        assertEquals(4, new Printer(SHUT).follow(60).asked);
        Printer night = new Printer(OPEN).follow(60);
        assertEquals(List.of("left open 60"), night.events);
        assertTrue(night.asked < 15_000, "asked " + night.asked);
        Printer older = new Printer(OPEN);
        older.stopped = true;
        assertEquals(0, older.follow(60).asked, "a newer opening took its place");
    }

    /** The follower's thread, a step at a time, and a printer on it that says nothing. */
    private static final class Trigger {
        final Deque<Runnable> waiting = new ArrayDeque<>();
        final DrawerFollower follower = new DrawerFollower(waiting::add, () -> 0, millis -> { });
        final List<String> events = new ArrayList<>();
        Runnable whileAsked = () -> { };
        int asked;

        void open() {
            open(new DrawerConfig(DrawerConfig.Type.NETWORK, "", "till", 9100, "", 0, DrawerKick.standard()));
        }

        void open(DrawerConfig config) {
            follower.opened(config, new Settings.Sense(true, OPEN, 60), () -> {
                asked++;
                whileAsked.run();
                throw new DrawerException(DrawerException.Reason.NO_STATUS, "P");
            }, new DrawerSense.Events() {
                @Override
                public void closed(long seconds) {
                    events.add("closed");
                }

                @Override
                public void leftOpen(long seconds) {
                    events.add("left open");
                }

                @Override
                public void noStatus() {
                    events.add("no status");
                }
            });
        }

        Trigger run() {
            while (!waiting.isEmpty()) {
                waiting.poll().run();
            }
            return this;
        }
    }

    @Test
    void anOpeningThatWaitedWhileTheTriggerWasFoundSilentAsksItNothing() {
        Trigger trigger = new Trigger();
        trigger.whileAsked = () -> {
            trigger.whileAsked = () -> { };
            trigger.open();
        };
        trigger.open();
        trigger.run();
        assertEquals(1, trigger.asked, "a second question would open the drawer the cashier has closed");
        assertEquals(List.of("no status"), trigger.events, "said once");
        trigger.open();
        assertTrue(trigger.waiting.isEmpty(), "nor is it followed after the next opening");
    }

    @Test
    void aSilentDrawerIsAskedAgainOnceTheSettingsChangeAndAnotherDrawerAtOnce() {
        Trigger trigger = new Trigger();
        trigger.open();
        assertEquals(1, trigger.run().asked);
        trigger.follower.settingsChanged();
        trigger.open();
        assertEquals(2, trigger.run().asked);
        trigger.open(new DrawerConfig(DrawerConfig.Type.NETWORK, "", "other", 9100, "", 0, DrawerKick.standard()));
        assertEquals(3, trigger.run().asked);
        trigger.follower.settingsChanged();
        trigger.open();
        trigger.follower.settingsChanged();
        assertEquals(3, trigger.run().asked, "what waited when the settings changed is let go");
    }

    // ---- the support report ----

    @Test
    void theSupportReportSaysWhatIsSetAndNothingSecret() throws Exception {
        System.setProperty(AppPaths.DIRECTORY_PROPERTY, folder.toString());
        String secret = Pin.encode("9999".toCharArray());
        String cashiers = Pin.encode("1111".toCharArray());
        new Settings(new DrawerConfig(DrawerConfig.Type.NETWORK, "no such printer 7f3a", "127.0.0.1", 9100, "", 0,
                DrawerKick.standard()), "F9", true, "", secret, new Settings.Web(true, 1, "t0ken-of-the-shop"), "Receipt*",
                List.of(new Cashier("منى", cashiers)), 5, Settings.Sense.off(), Language.ARABIC).save(AppPaths.settingsFile());
        OpenLog log = new OpenLog(AppPaths.logFile());
        for (int i = 1; i <= 12; i++) {
            log.record("tray", "", OpenLog.OPENED, "number " + i + ".");
        }
        String report = Diagnosis.report();
        for (String expected : List.of("Connection: NETWORK", "127.0.0.1:9100", "documents: Receipt*", "Secret number: set",
                "Cashiers: 1", "token set", "Windows has no such printer", "Tray program: not running",
                "does not answer on port 1", "number 12.", "number 3.")) {
            assertTrue(report.contains(expected), expected + " in " + report);
        }
        for (String hidden : List.of(secret, cashiers, secret.split(":")[1], "t0ken-of-the-shop", "number 2.")) {
            assertFalse(report.contains(hidden), hidden);
        }
        assertFalse(Files.exists(AppPaths.lockFile()), "a report makes nothing");
    }

    @Test
    void theSupportReportIsWrittenToAFileThatIsNotThereYet() throws Exception {
        System.setProperty(AppPaths.DIRECTORY_PROPERTY, folder.resolve("data").toString());
        DrawerService service = new DrawerService(new OpenLog(AppPaths.logFile()));
        Path file = folder.resolve("report.txt");
        run(service, Main.OK, "diagnose", file.toString());
        assertTrue(Files.readString(file).contains("Cash Drawer diagnosis"));
        assertTrue(run(service, Main.FAILED, "diagnose", file.toString()).contains("already a file"));
        assertTrue(run(service, Main.OK, "diagnose").contains("The log's last 10 lines"));
    }

    @Test
    void theSupportReportSeesARunningTrayProgram() throws Exception {
        System.setProperty(AppPaths.DIRECTORY_PROPERTY, folder.toString());
        Files.createFile(AppPaths.lockFile());
        try (var channel = java.nio.channels.FileChannel.open(AppPaths.lockFile(), java.nio.file.StandardOpenOption.WRITE);
             var held = channel.lock()) {
            assertTrue(held.isValid());
            assertTrue(Diagnosis.report().contains("Tray program: running"));
        }
        assertTrue(Diagnosis.report().contains("Tray program: not running"));
        assertNotEquals("", Diagnosis.report());
    }

    private static String refusal(String name, String typed, String again, List<Cashier> there, String owners) {
        return CashiersWindow.refusal(name, typed.toCharArray(), again.toCharArray(), there, owners);
    }

    private static String pinRefusal(String typed, String again, List<Cashier> there) {
        return SettingsWindow.pinRefusal(typed.toCharArray(), again.toCharArray(), there);
    }

    private static Settings with(List<Cashier> cashiers, String pin) {
        return new Settings(NOWHERE, "", false, "", pin, Settings.Web.off(), "", cashiers, 0, Settings.Sense.off(), Language.ARABIC);
    }

    private OpenLog log() {
        return new OpenLog(folder.resolve("openings.csv"));
    }

    private static String run(DrawerService service, int expected, String... args) {
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(said, true, StandardCharsets.UTF_8);
        assertEquals(expected, Main.run(args, service, out, out), () -> said.toString(StandardCharsets.UTF_8));
        return said.toString(StandardCharsets.UTF_8);
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            all.writeBytes(part);
        }
        return all.toByteArray();
    }
}
