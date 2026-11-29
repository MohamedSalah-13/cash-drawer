package com.hamza.cashdrawer.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The drawer's job in a queue made up here: each look at it takes the next state and moves the clock on. */
class SpoolJobTest {

    private static final int JOB = 42;
    private static final SpoolJob.State SENDING = new SpoolJob.State(0x10, 1);

    private final FakeQueue queue = new FakeQueue();
    private long nanos;

    @Test
    void aJobThePrinterTakesIsAnOpening() throws Exception {
        queue.then(SENDING).then(SENDING).thenGone();
        assertInstanceOf(SpoolJob.Outcome.Taken.class, follow());
        assertTrue(queue.deleted.isEmpty());
    }

    @Test
    void aJobKeptAfterPrintingIsAnOpening() throws Exception {
        queue.then(new SpoolJob.State(SpoolJob.PRINTED, 1));
        assertInstanceOf(SpoolJob.Outcome.Taken.class, follow());
    }

    @Test
    void aPrinterThatIsOffHasItsJobTakenOutAtOnce() throws Exception {
        queue.then(new SpoolJob.State(SpoolJob.ERROR | SpoolJob.OFFLINE, 1));
        SpoolJob.Outcome.NotTaken failed = assertInstanceOf(SpoolJob.Outcome.NotTaken.class, follow());
        assertTrue(failed.removed());
        assertTrue(failed.why().contains("offline"), failed.why());
        assertEquals(List.of(JOB), queue.deleted);
        assertEquals(0, nanos, "no waiting when the spooler already says why");
    }

    @Test
    void aJobFirstInLineThatNeverLeavesIsTakenOutAfterItsTime() throws Exception {
        queue.always(SENDING);
        SpoolJob.Outcome.NotTaken failed = assertInstanceOf(SpoolJob.Outcome.NotTaken.class, follow());
        assertTrue(failed.removed());
        assertEquals(List.of(JOB), queue.deleted);
        assertEquals(SpoolJob.FIRST_IN_LINE_MILLIS, millis(), "taken out when its time first in line is up");
    }

    @Test
    void aJobBehindAReceiptWaitsForTheReceipt() throws Exception {
        // Two seconds behind a receipt, then the drawer's job is sent and printed: no refusal.
        for (int i = 0; i < 20; i++) {
            queue.then(new SpoolJob.State(0, 2));
        }
        queue.then(SENDING).thenGone();
        assertInstanceOf(SpoolJob.Outcome.Taken.class, follow());
    }

    @Test
    void aJobThatWaitsBehindOthersForEverIsTakenOutAtTheLongestWait() throws Exception {
        queue.always(new SpoolJob.State(0, 3));
        SpoolJob.Outcome.NotTaken failed = assertInstanceOf(SpoolJob.Outcome.NotTaken.class, follow());
        assertTrue(failed.why().contains("2 other job"), failed.why());
        assertEquals(SpoolJob.LONGEST_MILLIS, millis());
    }

    @Test
    void aJobThatCannotBeTakenOutIsSaidToBeStillThere() throws Exception {
        queue.always(new SpoolJob.State(SpoolJob.PAPER_OUT, 1));
        queue.refuseDelete = true;
        SpoolJob.Outcome.NotTaken failed = assertInstanceOf(SpoolJob.Outcome.NotTaken.class, follow());
        assertFalse(failed.removed(), "the caller must say the drawer may still open later");
        assertEquals("5 Access is denied.", failed.removeError());
    }

    @Test
    void aJobThatPrintedWhileItWasBeingTakenOutIsAnOpening() throws Exception {
        queue.then(new SpoolJob.State(SpoolJob.ERROR, 1)).thenGone();
        queue.refuseDelete = true;
        assertInstanceOf(SpoolJob.Outcome.Taken.class, follow());
    }

    @Test
    void theSpoolersWordsAreReadAsTheyMean() {
        assertEquals(SpoolJob.Verdict.TAKEN, SpoolJob.verdict(new SpoolJob.State(SpoolJob.COMPLETE, 1)));
        assertEquals(SpoolJob.Verdict.REMOVED, SpoolJob.verdict(new SpoolJob.State(SpoolJob.DELETING, 1)));
        assertEquals(SpoolJob.Verdict.STUCK, SpoolJob.verdict(new SpoolJob.State(SpoolJob.PAUSED, 1)));
        assertEquals(SpoolJob.Verdict.STUCK, SpoolJob.verdict(new SpoolJob.State(SpoolJob.USER_INTERVENTION, 1)));
        assertEquals(SpoolJob.Verdict.WAIT, SpoolJob.verdict(new SpoolJob.State(0x08, 1)), "still spooling");
        assertEquals("offline, out of paper", SpoolJob.describe(SpoolJob.OFFLINE | SpoolJob.PAPER_OUT));
    }

    @Test
    void aQueueWindowsHoldsIsRefusedBeforeAnythingIsSent() {
        assertTrue(SpoolerConnection.held(0x1, 0).contains("paused"));
        assertTrue(SpoolerConnection.held(0, 0x400).contains("offline"));
        assertNull(SpoolerConnection.held(0x80, 0), "a printer Windows only thinks offline is still tried");
    }

    private SpoolJob.Outcome follow() throws InterruptedException {
        return SpoolJob.follow(queue, JOB, () -> nanos, millis -> nanos += millis * 1_000_000);
    }

    private long millis() {
        return nanos / 1_000_000;
    }

    private static final class FakeQueue implements SpoolJob.Queue {
        private final Deque<Optional<SpoolJob.State>> states = new ArrayDeque<>();
        private SpoolJob.State always;
        final List<Integer> deleted = new ArrayList<>();
        boolean refuseDelete;

        FakeQueue then(SpoolJob.State state) {
            states.add(Optional.of(state));
            return this;
        }

        FakeQueue thenGone() {
            states.add(Optional.empty());
            return this;
        }

        void always(SpoolJob.State state) {
            always = state;
        }

        @Override
        public Optional<SpoolJob.State> state(int job) {
            if (!states.isEmpty()) {
                return states.poll();
            }
            return Optional.ofNullable(always);
        }

        @Override
        public boolean delete(int job) {
            if (refuseDelete) {
                return false;
            }
            deleted.add(job);
            always = null;
            states.clear();
            return true;
        }

        @Override
        public String lastError() {
            return "5 Access is denied.";
        }
    }
}
