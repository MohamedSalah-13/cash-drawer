package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerKick;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PinAndIconTest {

    @TempDir
    Path folder;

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

    @Test
    void aWrongSecretNumberIsWrittenInTheLog() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"));
        new DrawerService(log).refusedForPin(DrawerService.REASON_HOTKEY);
        assertTrue(Files.readString(log.file()).contains("hotkey,") && Files.readString(log.file()).contains("WRONG_PIN"));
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
}
