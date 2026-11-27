package com.hamza.cashdrawer.app;

import java.util.Optional;

/**
 * A key combination as a setting writes it - {@code CTRL+F12}, {@code CTRL+ALT+D}, {@code F9} - and as Windows'
 * {@code RegisterHotKey} takes it: a set of modifiers and a virtual-key code.
 */
public record Hotkey(int modifiers, int virtualKey) {

    public static final int MOD_ALT = 0x0001;
    public static final int MOD_CONTROL = 0x0002;
    public static final int MOD_SHIFT = 0x0004;
    public static final int MOD_WIN = 0x0008;

    private static final int VK_F1 = 0x70;
    private static final int VK_F12 = 0x7B;

    /**
     * The combination {@code text} names. Empty for blank text, for a key this does not know, for modifiers with no
     * key, and for F12 alone, which Windows keeps for a debugger.
     */
    public static Optional<Hotkey> parse(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        int modifiers = 0;
        int key = 0;
        for (String raw : text.toUpperCase().split("\\+")) {
            String part = raw.strip();
            switch (part) {
                case "CTRL", "CONTROL" -> modifiers |= MOD_CONTROL;
                case "ALT" -> modifiers |= MOD_ALT;
                case "SHIFT" -> modifiers |= MOD_SHIFT;
                case "WIN" -> modifiers |= MOD_WIN;
                default -> {
                    if (key != 0) {
                        return Optional.empty();
                    }
                    key = keyCode(part);
                    if (key == 0) {
                        return Optional.empty();
                    }
                }
            }
        }
        if (key == 0 || (key == VK_F12 && modifiers == 0)) {
            return Optional.empty();
        }
        return Optional.of(new Hotkey(modifiers, key));
    }

    private static int keyCode(String name) {
        if (name.length() == 1) {
            char c = name.charAt(0);
            return (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') ? c : 0;
        }
        if (name.startsWith("F")) {
            try {
                int number = Integer.parseInt(name.substring(1));
                return number >= 1 && number <= 24 ? VK_F1 + number - 1 : 0;
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        return 0;
    }
}
