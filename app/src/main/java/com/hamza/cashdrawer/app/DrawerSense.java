package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerException;
import com.hamza.cashdrawer.core.DrawerStatus;

import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * Follows the drawer after an opening, by asking the printer once a second: when it was closed, and whether it was left
 * open.
 *
 * <p>The first question is asked while the drawer is open anyway. A printer that does not answer it is not asked again:
 * a trigger on a COM port opens the drawer on any byte, so asking it for ever would open the drawer for ever.
 */
final class DrawerSense {

    /** What the printer says of the drawer's line. */
    @FunctionalInterface
    interface Drawer {
        DrawerStatus.Line line() throws DrawerException;
    }

    /** What is found. */
    interface Events {
        void closed(long seconds);

        void leftOpen(long seconds);

        /** The printer does not say whether the drawer is open: it is not to be asked after the next opening either. */
        void noStatus();
    }

    @FunctionalInterface
    interface Pause {
        void millis(long millis) throws InterruptedException;
    }

    private static final long FIRST_MILLIS = 400;
    private static final long EVERY_MILLIS = 1000;
    /** How long a drawer may take to show as open; one that does not by then has no switch, or did not open. */
    private static final int OPEN_TRIES = 4;
    /** Questions in a row that may fail - the printer is busy with a receipt, or switched off - before it is given up. */
    private static final int FAILURES = 30;
    /** A drawer left open for the night is not asked about all night. */
    private static final long LONGEST_SECONDS = 4 * 60 * 60;

    private DrawerSense() {
    }

    static void follow(Drawer drawer, DrawerStatus.Line open, int alertSeconds, LongSupplier nanoTime, Pause pause,
                       BooleanSupplier stopped, Events events) throws InterruptedException {
        pause.millis(FIRST_MILLIS);
        boolean answered = false;
        boolean seenOpen = false;
        boolean alerted = false;
        int tries = 0;
        int failures = 0;
        long since = nanoTime.getAsLong();
        while (!stopped.getAsBoolean()) {
            try {
                boolean isOpen = drawer.line() == open;
                answered = true;
                failures = 0;
                long seconds = (nanoTime.getAsLong() - since) / 1_000_000_000L;
                if (isOpen) {
                    seenOpen = true;
                    if (!alerted && alertSeconds > 0 && seconds >= alertSeconds) {
                        alerted = true;
                        events.leftOpen(seconds);
                    }
                } else if (seenOpen) {
                    events.closed(seconds);
                    return;
                } else if (++tries >= OPEN_TRIES) {
                    return;
                }
                if (seconds >= LONGEST_SECONDS) {
                    return;
                }
            } catch (DrawerException e) {
                if (!answered && e.reason() == DrawerException.Reason.NO_STATUS) {
                    events.noStatus();
                    return;
                }
                if (++failures >= FAILURES) {
                    return;
                }
            }
            pause.millis(EVERY_MILLIS);
        }
    }
}
