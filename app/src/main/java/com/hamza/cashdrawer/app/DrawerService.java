package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerException;

import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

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
    /**
     * How long a request waits for its turn while an earlier opening is tried - a printer can take 30 seconds to fail -
     * before it is refused untried.
     */
    static final long LATEST_MILLIS = 5_000;

    private final OpenLog log;
    private final LongSupplier nanos;
    /** One opening at a time, in the order they were asked for. Not private: a test holds it. */
    final ReentrantLock turn = new ReentrantLock(true);

    public DrawerService(OpenLog log) {
        this(log, System::nanoTime);
    }

    /** {@code nanos} is {@link System#nanoTime()}, but for a test. */
    DrawerService(OpenLog log, LongSupplier nanos) {
        this.log = Objects.requireNonNull(log, "log");
        this.nanos = Objects.requireNonNull(nanos, "nanos");
    }

    /**
     * Opens the drawer {@code drawer} describes; a refusal is logged and thrown. It does not wait for another opening:
     * for a process that opens once, as the {@code open} command does.
     */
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

    /**
     * As {@link #open(DrawerConfig, String, String, String)} for a request made at {@code askedNanos}, as
     * {@link System#nanoTime()} counts, and one at a time. A request that waited its turn longer than
     * {@link #LATEST_MILLIS} is refused {@link DrawerException.Reason#BUSY} untried, and logged: opened that late, the
     * drawer would surprise whoever asked, and the log would hold an opening nobody asked for then.
     */
    public void open(DrawerConfig drawer, String reason, String reference, String cashier, long askedNanos)
            throws DrawerException {
        long deadline = askedNanos + TimeUnit.MILLISECONDS.toNanos(LATEST_MILLIS);
        long left = deadline - nanos.getAsLong();
        boolean ours = false;
        try {
            ours = left > 0 && turn.tryLock(left, TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        // The thread may have run late since it looked at the clock, or woken late once the turn was free.
        if (ours && deadline - nanos.getAsLong() <= 0) {
            turn.unlock();
            ours = false;
        }
        if (!ours) {
            long waited = TimeUnit.NANOSECONDS.toSeconds(nanos.getAsLong() - askedNanos);
            DrawerException busy = new DrawerException(DrawerException.Reason.BUSY, "",
                    "waited " + waited + " s for an earlier opening");
            String about = OpenLog.plain(reference, LONGEST_REFERENCE);
            log.record(reason, cashier, OpenLog.FAILED, about.isEmpty() ? busy.getMessage() : about + " - " + busy.getMessage());
            throw busy;
        }
        try {
            open(drawer, reason, reference, cashier);
        } finally {
            turn.unlock();
        }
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
