package com.hamza.cashdrawer.core;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinError;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.platform.win32.WinNT.HANDLEByReference;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Watches one printer's queue in Windows and says each job another program adds to it - which is how a drawer opens
 * with every receipt of an accounting program that knows nothing of drawers.
 *
 * <p>The spooler is asked for each job's document name ({@code FindFirstPrinterChangeNotification} with
 * {@code JOB_NOTIFY_FIELD_DOCUMENT}), so a job is known by its id and told once, and the drawer's own job - named
 * {@link SpoolerConnection#DOCUMENT_NAME}, whichever process sent it - is never told: a drawer on the watched printer
 * would otherwise open itself for ever.
 *
 * <p>When the spooler says it dropped notifications, the watcher asks it again for the whole queue at once: until it
 * does, the spooler sends nothing more. A watch that ends on its own - the spooler restarted, the printer was removed
 * - says so to whoever started it, so that it can be started again; it never just stops.
 *
 * <p>Windows may take a minute and more to answer for a printer another computer shares, when that computer is off. The
 * caller is not held that long: it gets a watch that is not {@link #watching()} yet, and is told how that one went.
 */
public final class PrintWatcher implements AutoCloseable {

    /** A job added to the watched queue. */
    public record Job(int id, String document) {
    }

    private static final int PRINTER_CHANGE_ADD_JOB = 0x00000100;
    private static final int PRINTER_NOTIFY_INFO_DISCARDED = 0x01;
    private static final int PRINTER_NOTIFY_OPTIONS_REFRESH = 0x01;
    private static final short JOB_NOTIFY_TYPE = 0x01;
    private static final short JOB_NOTIFY_FIELD_DOCUMENT = 0x0D;
    private static final int WAIT_MILLIS = 400;
    private static final int REMEMBERED_JOBS = 256;
    /** Refreshes in a row the spooler may answer with "discarded" again before the watch gives up. */
    private static final int REFRESH_TRIES = 3;
    /** How long {@link #watch} waits for Windows to answer for the printer. */
    private static final long START_MILLIS = 10_000;

    private final String printer;
    private final Consumer<Job> added;
    private final Runnable began;
    private final Consumer<DrawerException> ended;
    /** Loaded on the watch's thread, where a spooler that cannot be loaded is a refusal like any other. */
    private final Supplier<SpoolerConnection.Winspool> spools;
    /** The watch's thread's own. */
    private SpoolerConnection.Winspool spool;
    private final Thread thread;
    private final Set<Integer> told = new LinkedHashSet<>();
    /**
     * The refusal {@link #watch} throws; empty when it returns a watch. Settled once, by whichever is first: the
     * watch's thread with Windows' answer, or the caller who waited long enough. What the thread brings after that goes
     * to {@link #began} or {@link #ended}, so that everything is said once.
     */
    private final CompletableFuture<Optional<DrawerException>> refusal = new CompletableFuture<>();
    private volatile boolean running = true;
    private volatile boolean watched;
    // Kept so the memory the spooler was handed outlives the calls that handed it.
    private Memory fields;
    private Memory type;
    private Memory options;
    private Memory refresh;

    /** {@code spools} and {@code startMillis} give Windows' own and {@link #START_MILLIS}, but for a test. */
    PrintWatcher(String printer, Consumer<Job> added, Runnable began, Consumer<DrawerException> ended,
                 Supplier<SpoolerConnection.Winspool> spools, long startMillis) throws DrawerException {
        this.printer = Objects.requireNonNull(printer, "printer").strip();
        this.added = Objects.requireNonNull(added, "added");
        this.began = Objects.requireNonNull(began, "began");
        this.ended = Objects.requireNonNull(ended, "ended");
        this.spools = Objects.requireNonNull(spools, "spools");
        if (this.printer.isEmpty()) {
            throw new DrawerException(DrawerException.Reason.NO_PRINTER, "");
        }
        if (!SpoolerConnection.isWindows()) {
            throw new DrawerException(DrawerException.Reason.NOT_WINDOWS, this.printer);
        }
        thread = new Thread(this::watch, "cash-drawer-print-watch");
        thread.setDaemon(true);
        thread.start();
        Optional<DrawerException> refused = waitForAnswer(startMillis);
        if (refused.isPresent()) {
            throw refused.get();
        }
    }

    private Optional<DrawerException> waitForAnswer(long millis) {
        try {
            return refusal.completeOnTimeout(Optional.empty(), millis, TimeUnit.MILLISECONDS).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            refusal.complete(Optional.empty());
            return refusal.join();
        } catch (ExecutionException e) {
            throw new IllegalStateException("settled with a refusal, never with an exception", e);
        }
    }

    /**
     * Starts watching {@code printer}. {@code added} is called on the watcher's own thread, once for each job another
     * program adds; refused where Windows has no such printer or will not report on it. When Windows does not answer
     * for the printer within ten seconds, the watch is returned without being {@link #watching()} yet.
     */
    public static PrintWatcher watch(String printer, Consumer<Job> added) throws DrawerException {
        return watch(printer, added, failure -> { });
    }

    /**
     * As {@link #watch(String, Consumer)}, and {@code ended} is told, on the watcher's thread, of every end this method
     * did not throw: the watch stopped on its own, or Windows refused the printer after this method had returned. It is
     * not told of {@link #close()}.
     */
    public static PrintWatcher watch(String printer, Consumer<Job> added, Consumer<DrawerException> ended)
            throws DrawerException {
        return watch(printer, added, () -> { }, ended);
    }

    /**
     * As {@link #watch(String, Consumer, Consumer)}, and {@code began} is told, on the watcher's thread, when Windows
     * answers for the printer after this method stopped waiting for it. The answer can come just as this method
     * returns: the caller may find the watch {@link #watching()} and be told {@code began} too, and should say it once.
     */
    public static PrintWatcher watch(String printer, Consumer<Job> added, Runnable began, Consumer<DrawerException> ended)
            throws DrawerException {
        return new PrintWatcher(printer, added, began, ended, () -> SpoolerConnection.Winspool.INSTANCE, START_MILLIS);
    }

    public String printer() {
        return printer;
    }

    /** Whether the printer is watched now: not while Windows has yet to answer for it, nor once the watch ended. */
    public boolean watching() {
        // The thread too: one that died of what nothing here foresaw watches nothing.
        return watched && running && thread.isAlive();
    }

    private void watch() {
        HANDLE printerHandle = null;
        HANDLE change = null;
        DrawerException failure = null;
        try {
            spool = spools.get();
            HANDLEByReference opened = new HANDLEByReference();
            if (!spool.OpenPrinterW(new WString(printer), opened, null)) {
                int error = Kernel32.INSTANCE.GetLastError();
                failure = new DrawerException(error == SpoolerConnection.ERROR_INVALID_PRINTER_NAME
                        ? DrawerException.Reason.PRINTER_NOT_FOUND : DrawerException.Reason.PRINTER_REFUSED,
                        printer, SpoolerConnection.describe(error));
                return;
            }
            printerHandle = opened.getValue();
            change = spool.FindFirstPrinterChangeNotification(printerHandle, PRINTER_CHANGE_ADD_JOB, 0, documentNames());
            if (change == null || WinBase.INVALID_HANDLE_VALUE.equals(change)) {
                failure = refused("FindFirstPrinterChangeNotification", Kernel32.INSTANCE.GetLastError());
                change = null;
                return;
            }
            watched = true;
            if (!refusal.complete(Optional.empty()) && running) {
                tell(began);
            }
            while (running) {
                int waited = Kernel32.INSTANCE.WaitForSingleObject(change, WAIT_MILLIS);
                if (waited == WinError.WAIT_TIMEOUT) {
                    continue;
                }
                if (waited != WinBase.WAIT_OBJECT_0) {
                    throw refused("WaitForSingleObject", Kernel32.INSTANCE.GetLastError());
                }
                if (!running) {
                    break;
                }
                if (!next(change, null)) {
                    refreshAll(change);
                }
            }
        } catch (DrawerException e) {
            failure = e;
        } catch (Throwable e) {
            failure = new DrawerException(DrawerException.Reason.PRINTER_REFUSED, printer, String.valueOf(e), e);
        } finally {
            if (change != null) {
                closeQuietly(spool::FindClosePrinterChangeNotification, change);
            }
            if (printerHandle != null) {
                closeQuietly(spool::ClosePrinter, printerHandle);
            }
            if (running && failure != null) {
                running = false;
                if (!refusal.complete(Optional.of(failure))) {
                    DrawerException end = failure;
                    tell(() -> ended.accept(end));
                }
            }
        }
    }

    /** Closes what the spooler handed out. One that will not close leaves nothing to do, and the end is still said. */
    private static void closeQuietly(Predicate<HANDLE> close, HANDLE handle) {
        try {
            close.test(handle);
        } catch (Throwable ignored) {
            // the watch ends either way
        }
    }

    private static void tell(Runnable listener) {
        try {
            listener.run();
        } catch (RuntimeException ignored) {
            // the listener reports its own failures
        }
    }

    /**
     * Reads one notification and tells its jobs. False when the spooler says it discarded some: then it sends
     * nothing more until it is asked for everything with {@code PRINTER_NOTIFY_OPTIONS_REFRESH}.
     */
    private boolean next(HANDLE change, Pointer asked) throws DrawerException {
        IntByReference what = new IntByReference();
        PointerByReference info = new PointerByReference();
        if (!spool.FindNextPrinterChangeNotification(change, what, asked, info)) {
            throw refused("FindNextPrinterChangeNotification", Kernel32.INSTANCE.GetLastError());
        }
        Pointer data = info.getValue();
        if (data == null) {
            return true;
        }
        try {
            if (discarded(data)) {
                return false;
            }
            for (Job job : jobs(data)) {
                tell(job);
            }
            return true;
        } finally {
            spool.FreePrinterNotifyInfo(data);
        }
    }

    /**
     * Asks for every job in the queue now. A receipt added while notifications were dropped is still there, unless it
     * printed already; it is told now. Jobs told before are known by their ids and not told again.
     */
    private void refreshAll(HANDLE change) throws DrawerException {
        for (int tries = 0; tries < REFRESH_TRIES; tries++) {
            if (next(change, refreshOptions())) {
                return;
            }
        }
        throw new DrawerException(DrawerException.Reason.PRINTER_REFUSED, printer,
                "the spooler kept discarding its notifications");
    }

    private DrawerException refused(String call, int error) {
        return new DrawerException(DrawerException.Reason.PRINTER_REFUSED, printer,
                call + " " + SpoolerConnection.describe(error));
    }

    private void tell(Job job) {
        if (!told.add(job.id())) {
            return;
        }
        if (told.size() > REMEMBERED_JOBS) {
            told.remove(told.iterator().next());
        }
        if (SpoolerConnection.DOCUMENT_NAME.equals(job.document())) {
            return;
        }
        try {
            added.accept(job);
        } catch (RuntimeException ignored) {
            // the listener reports its own failures; the watch must go on
        }
    }

    /** {@code PRINTER_NOTIFY_OPTIONS} asking for one field of each job: its document's name. */
    private Pointer documentNames() {
        if (options == null) {
            fields = new Memory(2);
            fields.setShort(0, JOB_NOTIFY_FIELD_DOCUMENT);
            type = notifyType(fields);
            options = notifyOptions(type, 0);
        }
        return options;
    }

    /** The same options with {@code PRINTER_NOTIFY_OPTIONS_REFRESH}: everything the queue holds now. */
    private Pointer refreshOptions() {
        documentNames();
        if (refresh == null) {
            refresh = notifyOptions(type, PRINTER_NOTIFY_OPTIONS_REFRESH);
        }
        return refresh;
    }

    /** {@code PRINTER_NOTIFY_OPTIONS_TYPE}: Type, Reserved0, Reserved1, Reserved2, Count, pFields. */
    private static Memory notifyType(Memory fields) {
        boolean wide = Native.POINTER_SIZE == 8;
        Memory type = new Memory(wide ? 24 : 20);
        type.clear();
        type.setShort(0, JOB_NOTIFY_TYPE);
        type.setInt(12, 1);
        type.setPointer(16, fields);
        return type;
    }

    /** {@code PRINTER_NOTIFY_OPTIONS}: Version, Flags, Count, pTypes. */
    static Memory notifyOptions(Pointer type, int flags) {
        boolean wide = Native.POINTER_SIZE == 8;
        Memory options = new Memory(wide ? 24 : 16);
        options.clear();
        options.setInt(0, 2);
        options.setInt(4, flags);
        options.setInt(8, 1);
        options.setPointer(wide ? 16 : 12, type);
        return options;
    }

    /** Whether a {@code PRINTER_NOTIFY_INFO} says the spooler dropped notifications. */
    static boolean discarded(Pointer info) {
        return (info.getInt(4) & PRINTER_NOTIFY_INFO_DISCARDED) != 0;
    }

    /**
     * The jobs a {@code PRINTER_NOTIFY_INFO} names with their documents. None when the spooler says it discarded what
     * it had: a job told without its name could be the drawer's own.
     */
    static List<Job> jobs(Pointer info) {
        return jobs(info, Native.POINTER_SIZE == 8);
    }

    static List<Job> jobs(Pointer info, boolean wide) {
        List<Job> jobs = new ArrayList<>();
        int count = info.getInt(8);
        if (discarded(info) || count <= 0 || count > 4096) {
            return jobs;
        }
        // PRINTER_NOTIFY_INFO_DATA: Type, Field, Reserved, Id, then a union of two numbers or a length and a buffer.
        long first = wide ? 16 : 12;
        long size = wide ? 32 : 20;
        long bufferOffset = wide ? 24 : 16;
        for (int i = 0; i < count; i++) {
            long at = first + i * size;
            if (info.getShort(at) != JOB_NOTIFY_TYPE || info.getShort(at + 2) != JOB_NOTIFY_FIELD_DOCUMENT) {
                continue;
            }
            int id = info.getInt(at + 8);
            Pointer name = info.getPointer(at + bufferOffset);
            jobs.add(new Job(id, name == null ? "" : name.getWideString(0)));
        }
        return jobs;
    }

    @Override
    public void close() {
        running = false;
        try {
            thread.join(3000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
