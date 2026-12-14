package com.hamza.cashdrawer.app;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * One day of the log, counted: how often the drawer opened and for what, who opened it by hand, and what was refused.
 *
 * <p>An opening "without a sale" is one a person asked this program for - the key, the menu, the settings' trial. One
 * that came with a print, from a web program or from a command is another program's, which opens the drawer for a sale.
 * The last two may say which sale; {@code unnumbered} counts those of them that did not.
 */
record OpenReport(LocalDate day, int print, int http, int command, int unnumbered, int hotkey, int tray, int test, int failed,
                  int wrongPin, int leftOpen, Map<String, Integer> byHand) {

    static OpenReport of(List<OpenLog.Entry> entries, LocalDate day) {
        int print = 0;
        int http = 0;
        int command = 0;
        int unnumbered = 0;
        int hotkey = 0;
        int tray = 0;
        int test = 0;
        int failed = 0;
        int wrongPin = 0;
        int leftOpen = 0;
        Map<String, Integer> byHand = new TreeMap<>();
        for (OpenLog.Entry entry : entries) {
            if (!entry.time().toLocalDate().equals(day)) {
                continue;
            }
            switch (entry.result()) {
                case OpenLog.OPENED -> {
                    switch (entry.reason()) {
                        case DrawerService.REASON_PRINT -> print++;
                        case DrawerService.REASON_HTTP -> http++;
                        case DrawerService.REASON_HOTKEY -> hotkey++;
                        case DrawerService.REASON_TRAY -> tray++;
                        case DrawerService.REASON_TEST -> test++;
                        // Up to 0.3.0 "open INV-1234" wrote the invoice as its reason.
                        default -> command++;
                    }
                    String invoice = invoiceOf(entry);
                    if (invoice != null && namesNothing(invoice)) {
                        unnumbered++;
                    }
                    if (List.of(DrawerService.REASON_HOTKEY, DrawerService.REASON_TRAY, DrawerService.REASON_TEST)
                            .contains(entry.reason())) {
                        byHand.merge(entry.user(), 1, Integer::sum);
                    }
                }
                case OpenLog.FAILED -> {
                    if (OpenLog.WRONG_PIN.equals(entry.detail())) {
                        wrongPin++;
                    } else {
                        failed++;
                    }
                }
                case OpenLog.LEFT_OPEN -> leftOpen++;
                default -> {
                    // closed: no opening
                }
            }
        }
        return new OpenReport(day, print, http, command, unnumbered, hotkey, tray, test, failed, wrongPin, leftOpen, byHand);
    }

    /**
     * What a web program's or a command's opening gave as its invoice: the detail, or the reason itself in a line of
     * 0.3.0 or older, which wrote the text after "open" there. Null for an opening another way.
     */
    private static String invoiceOf(OpenLog.Entry entry) {
        return switch (entry.reason()) {
            case DrawerService.REASON_PRINT, DrawerService.REASON_HOTKEY, DrawerService.REASON_TRAY,
                 DrawerService.REASON_TEST -> null;
            case DrawerService.REASON_HTTP, DrawerService.REASON_COMMAND -> entry.detail();
            default -> entry.reason();
        };
    }

    /** Whether {@code text} names nothing: spaces, a direction mark or a dash alone are no invoice's number. */
    static boolean namesNothing(String text) {
        return text.codePoints().noneMatch(Character::isLetterOrDigit);
    }

    /** Openings a person asked for, with no sale behind them that this program knows of. */
    int withoutSale() {
        return hotkey + tray + test;
    }

    int opened() {
        return print + http + command + withoutSale();
    }

    /** The report for a console: English, as every command's output. */
    String text() {
        StringBuilder text = new StringBuilder();
        line(text, "Openings on " + day, opened());
        line(text, "  with a print", print);
        line(text, "  from a web program", http);
        line(text, "  from a command", command);
        line(text, "    web or command, with no invoice number", unnumbered);
        line(text, "  without a sale", withoutSale());
        line(text, "    by the hotkey", hotkey);
        line(text, "    from the tray", tray);
        line(text, "    tried in the settings", test);
        byHand.forEach((who, count) -> line(text, "    by " + who, count));
        line(text, "Failed openings", failed);
        line(text, "Wrong secret numbers", wrongPin);
        line(text, "Left open", leftOpen);
        return text.toString();
    }

    private static void line(StringBuilder text, String what, int count) {
        text.append(what).append(": ").append(count).append(System.lineSeparator());
    }
}
