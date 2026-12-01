package com.hamza.cashdrawer.core;

/**
 * Asks an ESC/POS printer whether the drawer is open: {@code DLE EOT 1}, "transmit printer status", answered with one
 * byte whose third bit is the level of the drawer connector's pin 3.
 *
 * <p>Which level is an open drawer depends on the drawer's own switch, so the answer is the level, and the shop's
 * settings say what it means. A drawer with no switch, or a cable without that wire, always answers the same.
 */
public final class DrawerStatus {

    /** The level of the drawer connector's pin 3. */
    public enum Line {
        LOW, HIGH;

        /** The level a stored name means; low for none or an unknown one. */
        public static Line named(String name) {
            return Named.of(Line.values(), name, LOW);
        }
    }

    private static final int FIXED_BITS = 0x93;
    private static final int FIXED_VALUE = 0x12;
    private static final int DRAWER_BIT = 0x04;

    private DrawerStatus() {
    }

    static byte[] question() {
        return new byte[]{0x10, 0x04, 0x01};
    }

    /**
     * The level {@code answer} carries. Four of its bits are fixed, which is how it is told from anything else a printer
     * or a trigger may send; an answer without them, or none, is refused.
     */
    static Line read(byte[] answer, String target) throws DrawerException {
        for (byte b : answer) {
            if ((b & FIXED_BITS) == FIXED_VALUE) {
                return (b & DRAWER_BIT) == 0 ? Line.LOW : Line.HIGH;
            }
        }
        throw new DrawerException(DrawerException.Reason.NO_STATUS, target,
                answer.length == 0 ? "no answer" : "not a status answer");
    }
}
