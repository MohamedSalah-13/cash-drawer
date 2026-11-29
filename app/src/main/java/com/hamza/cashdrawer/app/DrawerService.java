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

    private final OpenLog log;

    public DrawerService(OpenLog log) {
        this.log = Objects.requireNonNull(log, "log");
    }

    /** Opens the drawer {@code drawer} describes; a refusal is logged and thrown. */
    public void open(DrawerConfig drawer, String reason) throws DrawerException {
        try {
            drawer.open();
        } catch (DrawerException e) {
            log.record(reason, false, e.getMessage());
            throw e;
        }
        log.record(reason, true, "");
    }

    /** Writes a manual opening that was refused for a wrong secret number. */
    public void refusedForPin(String reason) {
        log.record(reason, false, "WRONG_PIN");
    }
}
