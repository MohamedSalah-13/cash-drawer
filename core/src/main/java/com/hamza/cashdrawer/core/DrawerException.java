package com.hamza.cashdrawer.core;

import java.util.Objects;

/** A drawer that was not opened, with why. A caller with a screen translates the {@link Reason}. */
public class DrawerException extends Exception {

    public enum Reason {
        /** The settings name no printer. */
        NO_PRINTER,
        /** Windows has no printer of that name. */
        PRINTER_NOT_FOUND,
        /** The printer's queue refused the raw bytes. */
        PRINTER_REFUSED,
        /**
         * The queue took the command but the printer did not print it - off, out of paper, paused. The job was taken
         * out of the queue, so the drawer does not open later on its own, unless the detail says it could not be.
         */
        PRINTER_NOT_READY,
        /** The settings name no host. */
        NO_HOST,
        /** The network printer did not answer or did not take the bytes. */
        NETWORK_FAILED,
        /** The settings name no serial port. */
        NO_SERIAL_PORT,
        /** The serial port did not open or did not take the bytes. */
        SERIAL_FAILED,
        /** The printer did not say whether the drawer is open, or cannot be asked the way it is reached. */
        NO_STATUS,
        /** Sending through the Windows spooler was asked on another system. */
        NOT_WINDOWS,
        /**
         * Not tried: an opening asked for earlier was still being tried, longer than a request waits for its turn.
         * Opened that late, the drawer would surprise whoever asked.
         */
        BUSY
    }

    private final Reason reason;
    private final String target;

    public DrawerException(Reason reason, String target, String detail, Throwable cause) {
        super(reason + (target == null || target.isBlank() ? "" : " [" + target + "]")
                + (detail == null || detail.isBlank() ? "" : ": " + detail), cause);
        this.reason = Objects.requireNonNull(reason, "reason");
        this.target = target == null ? "" : target;
    }

    public DrawerException(Reason reason, String target, String detail) {
        this(reason, target, detail, null);
    }

    public DrawerException(Reason reason, String target) {
        this(reason, target, null, null);
    }

    public Reason reason() {
        return reason;
    }

    /** The printer, host or port the failure is about; empty for none. */
    public String target() {
        return target;
    }
}
