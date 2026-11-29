package com.hamza.cashdrawer.core;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.Kernel32Util;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.platform.win32.WinNT.HANDLEByReference;
import com.sun.jna.platform.win32.Winspool.JOB_INFO_1;
import com.sun.jna.platform.win32.Winspool.PRINTER_INFO_2;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;

import java.util.Objects;
import java.util.Optional;

/**
 * The drawer hung on a printer installed in Windows: the command written to the printer's queue as a raw job, through
 * the spooler's own {@code WritePrinter}.
 *
 * <p>This goes under the printer's driver, so it does not need the driver to offer a "cash drawer" option, and it works
 * where {@code javax.print} refuses raw bytes. A version-4 driver refuses the {@code RAW} data type and takes
 * {@code XPS_PASS} instead, so that one is tried second.
 *
 * <p>A job in the queue is not yet an open drawer: a printer that is off keeps it, and prints it - opening the drawer -
 * whenever it comes back. So a paused queue is refused before anything is sent, and the job is followed until the
 * printer takes it; one the printer does not take is taken out of the queue again (see {@link SpoolJob}).
 */
public final class SpoolerConnection implements DrawerConnection {

    /** The name of the drawer's own job in the queue, by which a watcher of the queue knows it. */
    public static final String DOCUMENT_NAME = "Cash drawer";
    static final int ERROR_INVALID_PRINTER_NAME = 1801;
    private static final int ERROR_INVALID_PARAMETER = 87;
    private static final int ERROR_INSUFFICIENT_BUFFER = 122;
    private static final int ERROR_INVALID_DATATYPE = 1804;
    private static final int PRINTER_STATUS_PAUSED = 0x00000001;
    private static final int PRINTER_ATTRIBUTE_WORK_OFFLINE = 0x00000400;
    private static final int JOB_CONTROL_DELETE = 5;
    private static final String[] DATA_TYPES = {"RAW", "XPS_PASS"};

    private final String printer;

    public SpoolerConnection(String printer) {
        this.printer = Objects.requireNonNull(printer, "printer").strip();
    }

    @Override
    public void send(byte[] command) throws DrawerException {
        if (printer.isEmpty()) {
            throw new DrawerException(DrawerException.Reason.NO_PRINTER, "");
        }
        if (!isWindows()) {
            throw new DrawerException(DrawerException.Reason.NOT_WINDOWS, printer);
        }
        HANDLEByReference opened = new HANDLEByReference();
        if (!Winspool.INSTANCE.OpenPrinterW(new WString(printer), opened, null)) {
            int error = Kernel32.INSTANCE.GetLastError();
            throw new DrawerException(error == ERROR_INVALID_PRINTER_NAME
                    ? DrawerException.Reason.PRINTER_NOT_FOUND : DrawerException.Reason.PRINTER_REFUSED,
                    printer, describe(error));
        }
        HANDLE handle = opened.getValue();
        try {
            refuseHeld(handle);
            int job = write(handle, command);
            follow(handle, job);
        } finally {
            Winspool.INSTANCE.ClosePrinter(handle);
        }
    }

    /** A queue Windows itself holds - paused, or set to "use printer offline" - would keep the job: nothing is sent. */
    private void refuseHeld(HANDLE handle) throws DrawerException {
        Optional<PRINTER_INFO_2> info = printerInfo(handle);
        if (info.isEmpty()) {
            return;
        }
        String held = held(info.get().Status, info.get().Attributes);
        if (held != null) {
            throw new DrawerException(DrawerException.Reason.PRINTER_NOT_READY, printer, held + "; nothing was sent");
        }
    }

    /** Why Windows holds every job of a printer in this state; null when it does not. */
    static String held(int status, int attributes) {
        if ((status & PRINTER_STATUS_PAUSED) != 0) {
            return "the printer is paused in Windows";
        }
        if ((attributes & PRINTER_ATTRIBUTE_WORK_OFFLINE) != 0) {
            return "the printer is set to \"use printer offline\" in Windows";
        }
        return null;
    }

    /** The printer's {@code PRINTER_INFO_2}; empty when Windows does not say, which is no reason to refuse. */
    private static Optional<PRINTER_INFO_2> printerInfo(HANDLE handle) {
        try {
            IntByReference needed = new IntByReference();
            Jobs.INSTANCE.GetPrinter(handle, 2, null, 0, needed);
            if (needed.getValue() <= 0) {
                return Optional.empty();
            }
            PRINTER_INFO_2 info = new PRINTER_INFO_2(needed.getValue());
            if (!Jobs.INSTANCE.GetPrinter(handle, 2, info.getPointer(), needed.getValue(), needed)) {
                return Optional.empty();
            }
            info.read();
            return Optional.of(info);
        } catch (RuntimeException | Error e) {
            return Optional.empty();
        }
    }

    /** Writes the command as one job; answers the job's id. */
    private int write(HANDLE handle, byte[] command) throws DrawerException {
        int error = 0;
        for (String dataType : DATA_TYPES) {
            DocInfo1 document = new DocInfo1(DOCUMENT_NAME, dataType);
            int job = Winspool.INSTANCE.StartDocPrinterW(handle, 1, document);
            if (job == 0) {
                error = Kernel32.INSTANCE.GetLastError();
                if (error == ERROR_INVALID_DATATYPE) {
                    continue;
                }
                throw refused(error);
            }
            try {
                if (!Winspool.INSTANCE.StartPagePrinter(handle)) {
                    throw refused(Kernel32.INSTANCE.GetLastError());
                }
                IntByReference written = new IntByReference();
                boolean sent = Winspool.INSTANCE.WritePrinter(handle, command, command.length, written);
                int writeError = sent ? 0 : Kernel32.INSTANCE.GetLastError();
                Winspool.INSTANCE.EndPagePrinter(handle);
                if (!sent || written.getValue() != command.length) {
                    throw refused(writeError);
                }
            } finally {
                Winspool.INSTANCE.EndDocPrinter(handle);
            }
            return job;
        }
        throw refused(error);
    }

