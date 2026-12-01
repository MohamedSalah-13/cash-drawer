package com.hamza.cashdrawer.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DrawerKickTest {

    @Test
    void theStandardCommandIsTheManuals() {
        assertArrayEquals(new byte[]{0x1B, 0x70, 0x00, 0x19, (byte) 0xFA}, DrawerKick.standard().command());
    }

    @Test
    void pinFiveIsTheSecondDrawer() {
        assertArrayEquals(new byte[]{0x1B, 0x70, 0x01, 0x19, (byte) 0xFA},
                new DrawerKick(DrawerKick.Pin.FIVE, 50).command());
    }

    @Test
    void aLongerPulseIsWrittenInUnitsOfTwoMilliseconds() {
        assertEquals(100, new DrawerKick(DrawerKick.Pin.TWO, 200).command()[3]);
    }

    @Test
    void aPulseOutOfRangeIsBroughtIntoIt() {
        assertEquals(DrawerKick.DEFAULT_PULSE_MILLIS, new DrawerKick(DrawerKick.Pin.TWO, 0).pulseMillis());
        assertEquals(DrawerKick.LONGEST_PULSE_MILLIS, new DrawerKick(DrawerKick.Pin.TWO, 9000).pulseMillis());
        assertEquals((byte) 255, new DrawerKick(DrawerKick.Pin.TWO, 9000).command()[3]);
    }

    @Test
    void aStarPrinterHasOneByteForEachDrawer() {
        assertArrayEquals(new byte[]{0x07},
                new DrawerKick(DrawerKick.Pin.TWO, 50, DrawerKick.Language.STAR, "").command());
        assertArrayEquals(new byte[]{0x1A},
                new DrawerKick(DrawerKick.Pin.FIVE, 50, DrawerKick.Language.STAR, "").command());
    }

    @Test
    void aManualsBytesAreSentAsTheyAreWritten() {
        byte[] expected = {0x1B, 0x70, 0x00, 0x19, (byte) 0xFA};
        for (String written : new String[]{"1B 70 00 19 FA", "1b700019fa", "0x1B, 0x70, 0x00, 0x19, 0xFA", " 1B\t70 0019FA "}) {
            DrawerKick kick = new DrawerKick(DrawerKick.Pin.TWO, 50, DrawerKick.Language.CUSTOM, written);
            assertArrayEquals(expected, kick.command(), written);
            assertEquals("1B 70 00 19 FA", kick.custom(), "kept one way, however it was typed");
        }
    }

    @Test
    void whatIsNotBytesIsNoCommandAndLeavesEscPos() {
        for (String written : new String[]{"", " ", "1", "1B 7", "ESC p", "1B 70 0G", "0x", "00".repeat(65)}) {
            assertTrue(DrawerKick.bytes(written).isEmpty(), written);
            DrawerKick kick = new DrawerKick(DrawerKick.Pin.TWO, 50, DrawerKick.Language.CUSTOM, written);
            assertEquals(DrawerKick.Language.ESC_POS, kick.language(), written);
            assertArrayEquals(DrawerKick.standard().command(), kick.command(), written);
        }
        assertTrue(DrawerKick.bytes(null).isEmpty());
        assertEquals(64, DrawerKick.bytes("00".repeat(64)).orElseThrow().length);
    }

    @Test
    void theBytesWrittenAreKeptWhileAnotherLanguageIsInUse() {
        assertEquals("07", new DrawerKick(DrawerKick.Pin.TWO, 50, DrawerKick.Language.ESC_POS, "07").custom());
        assertEquals(DrawerKick.Language.ESC_POS, DrawerKick.Language.named("klingon"));
        assertEquals(DrawerKick.Language.STAR, DrawerKick.Language.named(" star "));
    }

    @Test
    void anUnknownPinNameIsPinTwo() {
        assertEquals(DrawerKick.Pin.TWO, DrawerKick.Pin.named(null));
        assertEquals(DrawerKick.Pin.TWO, DrawerKick.Pin.named("seven"));
        assertEquals(DrawerKick.Pin.FIVE, DrawerKick.Pin.named(" five "));
    }
}
