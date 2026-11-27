package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerException;
import com.hamza.cashdrawer.core.DrawerKick;
import com.hamza.license.client.LicenseCheck;
import com.hamza.license.client.LicenseStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ResourceBundle;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The licence is License Manager's own shared test vector: its key's private half was destroyed there. */
class LicensingAndPinTest {

    private static final String PRODUCT = "MY_APP";
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 27);

    @TempDir
    Path folder;

    @AfterEach
    void forgetTheFolder() {
        System.clearProperty(AppPaths.DIRECTORY_PROPERTY);
    }

    // ---- the secret number ----

    @Test
    void aSecretNumberIsKeptAsAHashThatOnlyItMatches() {
        String kept = Pin.encode("2468".toCharArray());
        assertFalse(kept.contains("2468"));
        assertTrue(Pin.matches(kept, "2468".toCharArray()));
        assertFalse(Pin.matches(kept, "2469".toCharArray()));
        assertNotEquals(kept, Pin.encode("2468".toCharArray()), "each has a salt of its own");
    }

    @Test
    void nothingMatchesAnEmptyOrDamagedSecret() {
        assertFalse(Pin.matches("", "".toCharArray()));
        assertFalse(Pin.matches(null, "1234".toCharArray()));
        assertFalse(Pin.matches("not:base64!", "1234".toCharArray()));
        assertFalse(Pin.matches("onlyonepart", "1234".toCharArray()));
    }

    @Test
    void theSecretIsSavedBesideTheDrawersPinAndNeverInsteadOfIt() throws Exception {
        DrawerConfig drawer = new DrawerConfig(DrawerConfig.Type.PRINTER, "XP-80C", "", 0, "", 0,
                new DrawerKick(DrawerKick.Pin.FIVE, 100));
        Path file = folder.resolve("settings.properties");
        new Settings(drawer, "F9", false, "", Pin.encode("9999".toCharArray())).save(file);
        Settings read = Settings.load(file);
        assertTrue(read.hasPin());
        assertTrue(Pin.matches(read.pin(), "9999".toCharArray()));
        assertEquals(DrawerKick.Pin.FIVE, read.drawer().kick().pin());
        assertFalse(Settings.defaults().hasPin());
    }

    // ---- the trial and the licence ----

    @Test
    void aTrialCountsItsDaysAndEnds() {
        assertEquals(new Licensing.State(Licensing.Kind.TRIAL, 14, LicenseStatus.MISSING, null),
                Licensing.decide(LicenseStatus.MISSING, null, TODAY, TODAY));
        assertEquals(1, Licensing.decide(LicenseStatus.MISSING, null, TODAY.minusDays(13), TODAY).daysLeft());
        Licensing.State ended = Licensing.decide(LicenseStatus.MISSING, null, TODAY.minusDays(14), TODAY);
        assertEquals(Licensing.Kind.ENDED, ended.kind());
        assertFalse(ended.allowsOpening());
    }

    @Test
    void aClockTurnedBackBeforeTheTrialsFirstDayEndsIt() {
        assertEquals(Licensing.Kind.ENDED, Licensing.decide(LicenseStatus.MISSING, null, TODAY.plusDays(3), TODAY).kind());
    }

    @Test
    void aRejectedLicenceLeavesTheTrialAndSaysWhy() {
        Licensing.State now = Licensing.decide(LicenseStatus.WRONG_MACHINE, null, TODAY.minusDays(2), TODAY);
        assertEquals(Licensing.Kind.TRIAL, now.kind());
        assertTrue(LicenseDialog.describe(now).contains(Messages.text("license.status.WRONG_MACHINE")));
    }

    @Test
    void aBuildWithNoKeyAsksForNothing() {
        Licensing open = new Licensing(PRODUCT, " ", folder);
        assertFalse(open.hasKey());
        assertEquals(Licensing.Kind.OPEN_BUILD, open.current().kind());
        assertTrue(open.current().allowsOpening());
        assertFalse(Files.exists(folder.resolve("trial.dat")), "an open build starts no trial");
    }

    @Test
    void aNewComputerStartsItsTrialAndWritesItsFirstDay() throws Exception {
        Licensing licensing = new Licensing(PRODUCT, resource("test-key.txt"), folder);
        assertEquals(new Licensing.State(Licensing.Kind.TRIAL, Licensing.TRIAL_DAYS, LicenseStatus.MISSING, null),
                licensing.current());
        assertEquals(LocalDate.now().toString(), Files.readString(folder.resolve("trial.dat")));
    }

    @Test
    void aValidLicenceIsTakenAndEndsTheQuestion() throws Exception {
        Files.writeString(folder.resolve("trial.dat"), LocalDate.now().minusDays(60).toString());
        Licensing licensing = new Licensing(PRODUCT, resource("test-key.txt"), folder);
        assertEquals(Licensing.Kind.ENDED, licensing.current().kind());

        Path sent = folder.resolve("from-the-vendor.dat");
        Files.writeString(sent, resource("permanent.dat"));
        LicenseCheck check = licensing.activate(sent);

        assertTrue(check.isValid(), String.valueOf(check));
        Licensing.State now = licensing.current();
        assertEquals(Licensing.Kind.LICENSED, now.kind());
        assertEquals(-1, now.daysLeft());
        assertTrue(LicenseDialog.describe(now).contains(Messages.text("license.state.permanent")));
        assertTrue(Files.exists(licensing.licenseFile()));
    }

    @Test
    void aFileThatIsNoLicenceReplacesNothing() throws Exception {
        Licensing licensing = new Licensing(PRODUCT, resource("test-key.txt"), folder);
        Path sent = folder.resolve("from-the-vendor.dat");
        Files.writeString(sent, resource("permanent.dat"));
        licensing.activate(sent);
        byte[] kept = Files.readAllBytes(licensing.licenseFile());

        Path wrong = folder.resolve("holiday.txt");
        Files.writeString(wrong, "not a licence");
        assertFalse(licensing.activate(wrong).isValid());
        assertArrayEquals(kept, Files.readAllBytes(licensing.licenseFile()));

        Licensing other = new Licensing("ANOTHER_APP", resource("test-key.txt"), folder.resolve("other"));
        assertEquals(LicenseStatus.WRONG_PRODUCT, other.activate(sent).getStatus());
        assertFalse(Files.exists(other.licenseFile()));
    }

    @Test
    void anEndedTrialOpensNoDrawerAndTheCommandSaysSo() throws Exception {
        System.setProperty(AppPaths.DIRECTORY_PROPERTY, folder.toString());
        Files.writeString(folder.resolve("trial.dat"), LocalDate.now().minusDays(60).toString());
        Licensing licensing = new Licensing(PRODUCT, resource("test-key.txt"), folder);
        DrawerService service = new DrawerService(new OpenLog(AppPaths.logFile()),
                () -> licensing.current().allowsOpening());

        DrawerException refused = assertThrows(DrawerException.class,
                () -> service.open(DrawerConfig.unset(), DrawerService.REASON_TRAY));
        assertEquals(DrawerException.Reason.NOT_LICENSED, refused.reason());

        PrintStream quiet = new PrintStream(new ByteArrayOutputStream());
        assertEquals(Main.NOT_LICENSED, Main.run(new String[]{"open"}, service, quiet, quiet));
        assertTrue(Files.readString(AppPaths.logFile()).contains("NOT_LICENSED"));
    }

    @Test
    void aWrongSecretNumberIsWrittenInTheLog() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"));
        new DrawerService(log).refusedForPin(DrawerService.REASON_HOTKEY);
        assertTrue(Files.readString(log.file()).contains("hotkey,") && Files.readString(log.file()).contains("WRONG_PIN"));
    }

    @Test
    void everyLicenceStatusHasItsArabicSentence() {
        ResourceBundle bundle = ResourceBundle.getBundle("com.hamza.cashdrawer.app.messages");
        for (LicenseStatus status : LicenseStatus.values()) {
            if (status != LicenseStatus.VALID) {
                assertDoesNotThrow(() -> bundle.getString("license.status." + status.name()), status.name());
            }
        }
    }

    // ---- the icon ----

    @Test
    void theIconFileIsAWindowsIconOfSixSizes() throws Exception {
        Path ico = folder.resolve("app.ico");
        AppIcon.writeIco(ico);
        byte[] bytes = Files.readAllBytes(ico);
        assertArrayEquals(new byte[]{0, 0, 1, 0, 6, 0}, java.util.Arrays.copyOf(bytes, 6));
        assertEquals(16, bytes[6]);
        assertEquals(0, bytes[6 + 16 * 5], "256 is written as 0");
    }

    private static String resource(String name) throws Exception {
        try (InputStream in = LicensingAndPinTest.class.getResourceAsStream("/vectors/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