    /** Waits for the printer to take the job; a job it does not take is taken out of the queue and refused. */
    private void follow(HANDLE handle, int job) throws DrawerException {
        SpoolJob.Outcome outcome;
        try {
            outcome = SpoolJob.follow(new SpoolerQueue(handle), job, System::nanoTime, Thread::sleep);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (outcome instanceof SpoolJob.Outcome.NotTaken notTaken) {
            String detail = notTaken.why() + (notTaken.removed() ? "; the job was removed from the queue"
                    : "; the job could not be removed (" + notTaken.removeError() + ") and may still open the drawer later");
            throw new DrawerException(DrawerException.Reason.PRINTER_NOT_READY, printer, detail);
        }
    }

    /** The real queue, through the printer's open handle. */
    private static final class SpoolerQueue implements SpoolJob.Queue {
        private final HANDLE handle;
        private int lastError;

        SpoolerQueue(HANDLE handle) {
            this.handle = handle;
        }

        @Override
        public Optional<SpoolJob.State> state(int job) {
            IntByReference needed = new IntByReference();
            boolean answered = Jobs.INSTANCE.GetJob(handle, job, 1, null, 0, needed);
            lastError = answered ? 0 : Kernel32.INSTANCE.GetLastError();
            if (needed.getValue() <= 0 || (!answered && lastError != ERROR_INSUFFICIENT_BUFFER)) {
                // ERROR_INVALID_PARAMETER: no such job any more - it printed. A job the spooler will not describe is
                // read the same way, as before this follow-up existed: the opening is not refused on a guess.
                return Optional.empty();
            }
            JOB_INFO_1 info = new JOB_INFO_1(needed.getValue());
            if (!Jobs.INSTANCE.GetJob(handle, job, 1, info.getPointer(), needed.getValue(), needed)) {
                lastError = Kernel32.INSTANCE.GetLastError();
                return Optional.empty();
            }
            info.read();
            return Optional.of(new SpoolJob.State(info.Status, info.Position));
        }

        @Override
        public boolean delete(int job) {
            if (Jobs.INSTANCE.SetJob(handle, job, 0, null, JOB_CONTROL_DELETE)) {
                return true;
            }
            lastError = Kernel32.INSTANCE.GetLastError();
            return false;
        }

        @Override
        public String lastError() {
            return describe(lastError == ERROR_INVALID_PARAMETER ? 0 : lastError);
        }
    }

    private DrawerException refused(int error) {
        return new DrawerException(DrawerException.Reason.PRINTER_REFUSED, printer, describe(error));
    }

    static String describe(int error) {
        if (error == 0) {
            return "";
        }
        try {
            return error + " " + Kernel32Util.formatMessage(error).strip();
        } catch (RuntimeException e) {
            return String.valueOf(error);
        }
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    /** The part of {@code winspool.drv} a raw job needs. */
    interface Winspool extends StdCallLibrary {
        Winspool INSTANCE = isWindows() ? Native.load("winspool.drv", Winspool.class) : null;

        boolean OpenPrinterW(WString name, HANDLEByReference handle, Pointer defaults);

        int StartDocPrinterW(HANDLE handle, int level, DocInfo1 document);

        boolean StartPagePrinter(HANDLE handle);

        boolean WritePrinter(HANDLE handle, byte[] buffer, int length, IntByReference written);

        boolean EndPagePrinter(HANDLE handle);

        boolean EndDocPrinter(HANDLE handle);

        boolean ClosePrinter(HANDLE handle);

        HANDLE FindFirstPrinterChangeNotification(HANDLE printer, int filter, int options, Pointer notifyOptions);

        boolean FindNextPrinterChangeNotification(HANDLE change, IntByReference what, Pointer notifyOptions,
                                                  PointerByReference info);

        boolean FindClosePrinterChangeNotification(HANDLE change);

        boolean FreePrinterNotifyInfo(Pointer info);
    }

    /**
     * The calls that read a printer's and a job's state, with the Unicode names and strings JNA's own structures
     * ({@link JOB_INFO_1}, {@link PRINTER_INFO_2}) are read with.
     */
    interface Jobs extends StdCallLibrary {
        Jobs INSTANCE = isWindows() ? Native.load("winspool.drv", Jobs.class, W32APIOptions.DEFAULT_OPTIONS) : null;

        boolean GetJob(HANDLE handle, int job, int level, Pointer info, int size, IntByReference needed);

        boolean SetJob(HANDLE handle, int job, int level, Pointer info, int command);

        boolean GetPrinter(HANDLE handle, int level, Pointer info, int size, IntByReference needed);
    }

    /** {@code DOC_INFO_1W}. */
    @Structure.FieldOrder({"pDocName", "pOutputFile", "pDatatype"})
    public static class DocInfo1 extends Structure {
        public WString pDocName;
        public WString pOutputFile;
        public WString pDatatype;

        public DocInfo1() {
        }

        DocInfo1(String name, String dataType) {
            this.pDocName = new WString(name);
            this.pDatatype = new WString(dataType);
        }
    }
}
