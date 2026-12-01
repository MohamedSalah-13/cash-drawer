package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerException;

import java.util.Objects;

/** Opens the drawer and writes the opening, whichever way it was asked for. */
public final class DrawerService {

    /** Why a drawer was opened, as the log names it. */
    public static final String REASON_COMMAND = "command";
    public static final String REASON_HOTKEY = "hotkey";
    public static final String REASON_TRAY = "tray";
    public static final String REASON_TEST = "test";
    public static final String REASON_PRINT = "print";
    public static final String REASON_HTTP = "http";
    /** What the drawer itself did: it was closed, or left open. */
    public static final String REASON_DRAWER = "drawer";

    /** Longer is no invoice number but text somebody sent; a log line stays a line. */
    static final int LONGEST_REFERENCE = 80;

    private final OpenLog log;

    public DrawerService(OpenLog log) {
        this.log = Objects.requireNonNull(log, "log");
    }

    /** Opens the drawer {@code drawer} describes; a refusal is logged and thrown. */
    public void open(DrawerConfig drawer, String reason) throws DrawerException {
        open(drawer, reason, "", "");
    }

    /**
     * As {@link #open(DrawerConfig, String)}, and the log's line carries {@code reference} - the receipt's document, the
     * web program's invoice number - and the cashier who opened it; either may be empty.
     */
    public void open(DrawerConfig drawer, String reason, String reference, String cashier) throws DrawerException {
        String about = OpenLog.plain(reference, LONGEST_REFERENCE);
        try {
            drawer.open();
        } catch (DrawerException e) {
            log.record(reason, cashier, OpenLog.FAILED, about.isEmpty() ? e.getMessage() : about + " - " + e.getMessage());
            throw e;
        }
        log.record(reason, cashier, OpenLog.OPENED, about);
    }

    /** Writes a manual opening that was refused for a wrong secret number. */
    public void refusedForPin(String reason) {
        log.record(reason, false, OpenLog.WRONG_PIN);
    }

    /** Writes that the drawer was closed, {@code seconds} after it was seen open. */
    void closed(long seconds) {
        log.record(REASON_DRAWER, "", OpenLog.CLOSED, "after " + seconds + " s");
    }

    /** Writes that the drawer was still open {@code seconds} after it was seen open. */
    void leftOpen(long seconds) {
        log.record(REASON_DRAWER, "", OpenLog.LEFT_OPEN, "after " + seconds + " s");
    }

    OpenLog log() {
        return log;
    }
}
