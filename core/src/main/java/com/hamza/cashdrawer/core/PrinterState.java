package com.hamza.cashdrawer.core;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.platform.win32.WinNT.HANDLEByReference;
import com.sun.jna.platform.win32.Winspool.PRINTER_INFO_2;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What Windows knows of one printer, for a support report: its driver and the driver's version (4 refuses raw data of
 * the usual kind), its port, how many jobs wait, and what is wrong with it.
 */
public record PrinterState(String name, String driver, int driverVersion, String port, int jobs, int status,
                           int attributes) {

    private static final int WORK_OFFLINE = 0x00000400;
    private static final String[] STATUS = {"paused", "error", "deleting", "paper jam", "paper out", "manual feed",
            "paper problem", "offline", "i/o active", "busy", "printing", "output bin full", "not available", "waiting",
            "processing", "initializing", "warming up", "toner low", "no toner", "page punt", "user intervention",
            "out of memory", "door open", "server unknown", "power save"};

    /** The printer Windows has by that name; empty when it has none, or does not say. */
    public static Optional<PrinterState> of(String printer) {
        if (printer == null || printer.isBlank() || !SpoolerConnection.isWindows()) {
            return Optional.empty();
        }
        HANDLEByReference opened = new HANDLEByReference();
        if (!SpoolerConnection.Winspool.INSTANCE.OpenPrinterW(new WString(printer.strip()), opened, null)) {
            return Optional.empty();
        }
        HANDLE handle = opened.getValue();
        try {
            return SpoolerConnection.printerInfo(handle).map(info -> new PrinterState(printer.strip(),
                    text(info.pDriverName), driverVersion(handle), text(info.pPortName), info.cJobs, info.Status,
                    info.Attributes));
        } finally {
            SpoolerConnection.Winspool.INSTANCE.ClosePrinter(handle);
        }
    }

    /** The first field of {@code DRIVER_INFO_2}; 0 when Windows does not say. */
    private static int driverVersion(HANDLE handle) {
        try {
            IntByReference needed = new IntByReference();
            Drivers.INSTANCE.GetPrinterDriver(handle, null, 2, null, 0, needed);
            if (needed.getValue() <= 0) {
                return 0;
            }
            try (Memory info = new Memory(needed.getValue())) {
                return Drivers.INSTANCE.GetPrinterDriver(handle, null, 2, info, needed.getValue(), needed)
                        ? info.getInt(0) : 0;
            }
        } catch (RuntimeException | Error e) {
            return 0;
        }
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    /** What Windows says of the printer, in words; "ready" when nothing. */
    public String says() {
        List<String> words = new ArrayList<>();
        for (int bit = 0; bit < STATUS.length; bit++) {
            if ((status & (1 << bit)) != 0) {
                words.add(STATUS[bit]);
            }
        }
        if ((attributes & WORK_OFFLINE) != 0) {
            words.add("set to \"use printer offline\"");
        }
        return words.isEmpty() ? "ready" : String.join(", ", words);
    }

    interface Drivers extends StdCallLibrary {
        Drivers INSTANCE = SpoolerConnection.isWindows()
                ? Native.load("winspool.drv", Drivers.class, W32APIOptions.DEFAULT_OPTIONS) : null;

        boolean GetPrinterDriver(HANDLE handle, String environment, int level, Pointer info, int size, IntByReference needed);
    }
}
