package com.hamza.cashdrawer.app;

import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.Kernel32Util;
import com.sun.jna.platform.win32.Shell32;
import com.sun.jna.platform.win32.ShellAPI;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.ptr.IntByReference;

import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Runs this program again as a Windows administrator, for the one thing a cashier may not do: change the settings.
 * Windows asks first (UAC) - for the administrator's password, when the person at the till uses a standard account.
 */
final class AsAdministrator {

    private static final int SEE_MASK_NOCLOSEPROCESS = 0x00000040;
    private static final int ERROR_CANCELLED = 1223;

    /** The person at the computer said no, or gave no administrator's password. */
    static final class Declined extends IOException {
        Declined() {
            super("Windows was not given an administrator");
        }
    }

    private AsAdministrator() {
    }

    /**
     * Runs the launcher this program was started from with {@code arguments}, as an administrator, and answers its exit
     * code once it ends. Not on the JavaFX thread: it waits for the person and for the program.
     */
    static int run(List<String> arguments) throws IOException {
        // Set by the launcher jpackage makes; absent when run from the jar, where the folder is the developer's own.
        String launcher = System.getProperty("jpackage.app-path");
        if (launcher == null || launcher.isBlank()) {
            throw new IOException("Only an installed copy can ask Windows for an administrator");
        }
        ShellAPI.SHELLEXECUTEINFO run = new ShellAPI.SHELLEXECUTEINFO();
        run.fMask = SEE_MASK_NOCLOSEPROCESS;
        run.lpVerb = "runas";
        run.lpFile = launcher;
        run.lpParameters = arguments.stream().map(AsAdministrator::quoted).collect(Collectors.joining(" "));
        run.nShow = WinUser.SW_HIDE;
        if (!Shell32.INSTANCE.ShellExecuteEx(run)) {
            int error = Kernel32.INSTANCE.GetLastError();
            if (error == ERROR_CANCELLED) {
                throw new Declined();
            }
            throw new IOException(Kernel32Util.formatMessage(error).strip());
        }
        try {
            Kernel32.INSTANCE.WaitForSingleObject(run.hProcess, WinBase.INFINITE);
            IntByReference code = new IntByReference();
            if (!Kernel32.INSTANCE.GetExitCodeProcess(run.hProcess, code)) {
                throw new IOException(Kernel32Util.formatMessage(Kernel32.INSTANCE.GetLastError()).strip());
            }
            return code.getValue();
        } finally {
            Kernel32.INSTANCE.CloseHandle(run.hProcess);
        }
    }

    /** One argument as Windows' command line reads it back. */
    static String quoted(String argument) {
        if (!argument.isEmpty() && argument.chars().noneMatch(c -> c == ' ' || c == '\t' || c == '"')) {
            return argument;
        }
        StringBuilder text = new StringBuilder("\"");
        int backslashes = 0;
        for (char c : argument.toCharArray()) {
            if (c == '\\') {
                backslashes++;
                continue;
            }
            text.append("\\".repeat(c == '"' ? backslashes * 2 + 1 : backslashes)).append(c);
            backslashes = 0;
        }
        return text.append("\\".repeat(backslashes * 2)).append('"').toString();
    }
}
