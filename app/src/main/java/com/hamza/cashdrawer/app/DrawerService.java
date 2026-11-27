package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerException;

import java.util.Objects;
import java.util.function.BooleanSupplier;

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
    private final BooleanSupplier licensed;

    /** A service that asks for no licence: a test's. */
    public DrawerService(OpenLog log) {
        this(log, () -> true);
    }

    public DrawerService(OpenLog log, BooleanSupplier licensed) {
        this.log = Objects.requireNonNull(log, "log");
        this.licensed = Objects.requireNonNull(licensed, "licensed");
    }

    /** Opens the drawer {@code drawer} describes; a refusal is logged and thrown. */
    public void open(DrawerConfig drawer, String reason) throws DrawerException {
        try {
            if (!licensed.getAsBoolean()) {
                throw new DrawerException(DrawerException.Reason.NOT_LICENSED, "");
            }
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
