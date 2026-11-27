package com.hamza.cashdrawer.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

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
    void anUnknownPinNameIsPinTwo() {
        assertEquals(DrawerKick.Pin.TWO, DrawerKick.Pin.named(null));
        assertEquals(DrawerKick.Pin.TWO, DrawerKick.Pin.named("seven"));
        assertEquals(DrawerKick.Pin.FIVE, DrawerKick.Pin.named(" five "));
    }
}
