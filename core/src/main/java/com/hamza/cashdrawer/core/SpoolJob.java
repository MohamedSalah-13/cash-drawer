package com.hamza.cashdrawer.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * The drawer's job after it entered a printer's queue: followed until it leaves the queue, which is when the printer
 * took it. A printer that is off, out of paper or paused keeps the job, and the queue would hand it over whenever the
 * printer came back - opening the drawer with nobody asking. So a job that does not leave in time is taken out of the
 * queue, and the opening is said to have failed.
 */
final class SpoolJob {

    // JOB_INFO_1.Status, from winspool.h.
    static final int PAUSED = 0x0001;
    static final int ERROR = 0x0002;
    static final int DELETING = 0x0004;
    static final int OFFLINE = 0x0020;
    static final int PAPER_OUT = 0x0040;
    static final int PRINTED = 0x0080;
    static final int DELETED = 0x0100;
    static final int BLOCKED_DEVQ = 0x0200;
    static final int USER_INTERVENTION = 0x0400;
    static final int COMPLETE = 0x1000;

    /** How long the job may stay first in line, being sent, before the printer is taken for not ready. */
    static final long FIRST_IN_LINE_MILLIS = 6_000;
    /** How long it may wait at all, behind receipts printed before it included. */
    static final long LONGEST_MILLIS = 30_000;
    static final long POLL_MILLIS = 100;

    /** A job's place in its queue as the spooler reports it. */
    record State(int status, int position) {
    }

    /** The queue the job is in: the spooler's, or a test's. */
    interface Queue {
        /** The job's state now; empty once it has left the queue. */
        Optional<State> state(int job);

        /** Takes the job out of the queue; false, with why, when it could not. */
        boolean delete(int job);

        /** Why the last call failed, for the person reading the log. */
        String lastError();
    }

    /** What became of the job. */
    sealed interface Outcome {
        /** The printer took the job. */
        record Taken() implements Outcome {
        }

        /** The printer did not; {@code removed} says whether the job left the queue, so it cannot open the drawer later. */
        record NotTaken(String why, boolean removed, String removeError) implements Outcome {
        }
    }

    /** What the job's state means for the opening. */
    enum Verdict { TAKEN, WAIT, STUCK, REMOVED }

    private SpoolJob() {
    }

    static Verdict verdict(State state) {
        int status = state.status();
        if ((status & (PRINTED | COMPLETE)) != 0) {
            return Verdict.TAKEN;
        }
        if ((status & (DELETING | DELETED)) != 0) {
            return Verdict.REMOVED;
        }
        if ((status & (PAUSED | ERROR | OFFLINE | PAPER_OUT | BLOCKED_DEVQ | USER_INTERVENTION)) != 0) {
            return Verdict.STUCK;
        }
        return Verdict.WAIT;
    }

    /** The job's status in a few words, for the log: {@code offline, out of paper}. */
    static String describe(int status) {
        List<String> words = new ArrayList<>();
        if ((status & PAUSED) != 0) {
            words.add("paused");
        }
        if ((status & ERROR) != 0) {
            words.add("error");
        }
        if ((status & OFFLINE) != 0) {
            words.add("offline");
        }
        if ((status & PAPER_OUT) != 0) {
            words.add("out of paper");
        }
        if ((status & BLOCKED_DEVQ) != 0) {
            words.add("blocked");
        }
        if ((status & USER_INTERVENTION) != 0) {
            words.add("needs attention");
        }
        if ((status & (DELETING | DELETED)) != 0) {
            words.add("deleted");
        }
        return words.isEmpty() ? "waiting" : String.join(", ", words);
    }

    /**
     * Follows {@code job} until it leaves the queue, or takes it out when the printer is plainly not taking it or does
     * not within the time allowed.
     */
    static Outcome follow(Queue queue, int job, LongSupplier nanos, Sleeper sleeper) throws InterruptedException {
        long start = nanos.getAsLong();
        long firstInLineSince = -1;
        while (true) {
            Optional<State> now = queue.state(job);
            if (now.isEmpty()) {
                return new Outcome.Taken();
            }
            State state = now.get();
            Verdict verdict = verdict(state);
            switch (verdict) {
                case TAKEN -> {
                    return new Outcome.Taken();
                }
                case REMOVED -> {
                    return new Outcome.NotTaken("the job was deleted from the queue", true, "");
                }
                case STUCK -> {
                    return takeOut(queue, job, "the printer is " + describe(state.status()));
                }
                case WAIT -> {
                }
            }
            long at = nanos.getAsLong();
            // Position 1 is next to print, or printing: from then on the printer has nothing else to do first.
            if (state.position() <= 1) {
                if (firstInLineSince < 0) {
                    firstInLineSince = at;
                }
                if (millis(at - firstInLineSince) >= FIRST_IN_LINE_MILLIS) {
                    return takeOut(queue, job, "the printer did not take the job in "
                            + FIRST_IN_LINE_MILLIS / 1000 + " s");
                }
            } else {
                firstInLineSince = -1;
            }
            if (millis(at - start) >= LONGEST_MILLIS) {
                return takeOut(queue, job, "the job waited " + LONGEST_MILLIS / 1000 + " s behind " + (state.position() - 1)
                        + " other job(s)");
            }
            sleeper.sleep(POLL_MILLIS);
        }
    }

    private static Outcome takeOut(Queue queue, int job, String why) {
        if (queue.delete(job)) {
            return new Outcome.NotTaken(why, true, "");
        }
        // It may have printed just now, which also leaves the queue.
        if (queue.state(job).isEmpty()) {
            return new Outcome.Taken();
        }
        return new Outcome.NotTaken(why, false, queue.lastError());
    }

    private static long millis(long nanos) {
        return nanos / 1_000_000;
    }

    /** Waits between two looks at the queue; a test's does not. */
    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }
}
