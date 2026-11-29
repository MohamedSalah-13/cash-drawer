package com.hamza.cashdrawer.app;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Kernel32Util;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Adds bytes to the end of a file asking for nothing more than that. On Windows the file is opened with
 * {@code FILE_APPEND_DATA} alone, which a log the cashier may only add to permits; Java's own append asks for full
 * write access, which it does not.
 */
final class AppendOnly {

    private static final int FILE_APPEND_DATA = 0x0004;
    private static final int SYNCHRONIZE = 0x00100000;
    private static final int ERROR_SHARING_VIOLATION = 32;

    private AppendOnly() {
    }

    /**
     * The three calls of {@code kernel32} this needs. Bound on their own: JNA's whole {@code Kernel32} takes 90 ms to
     * bind, which every "CashDrawerCli open" would wait for.
     */
    interface Files32 extends StdCallLibrary {
        Files32 INSTANCE = isWindows() ? Native.load("kernel32", Files32.class, W32APIOptions.DEFAULT_OPTIONS) : null;

        WinNT.HANDLE CreateFile(String name, int access, int share, Pointer security, int creation, int flags,
                                WinNT.HANDLE template);

        boolean WriteFile(WinNT.HANDLE file, byte[] buffer, int length, IntByReference written, Pointer overlapped);

        boolean CloseHandle(WinNT.HANDLE handle);
    }

    /** Appends {@code bytes} to {@code file}, making it when it is not there. */
    static void append(Path file, byte[] bytes) throws IOException {
        if (!isWindows()) {
            Files.write(file, bytes, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return;
        }
        // Others may read and write it too: the program's own copy, a tray program and a command at once. Excel, which
        // shares only reading, keeps this open from succeeding - which is what the caller is told.
        WinNT.HANDLE handle = Files32.INSTANCE.CreateFile(file.toString(), FILE_APPEND_DATA | SYNCHRONIZE,
                WinNT.FILE_SHARE_READ | WinNT.FILE_SHARE_WRITE, null, WinNT.OPEN_ALWAYS, WinNT.FILE_ATTRIBUTE_NORMAL,
                null);
        if (handle == null || WinBase.INVALID_HANDLE_VALUE.equals(handle)) {
            throw failure("open", file);
        }
        try {
            IntByReference written = new IntByReference();
            if (!Files32.INSTANCE.WriteFile(handle, bytes, bytes.length, written, null)
                    || written.getValue() != bytes.length) {
                throw failure("write", file);
            }
        } finally {
            Files32.INSTANCE.CloseHandle(handle);
        }
    }

    private static IOException failure(String what, Path file) {
        int error = Native.getLastError();
        String why = error == ERROR_SHARING_VIOLATION ? "another program has it open" : Kernel32Util.formatMessage(error).strip();
        return new IOException("Could not " + what + " " + file + " to add to it: " + why);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }
}
