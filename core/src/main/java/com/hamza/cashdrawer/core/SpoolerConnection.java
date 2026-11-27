package com.hamza.cashdrawer.core;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.Kernel32Util;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.platform.win32.WinNT.HANDLEByReference;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;

import java.util.Objects;

/**
 * The drawer hung on a printer installed in Windows: the command written to the printer's queue as a raw job, through
 * the spooler's own {@code WritePrinter}.
 *
 * <p>This goes under the printer's driver, so it does not need the driver to offer a "cash drawer" option, and it works
 * where {@code javax.print} refuses raw bytes. A version-4 driver refuses the {@code RAW} data type and takes
 * {@code XPS_PASS} instead, so that one is tried second.
 */
public final class SpoolerConnection implements DrawerConnection {

    /** The name of the drawer's own job in the queue, by which a watcher of the queue knows it. */
    public static final String DOCUMENT_NAME = "Cash drawer";
    static final int ERROR_INVALID_PRINTER_NAME = 1801;
    private static final int ERROR_INVALID_DATATYPE = 1804;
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
            write(handle, command);
        } finally {
            Winspool.INSTANCE.ClosePrinter(handle);
        }
    }

    private void write(HANDLE handle, byte[] command) throws DrawerException {
        int error = 0;
        for (String dataType : DATA_TYPES) {
            DocInfo1 document = new DocInfo1(DOCUMENT_NAME, dataType);
            if (Winspool.INSTANCE.StartDocPrinterW(handle, 1, document) == 0) {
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
            return;
        }
        throw refused(error);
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
