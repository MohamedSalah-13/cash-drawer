package com.hamza.cashdrawer.core;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.platform.win32.WinNT.HANDLEByReference;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Watches one printer's queue in Windows and says each job another program adds to it - which is how a drawer opens
 * with every receipt of an accounting program that knows nothing of drawers.
 *
 * <p>The spooler is asked for each job's document name ({@code FindFirstPrinterChangeNotification} with
 * {@code JOB_NOTIFY_FIELD_DOCUMENT}), so a job is known by its id and told once, and the drawer's own job - named
 * {@link SpoolerConnection#DOCUMENT_NAME}, whichever process sent it - is never told: a drawer on the watched printer
 * would otherwise open itself for ever.
 */
public final class PrintWatcher implements AutoCloseable {

    /** A job added to the watched queue. */
    public record Job(int id, String document) {
    }

    private static final int PRINTER_CHANGE_ADD_JOB = 0x00000100;
    private static final int PRINTER_NOTIFY_INFO_DISCARDED = 0x01;
    private static final short JOB_NOTIFY_TYPE = 0x01;
    private static final short JOB_NOTIFY_FIELD_DOCUMENT = 0x0D;
    private static final int WAIT_MILLIS = 400;
    private static final int REMEMBERED_JOBS = 256;

    private final String printer;
    private final Consumer<Job> added;
    private final Thread thread;
    private final Set<Integer> told = new LinkedHashSet<>();
    private volatile boolean running = true;
    private volatile DrawerException failure;
    // Kept so the memory the spooler was handed outlives the call that handed it.
    private Memory fields;
    private Memory type;
    private Memory options;

    private PrintWatcher(String printer, Consumer<Job> added) throws DrawerException {
        this.printer = Objects.requireNonNull(printer, "printer").strip();
        this.added = Objects.requireNonNull(added, "added");
        if (this.printer.isEmpty()) {
            throw new DrawerException(DrawerException.Reason.NO_PRINTER, "");
        }
        if (!SpoolerConnection.isWindows()) {
            throw new DrawerException(DrawerException.Reason.NOT_WINDOWS, this.printer);
        }
        CountDownLatch started = new CountDownLatch(1);
        thread = new Thread(() -> watch(started), "cash-drawer-print-watch");
        thread.setDaemon(true);
        thread.start();
        try {
            started.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * Starts watching {@code printer}. {@code added} is called on the watcher's own thread, once for each job another
     * program adds; refused where Windows has no such printer or will not report on it.
     */
    public static PrintWatcher watch(String printer, Consumer<Job> added) throws DrawerException {
        return new PrintWatcher(printer, added);
    }

    public String printer() {
        return printer;
    }

    private void watch(CountDownLatch started) {
        SpoolerConnection.Winspool spool = SpoolerConnection.Winspool.INSTANCE;
        HANDLE printerHandle = null;
        HANDLE change = null;
        try {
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
                failure = new DrawerException(DrawerException.Reason.PRINTER_REFUSED, printer,
                        SpoolerConnection.describe(Kernel32.INSTANCE.GetLastError()));
                change = null;
                return;
            }
            started.countDown();
            while (running) {
                if (Kernel32.INSTANCE.WaitForSingleObject(change, WAIT_MILLIS) != WinBase.WAIT_OBJECT_0) {
                    continue;
                }
                IntByReference what = new IntByReference();
                PointerByReference info = new PointerByReference();
                if (!spool.FindNextPrinterChangeNotification(change, what, null, info)) {
                    continue;
                }
                Pointer data = info.getValue();
                if (data == null) {
                    continue;
                }
                try {
                    for (Job job : jobs(data)) {
                        tell(job);
                    }
                } finally {
                    spool.FreePrinterNotifyInfo(data);
                }
            }
        } catch (Throwable e) {
            if (failure == null) {
                failure = new DrawerException(DrawerException.Reason.PRINTER_REFUSED, printer, String.valueOf(e), e);
            }
        } finally {
            started.countDown();
            if (change != null) {
                spool.FindClosePrinterChangeNotification(change);
            }
            if (printerHandle != null) {
                spool.ClosePrinter(printerHandle);
            }
        }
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
        boolean wide = Native.POINTER_SIZE == 8;
        fields = new Memory(2);
        fields.setShort(0, JOB_NOTIFY_FIELD_DOCUMENT);
        // PRINTER_NOTIFY_OPTIONS_TYPE: Type, Reserved0, Reserved1, Reserved2, Count, pFields.
        type = new Memory(wide ? 24 : 20);
        type.clear();
        type.setShort(0, JOB_NOTIFY_TYPE);
        type.setInt(12, 1);
        type.setPointer(16, fields);
        // PRINTER_NOTIFY_OPTIONS: Version, Flags, Count, pTypes.
        options = new Memory(wide ? 24 : 16);
        options.clear();
        options.setInt(0, 2);
        options.setInt(8, 1);
        options.setPointer(wide ? 16 : 12, type);
        return options;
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
        int flags = info.getInt(4);
        int count = info.getInt(8);
        if ((flags & PRINTER_NOTIFY_INFO_DISCARDED) != 0 || count <= 0 || count > 4096) {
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
