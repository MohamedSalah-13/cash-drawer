package com.hamza.cashdrawer.core;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.platform.win32.WinNT.HANDLEByReference;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrintWatcherTest {

    private static final short JOB = 1;
    private static final short DOCUMENT = 0x0D;
    private final List<Memory> kept = new ArrayList<>();

    @Test
    void theJobsOfANotificationAreReadWithTheirDocuments() {
        Memory info = info(0, entry(JOB, DOCUMENT, 41, "Receipt 1007"), entry(JOB, (short) 0x0A, 41, "ignored"),
                entry(JOB, DOCUMENT, 42, SpoolerConnection.DOCUMENT_NAME));
        assertEquals(List.of(new PrintWatcher.Job(41, "Receipt 1007"),
                new PrintWatcher.Job(42, SpoolerConnection.DOCUMENT_NAME)), PrintWatcher.jobs(info));
    }

    @Test
    void aNotificationTheSpoolerDiscardedNamesNoJob() {
        assertTrue(PrintWatcher.jobs(info(1, entry(JOB, DOCUMENT, 7, "x"))).isEmpty());
        assertTrue(PrintWatcher.jobs(info(0)).isEmpty());
    }

    @Test
    void theSpoolersDiscardedFlagIsRead() {
        assertTrue(PrintWatcher.discarded(info(1, entry(JOB, DOCUMENT, 7, "x"))));
        assertTrue(!PrintWatcher.discarded(info(0, entry(JOB, DOCUMENT, 7, "x"))));
    }

    @Test
    void theRefreshAskedForAfterADiscardCarriesItsFlagAndTheSameFields() {
        Memory type = new Memory(24);
        Memory plain = PrintWatcher.notifyOptions(type, 0);
        Memory refresh = PrintWatcher.notifyOptions(type, 1);
        assertEquals(2, refresh.getInt(0), "PRINTER_NOTIFY_OPTIONS version");
        assertEquals(0, plain.getInt(4));
        assertEquals(1, refresh.getInt(4), "PRINTER_NOTIFY_OPTIONS_REFRESH");
        assertEquals(1, refresh.getInt(8), "one type of field asked for");
        long types = Native.POINTER_SIZE == 8 ? 16 : 12;
        assertEquals(type, refresh.getPointer(types));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aWatchOfARealPrinterRunsUntilClosedAndClosingIsNotAnEnd() throws Exception {
        List<String> printers = Printers.names();
        org.junit.jupiter.api.Assumptions.assumeFalse(printers.isEmpty(), "this computer has no printer to watch");
        List<DrawerException> ends = new ArrayList<>();
        PrintWatcher watcher = PrintWatcher.watch(printers.getFirst(), job -> { }, ends::add);
        assertTrue(watcher.watching());
        watcher.close();
        assertTrue(!watcher.watching(), "the watch stopped");
        assertTrue(ends.isEmpty(), "a watch that was closed did not end on its own");
    }

    @Test
    void aPrinterNobodyNamedIsNotWatched() {
        assertEquals(DrawerException.Reason.NO_PRINTER,
                assertThrows(DrawerException.class, () -> PrintWatcher.watch(" ", job -> { })).reason());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aPrinterWindowsDoesNotHaveIsNotWatched() {
        assertEquals(DrawerException.Reason.PRINTER_NOT_FOUND,
                assertThrows(DrawerException.class, () -> PrintWatcher.watch("no such printer 7f3a", job -> { })).reason());
    }

    // ---- a printer Windows is slow to answer for ----

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aRefusalThatComesAfterTheWaitIsToldOnce() throws Exception {
        SlowSpooler spooler = new SlowSpooler(false);
        Heard heard = new Heard();
        PrintWatcher watcher = heard.watch(spooler, 50);
        assertFalse(watcher.watching(), "Windows has not answered yet: nothing is watched");
        assertEquals(List.of(), heard.all());

        spooler.answer.countDown();
        assertEquals("ended PRINTER_REFUSED", heard.next());
        assertFalse(watcher.watching());
        watcher.close();
        assertEquals(List.of(), heard.all(), "said once");
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aWatchThatBeginsAfterTheWaitIsToldAndRuns() throws Exception {
        SlowSpooler spooler = new SlowSpooler(true);
        Heard heard = new Heard();
        PrintWatcher watcher = heard.watch(spooler, 50);
        assertFalse(watcher.watching());

        spooler.answer.countDown();
        assertEquals("began", heard.next());
        assertTrue(watcher.watching());

        spooler.notifyAndFail();
        assertEquals("ended PRINTER_REFUSED", heard.next(), "and its end is told, as any watch's");
        assertFalse(watcher.watching());
        watcher.close();
        assertEquals(List.of(), heard.all());
        assertTrue(spooler.closed.containsAll(List.of("change", "printer")), "nothing is left open in the spooler");
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void anAnswerInTimeIsThrownOrReturnedAndNotTold() throws Exception {
        SlowSpooler refuses = new SlowSpooler(false);
        refuses.answer.countDown();
        Heard heard = new Heard();
        assertEquals(DrawerException.Reason.PRINTER_REFUSED,
                assertThrows(DrawerException.class, () -> heard.watch(refuses, 10_000)).reason());

        SlowSpooler opens = new SlowSpooler(true);
        opens.answer.countDown();
        PrintWatcher watcher = heard.watch(opens, 10_000);
        assertTrue(watcher.watching());
        watcher.close();
        assertFalse(watcher.watching());
        assertEquals(List.of(), heard.all());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aWatchClosedBeforeWindowsAnsweredNeverBegins() throws Exception {
        SlowSpooler spooler = new SlowSpooler(true);
        Heard heard = new Heard();
        PrintWatcher watcher = heard.watch(spooler, 50);
        // The answer comes while close() waits for the watch's thread.
        CompletableFuture.delayedExecutor(200, TimeUnit.MILLISECONDS).execute(spooler.answer::countDown);
        watcher.close();
        assertFalse(watcher.watching());
        assertEquals(List.of(), heard.all(), "neither begun nor ended: it was closed");
        assertTrue(spooler.closed.containsAll(List.of("change", "printer")));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void anInterruptedCallerIsNotHeldByASlowPrinter() throws Exception {
        SlowSpooler spooler = new SlowSpooler(false);
        Heard heard = new Heard();
        Thread.currentThread().interrupt();
        PrintWatcher watcher = heard.watch(spooler, 60_000);
        assertTrue(Thread.interrupted(), "the interrupt is kept for the caller");
        assertFalse(watcher.watching());
        spooler.answer.countDown();
        assertEquals("ended PRINTER_REFUSED", heard.next());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aSpoolerThatCannotBeLoadedIsARefusal() {
        Heard heard = new Heard();
        DrawerException refused = assertThrows(DrawerException.class, () -> heard.watch(() -> {
            throw new UnsatisfiedLinkError("Could not find JNA native support");
        }, 10_000), "the caller is told as of any refusal, and not by an error of its own");
        assertEquals(DrawerException.Reason.PRINTER_REFUSED, refused.reason());
        assertEquals(List.of(), heard.all());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aHandleThatWillNotCloseDoesNotHideTheEnd() throws Exception {
        SlowSpooler spooler = new SlowSpooler(true);
        spooler.closeFails = true;
        Heard heard = new Heard();
        PrintWatcher watcher = heard.watch(spooler, 50);
        spooler.answer.countDown();
        assertEquals("began", heard.next());

        spooler.notifyAndFail();
        assertEquals("ended PRINTER_REFUSED", heard.next());
        assertFalse(watcher.watching());
        assertTrue(spooler.closed.contains("printer"), "the printer is closed after the change that would not");
    }

    /** What a watch's two listeners were told, in order. */
    private static final class Heard {
        private final BlockingQueue<String> told = new LinkedBlockingQueue<>();

        PrintWatcher watch(SlowSpooler spooler, long startMillis) throws DrawerException {
            return watch(() -> spooler, startMillis);
        }

        PrintWatcher watch(Supplier<SpoolerConnection.Winspool> spools, long startMillis) throws DrawerException {
            return new PrintWatcher("slow", job -> told.add("job " + job.id()), () -> told.add("began"),
                    end -> told.add("ended " + end.reason()), spools, startMillis);
        }

        String next() throws InterruptedException {
            return told.poll(10, TimeUnit.SECONDS);
        }

        List<String> all() {
            return List.copyOf(told);
        }
    }

    /**
     * A spooler that answers for its printer only when it is let to, as one that asks a computer that is off. What it
     * hands out to wait on is a real event, since the watch waits with Windows' own call.
     */
    private static final class SlowSpooler implements SpoolerConnection.Winspool {
        final CountDownLatch answer = new CountDownLatch(1);
        final List<String> closed = new CopyOnWriteArrayList<>();
        private final HANDLE event = Kernel32.INSTANCE.CreateEvent(null, false, false, null);
        private final boolean opens;
        /** Whether the change it handed out refuses to be closed, after it was. */
        volatile boolean closeFails;

        SlowSpooler(boolean opens) {
            this.opens = opens;
        }

        /** Wakes the watch for a notification it then cannot read, as when the spooler restarts. */
        void notifyAndFail() {
            Kernel32.INSTANCE.SetEvent(event);
        }

        @Override
        public boolean OpenPrinterW(WString name, HANDLEByReference handle, Pointer defaults) {
            try {
                answer.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            handle.setValue(new HANDLE(Pointer.createConstant(1)));
            return opens;
        }

        @Override
        public HANDLE FindFirstPrinterChangeNotification(HANDLE printer, int filter, int options, Pointer notifyOptions) {
            return event;
        }

        @Override
        public boolean FindNextPrinterChangeNotification(HANDLE change, IntByReference what, Pointer notifyOptions,
                                                         PointerByReference info) {
            return false;
        }

        @Override
        public boolean FindClosePrinterChangeNotification(HANDLE change) {
            closed.add("change");
            boolean done = Kernel32.INSTANCE.CloseHandle(change);
            if (closeFails) {
                throw new IllegalStateException("the spooler failed to close the change");
            }
            return done;
        }

        @Override
        public boolean ClosePrinter(HANDLE handle) {
            closed.add("printer");
            return true;
        }

        @Override
        public boolean FreePrinterNotifyInfo(Pointer info) {
            return true;
        }

        @Override
        public int StartDocPrinterW(HANDLE handle, int level, SpoolerConnection.DocInfo1 document) {
            throw new UnsupportedOperationException("a watch prints nothing");
        }

        @Override
        public boolean StartPagePrinter(HANDLE handle) {
            throw new UnsupportedOperationException("a watch prints nothing");
        }

        @Override
        public boolean WritePrinter(HANDLE handle, byte[] buffer, int length, IntByReference written) {
            throw new UnsupportedOperationException("a watch prints nothing");
        }

        @Override
        public boolean EndPagePrinter(HANDLE handle) {
            throw new UnsupportedOperationException("a watch prints nothing");
        }

        @Override
        public boolean EndDocPrinter(HANDLE handle) {
            throw new UnsupportedOperationException("a watch prints nothing");
        }
    }

    private record Entry(short type, short field, int id, String text) {
    }

    private static Entry entry(short type, short field, int id, String text) {
        return new Entry(type, field, id, text);
    }

    /** A PRINTER_NOTIFY_INFO as this process's Windows lays it out. */
    private Memory info(int flags, Entry... entries) {
        boolean wide = Native.POINTER_SIZE == 8;
        long first = wide ? 16 : 12;
        long size = wide ? 32 : 20;
        Memory info = new Memory(first + Math.max(1, entries.length) * size);
        info.clear();
        info.setInt(0, 2);
        info.setInt(4, flags);
        info.setInt(8, entries.length);
        for (int i = 0; i < entries.length; i++) {
            long at = first + i * size;
            Memory text = new Memory((entries[i].text().length() + 1) * 2L);
            text.setWideString(0, entries[i].text());
            kept.add(text);
            info.setShort(at, entries[i].type());
            info.setShort(at + 2, entries[i].field());
            info.setInt(at + 8, entries[i].id());
            info.setInt(at + (wide ? 16 : 12), (int) text.size());
            info.setPointer(at + (wide ? 24 : 16), text);
        }
        return info;
    }
}
