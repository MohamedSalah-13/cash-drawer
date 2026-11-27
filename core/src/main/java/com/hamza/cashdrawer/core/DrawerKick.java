package com.hamza.cashdrawer.core;

import java.util.Objects;

/**
 * The command that opens a cash drawer: ESC/POS "generate pulse", {@code ESC p m t1 t2}.
 *
 * <p>{@code m} is the connector pin the drawer answers on (2 or 5). The pulse is on for {@code t1} and off for
 * {@code t2}, each in units of two milliseconds. 50 ms on and 500 ms off is what printer manuals give:
 * {@code 1B 70 00 19 FA}.
 */
public record DrawerKick(Pin pin, int pulseMillis) {

    public static final int DEFAULT_PULSE_MILLIS = 50;
    public static final int SHORTEST_PULSE_MILLIS = 2;
    public static final int LONGEST_PULSE_MILLIS = 510;
    private static final int OFF_UNITS = 250;

    /** The drawer connector's pin. */
    public enum Pin {
        /** Pin 2: most drawers. */
        TWO(0),
        /** Pin 5: a second drawer, or one wired the other way. */
        FIVE(1);

        private final int code;

        Pin(int code) {
            this.code = code;
        }

        /** The pin a stored name means; pin 2 for none or an unknown one. */
        public static Pin named(String name) {
            if (name != null) {
                for (Pin pin : values()) {
                    if (pin.name().equalsIgnoreCase(name.strip())) {
                        return pin;
                    }
                }
            }
            return TWO;
        }
    }

    public DrawerKick {
        Objects.requireNonNull(pin, "pin");
        pulseMillis = pulseMillis <= 0 ? DEFAULT_PULSE_MILLIS
                : Math.max(SHORTEST_PULSE_MILLIS, Math.min(LONGEST_PULSE_MILLIS, pulseMillis));
    }

    /** Pin 2, 50 milliseconds. */
    public static DrawerKick standard() {
        return new DrawerKick(Pin.TWO, DEFAULT_PULSE_MILLIS);
    }

    /** The five bytes sent: {@code ESC p m t1 t2}. */
    public byte[] command() {
        int onUnits = Math.max(1, Math.min(255, pulseMillis / 2));
        return new byte[]{0x1B, 0x70, (byte) pin.code, (byte) onUnits, (byte) Math.max(onUnits, OFF_UNITS)};
    }
}
