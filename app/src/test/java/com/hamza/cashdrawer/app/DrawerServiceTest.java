package com.hamza.cashdrawer.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A request that waited its turn too long, behind an opening that was slow to fail, is not tried late. */
class DrawerServiceTest {

    @TempDir
    Path folder;

    private long now;

    @Test
    void aRequestThatWaitedItsTurnTooLongIsRefusedUntriedAndLogged() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"));
        DrawerService service = new DrawerService(log, () -> now);
        // Asked for at 0, and its turn came twelve seconds later: a receipt stuck in the printer held the one before.
        now = TimeUnit.SECONDS.toNanos(12);

        DrawerException refused = assertThrows(DrawerException.class,
                () -> service.open(DrawerConfig.unset(), DrawerService.REASON_PRINT, "INV-7", "", 0));

        // An unset drawer, tried, would have been refused for having no printer.
        assertEquals(DrawerException.Reason.BUSY, refused.reason());
        OpenLog.Entry entry = log.entries().getFirst();
        assertEquals(DrawerService.REASON_PRINT, entry.reason());
        assertEquals(OpenLog.FAILED, entry.result());
        assertTrue(entry.detail().startsWith("INV-7 - BUSY"), entry.detail());
        assertTrue(entry.detail().contains("waited 12 s"), entry.detail());
    }

    @Test
    void aRequestWaitsForTheOpeningBeforeItAndIsTriedWhenItsTurnComes() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"));
        DrawerService service = new DrawerService(log, () -> now);
        CountDownLatch held = new CountDownLatch(1);
        Thread earlier = new Thread(() -> {
            service.turn.lock();
            try {
                held.countDown();
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                service.turn.unlock();
            }
        });
        earlier.start();
        held.await();

        long started = System.nanoTime();
        DrawerException refused = assertThrows(DrawerException.class,
                () -> service.open(DrawerConfig.unset(), DrawerService.REASON_HTTP, "", "", 0));
        long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        earlier.join();

        assertEquals(DrawerException.Reason.NO_PRINTER, refused.reason());
        assertTrue(waited >= 200, "waited " + waited + " ms");
    }

    @Test
    void aRequestStillWaitingWhenItsTimeRunsOutIsRefusedUntried() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"));
        DrawerService service = new DrawerService(log, () -> now);
        // 200 ms of its five seconds left, and the opening before it takes longer.
        now = TimeUnit.MILLISECONDS.toNanos(DrawerService.LATEST_MILLIS - 200);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        Thread earlier = new Thread(() -> {
            service.turn.lock();
            try {
                held.countDown();
                done.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                service.turn.unlock();
            }
        });
        earlier.start();
        held.await();
        try {
            DrawerException refused = assertThrows(DrawerException.class,
                    () -> service.open(DrawerConfig.unset(), DrawerService.REASON_HTTP, "INV-9", "", 0));
            assertEquals(DrawerException.Reason.BUSY, refused.reason());
        } finally {
            done.countDown();
            earlier.join();
        }
        assertEquals(OpenLog.FAILED, log.entries().getFirst().result());
        assertTrue(log.entries().getFirst().detail().startsWith("INV-9 - BUSY"), log.entries().getFirst().detail());
    }

    @Test
    void aRequestThatRanLateAfterLookingAtTheClockIsRefusedWithTheTurnLeftFree() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"));
        // In time when it looked, then its thread ran late: past the five seconds when it had the turn.
        Queue<Long> clock = new ArrayDeque<>(List.of(TimeUnit.MILLISECONDS.toNanos(DrawerService.LATEST_MILLIS - 100),
                TimeUnit.MILLISECONDS.toNanos(DrawerService.LATEST_MILLIS + 900)));
        DrawerService service = new DrawerService(log, () -> clock.size() > 1 ? clock.poll() : clock.peek());

        DrawerException refused = assertThrows(DrawerException.class,
                () -> service.open(DrawerConfig.unset(), DrawerService.REASON_HTTP, "", "", 0));

        assertEquals(DrawerException.Reason.BUSY, refused.reason());
        assertFalse(service.turn.isLocked(), "the turn is left free");
    }

    @Test
    void aRequestWhoseTurnCameInTimeIsTried() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"));
        DrawerService service = new DrawerService(log, () -> now);
        now = TimeUnit.MILLISECONDS.toNanos(DrawerService.LATEST_MILLIS) - 1;

        DrawerException refused = assertThrows(DrawerException.class,
                () -> service.open(DrawerConfig.unset(), DrawerService.REASON_HOTKEY, "", "", 0));

        assertEquals(DrawerException.Reason.NO_PRINTER, refused.reason());
        assertEquals(OpenLog.FAILED, log.entries().getFirst().result());
    }
}
