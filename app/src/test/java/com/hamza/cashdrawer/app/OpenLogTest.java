package com.hamza.cashdrawer.app;

import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinNT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenLogTest {

    @TempDir
    Path folder;

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void anOpeningWhileExcelHoldsTheLogWaitsAndIsWrittenInOrderOnceItLetsGo() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"));
        log.record("first", true, "");

        // What Excel does with a file it opened: others may read it, nobody may write it.
        WinNT.HANDLE excel = Kernel32.INSTANCE.CreateFile(log.file().toString(), WinNT.GENERIC_READ,
                WinNT.FILE_SHARE_READ, null, WinNT.OPEN_EXISTING, WinNT.FILE_ATTRIBUTE_NORMAL, null);
        assertNotEquals(WinBase.INVALID_HANDLE_VALUE, excel);
        try {
            log.record("while Excel has it", true, "");
            log.record("and again", false, "PRINTER_NOT_READY");
            assertEquals(List.of("first"), reasons(log.file()), "the log itself is not touched while held");
            assertEquals(2, Files.readAllLines(log.pendingFile()).size(), "the two openings wait beside it");
        } finally {
            Kernel32.INSTANCE.CloseHandle(excel);
        }

        log.record("after", true, "");
        assertEquals(List.of("first", "while Excel has it", "and again", "after"), reasons(log.file()));
        assertEquals(0, Files.size(log.pendingFile()), "nothing waits once it is all written");
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void theCopyAPersonOpensHasTheWaitingOpeningsTooAndLeavesTheLogFree() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"));
        log.record("first", true, "");
        WinNT.HANDLE excel = Kernel32.INSTANCE.CreateFile(log.file().toString(), WinNT.GENERIC_READ,
                WinNT.FILE_SHARE_READ, null, WinNT.OPEN_EXISTING, WinNT.FILE_ATTRIBUTE_NORMAL, null);
        try {
            log.record("waiting", true, "");
            Path copy = log.copyForReading(folder.resolve("copies")).orElseThrow();
            assertEquals(List.of("first", "waiting"), reasons(copy));
            assertTrue(copy.getFileName().toString().startsWith("openings "), copy.toString());
            assertNotEquals(log.file(), copy);
        } finally {
            Kernel32.INSTANCE.CloseHandle(excel);
        }
    }

    @Test
    void aLogThatCannotBeWrittenAtAllKeepsItsLinesWaiting() throws Exception {
        // A folder where the log should be: no system lets a line be appended to it.
        Path log = Files.createDirectories(folder.resolve("openings.csv"));
        OpenLog openings = new OpenLog(log);
        openings.record("kept", true, "");
        assertEquals(1, Files.readAllLines(openings.pendingFile()).size());

        Files.delete(log);
        openings.flush();
        assertEquals(List.of("kept"), reasons(log));
        assertEquals(0, Files.size(openings.pendingFile()));
    }

    @Test
    void aNewLogStartsWithItsHeaderForExcel() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"));
        log.record("tray", true, "");
        String text = Files.readString(log.file(), StandardCharsets.UTF_8);
        assertTrue(text.startsWith("﻿time,reason,user,result,detail"), text);
    }

    @Test
    void theInstallersEmptyLogGetsItsHeaderWithTheFirstLine() throws Exception {
        OpenLog log = new OpenLog(Files.createFile(folder.resolve("openings.csv")));
        assertTrue(log.copyForReading(folder.resolve("copies")).isEmpty(), "an empty log has nothing to show");
        log.record("tray", true, "");
        assertEquals(List.of("tray"), reasons(log.file()));
    }

    @Test
    void nothingLoggedIsNothingToShow() throws Exception {
        assertTrue(new OpenLog(folder.resolve("openings.csv")).copyForReading(folder.resolve("copies")).isEmpty());
    }

    /** The reason column of each line after the header. */
    private static List<String> reasons(Path csv) throws Exception {
        return Files.readAllLines(csv, StandardCharsets.UTF_8).stream().skip(1).map(line -> line.split(",")[1]).toList();
    }
}
