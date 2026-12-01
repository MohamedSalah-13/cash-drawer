package com.hamza.cashdrawer.core;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * The command that opens a cash drawer. Most receipt printers speak ESC/POS, "generate pulse", {@code ESC p m t1 t2}:
 * {@code m} is the connector pin the drawer answers on (2 or 5), and the pulse is on for {@code t1} and off for
 * {@code t2}, each in units of two milliseconds. 50 ms on and 500 ms off is what printer manuals give:
 * {@code 1B 70 00 19 FA}.
 *
 * <p>A Star printer in its own line mode has one byte for each drawer instead, and a printer of neither kind is given
 * the bytes its manual names, written in hexadecimal.
 */
public record DrawerKick(Pin pin, int pulseMillis, Language language, String custom) {

    public static final int DEFAULT_PULSE_MILLIS = 50;
    public static final int SHORTEST_PULSE_MILLIS = 2;
    public static final int LONGEST_PULSE_MILLIS = 510;
    /** More than any drawer's command needs: what is longer is no command but something pasted by mistake. */
    public static final int LONGEST_CUSTOM_BYTES = 64;
    private static final int OFF_UNITS = 250;
    /** Star line mode: {@code BEL} drives the first external device, {@code SUB} the second. */
    private static final byte STAR_FIRST = 0x07;
    private static final byte STAR_SECOND = 0x1A;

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
            return Named.of(Pin.values(), name, TWO);
        }
    }

    /** The printer's command language. */
    public enum Language {
        /** {@code ESC p}: most receipt printers. */
        ESC_POS,
        /** A Star printer in Star line mode. */
        STAR,
        /** The bytes written in the settings. */
        CUSTOM;

        /** The language a stored name means; ESC/POS for none or an unknown one. */
        public static Language named(String name) {
            return Named.of(Language.values(), name, ESC_POS);
        }
    }

    public DrawerKick {
        Objects.requireNonNull(pin, "pin");
        pulseMillis = pulseMillis <= 0 ? DEFAULT_PULSE_MILLIS
                : Math.max(SHORTEST_PULSE_MILLIS, Math.min(LONGEST_PULSE_MILLIS, pulseMillis));
        custom = custom == null ? "" : custom.strip();
        language = language == null ? Language.ESC_POS : language;
        if (language == Language.CUSTOM && bytes(custom).isEmpty()) {
            language = Language.ESC_POS;
        }
        custom = bytes(custom).map(DrawerKick::hex).orElse("");
    }

    /** ESC/POS, as most printers. */
    public DrawerKick(Pin pin, int pulseMillis) {
        this(pin, pulseMillis, Language.ESC_POS, "");
    }

    /** Pin 2, 50 milliseconds. */
    public static DrawerKick standard() {
        return new DrawerKick(Pin.TWO, DEFAULT_PULSE_MILLIS);
    }

    /** The bytes sent. */
    public byte[] command() {
        return switch (language) {
            case ESC_POS -> {
                int onUnits = Math.max(1, Math.min(255, pulseMillis / 2));
                yield new byte[]{0x1B, 0x70, (byte) pin.code, (byte) onUnits, (byte) Math.max(onUnits, OFF_UNITS)};
            }
            case STAR -> new byte[]{pin == Pin.TWO ? STAR_FIRST : STAR_SECOND};
            case CUSTOM -> bytes(custom).orElseThrow();
        };
    }

    /**
     * The bytes {@code text} writes in hexadecimal, as a manual prints them: {@code 1B 70 00 19 FA}, with or without
     * spaces, commas or {@code 0x}. Empty for what is not that, for no byte at all, and for too many.
     */
    public static Optional<byte[]> bytes(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String digits = text.replaceAll("(?i)0x|[\\s,]", "");
        if (digits.isEmpty() || digits.length() % 2 != 0 || digits.length() / 2 > LONGEST_CUSTOM_BYTES
                || !digits.matches("[0-9A-Fa-f]+")) {
            return Optional.empty();
        }
        byte[] bytes = new byte[digits.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(digits.substring(2 * i, 2 * i + 2), 16);
        }
        return Optional.of(bytes);
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder();
        for (byte b : bytes) {
            text.append(text.isEmpty() ? "" : " ").append(String.format(Locale.ROOT, "%02X", b));
        }
        return text.toString();
    }
}
