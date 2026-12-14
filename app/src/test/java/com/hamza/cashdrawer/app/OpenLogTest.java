package com.hamza.cashdrawer.app;

import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinNT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.concurrent.TimeUnit;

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
    void aLineTheLockIsNotGivenForWaitsInTheFileAnyway() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"), 100);
        log.record("first", true, "");
        try (FileChannel channel = FileChannel.open(folder.resolve("openings.lock"), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE); FileLock another = channel.lock()) {
            long start = System.nanoTime();
            log.record("while another writes", true, "");
            assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5), "the opening is not held up");
            assertEquals(List.of("first"), reasons(log.file()));
            assertEquals(new OpenLog.Backlog(1, 0, 0), log.backlog(), "the tray shows it");
            assertEquals(List.of("first", "while another writes"), reasons(log.lines()), "the report counts it");
        }
        // Not in this process's memory only: a command's ends with it, and another process writes what it left.
        new OpenLog(log.file()).flush();
        assertEquals(List.of("first", "while another writes"), reasons(log.file()));
        log.flush();
        assertEquals(List.of("first", "while another writes"), reasons(log.file()), "not twice");
        assertFalse(log.backlog().behind());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aLineLeftWithoutTheLogsLockIsNotEmptiedWithTheLinesMoved() throws Exception {
        Path csv = folder.resolve("openings.csv");
        OpenLog tray = new OpenLog(csv);
        OpenLog command = new OpenLog(csv, 100);
        tray.record("first", true, "");
        WinNT.HANDLE excel = holdLikeExcel(csv);
        try {
            tray.record("waiting", true, "");
        } finally {
            Kernel32.INSTANCE.CloseHandle(excel);
        }

        // The tray takes longer to move the waiting line than the command waits for the log's lock.
        tray.beforeEmptying(() -> command.record("meanwhile", true, ""));
        tray.flush();
        assertEquals(List.of("first", "waiting"), reasons(csv));
        assertEquals(new OpenLog.Backlog(0, 1, 0), command.backlog(), "in no file, which the command says");
        command.flush();
        assertEquals(List.of("first", "waiting", "meanwhile"), reasons(csv));
    }

    @Test
    void aWaitingFileThatIsNotUtf8StopsNoLine() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"));
        log.record("first", true, "");
        // As Excel saves it in the ANSI code page: one byte that is no UTF-8.
        Files.write(log.pendingFile(), "2026-01-01T00:00:00,\u00c7,someone,OPENED,\n".getBytes(StandardCharsets.ISO_8859_1));
        log.record("next", true, "");
        assertEquals(List.of("first", "\ufffd", "next"), reasons(log.file()));
        assertFalse(log.backlog().behind());
    }

    @Test
    void aLineNeitherFileTakesIsHeldAndWrittenLater() throws Exception {
        // Folders where the two files should be: no system lets a line be appended to either.
        Path file = Files.createDirectories(folder.resolve("openings.csv"));
        Path pending = Files.createDirectories(folder.resolve("openings.pending.csv"));
        OpenLog log = new OpenLog(file);
        log.record("held", true, "");
        assertEquals(new OpenLog.Backlog(0, 1, 0), log.backlog());

        Files.delete(file);
        Files.delete(pending);
        log.flush();
        assertEquals(List.of("held"), reasons(file));
        assertFalse(log.backlog().behind());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aLineGoneFromTheWaitingFileIsWrittenAgain() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"));
        log.record("first", true, "");
        WinNT.HANDLE excel = holdLikeExcel(log.file());
        try {
            log.record("while Excel has it", true, "");
            assertEquals(new OpenLog.Backlog(1, 0, 0), log.backlog(), "it waits in the file");
            Files.write(log.pendingFile(), new byte[0]);
            log.flush();
            assertEquals(new OpenLog.Backlog(1, 0, 1), log.backlog(), "gone from the file, and put back in it");
            assertEquals(List.of("first", "while Excel has it"), reasons(log.lines()));
        } finally {
            Kernel32.INSTANCE.CloseHandle(excel);
        }

        // By another process too, as once the tray was closed.
        new OpenLog(log.file()).flush();
        assertEquals(List.of("first", "while Excel has it"), reasons(log.file()));
        log.flush();
        assertEquals(List.of("first", "while Excel has it"), reasons(log.file()), "not twice");
        assertEquals(new OpenLog.Backlog(0, 0, 1), log.backlog(), "said, for the tray to tell");
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aLineGoneWhileTheLogCannotBeReadIsNotForgotten() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"));
        log.record("first", true, "");
        WinNT.HANDLE nobodyElse = Kernel32.INSTANCE.CreateFile(log.file().toString(), WinNT.GENERIC_READ, 0, null,
                WinNT.OPEN_EXISTING, WinNT.FILE_ATTRIBUTE_NORMAL, null);
        assertNotEquals(WinBase.INVALID_HANDLE_VALUE, nobodyElse);
        try {
            log.record("while nobody may read it", true, "");
            Files.write(log.pendingFile(), new byte[0]);
            log.flush();
            assertTrue(log.backlog().behind(), "not known to be in the log, so shown as not");
        } finally {
            Kernel32.INSTANCE.CloseHandle(nobodyElse);
        }

        log.flush();
        assertEquals(List.of("first", "while nobody may read it"), reasons(log.file()));
        assertFalse(log.backlog().behind());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aWaitingFileThatCannotBeEmptiedIsNotWrittenTwice() throws Exception {
        OpenLog log = new OpenLog(folder.resolve("openings.csv"));
        log.record("first", true, "");
        WinNT.HANDLE excel = holdLikeExcel(log.file());
        try {
            log.record("waiting", true, "");
        } finally {
            Kernel32.INSTANCE.CloseHandle(excel);
        }

        WinNT.HANDLE waitingInExcel = holdLikeExcel(log.pendingFile());
        try {
            log.flush();
            log.flush();
            log.record("next", true, "");
            assertEquals(List.of("first", "next"), reasons(log.file()), "what waits stays until it can be emptied");
            assertEquals(new OpenLog.Backlog(1, 0, 0), log.backlog());
        } finally {
            Kernel32.INSTANCE.CloseHandle(waitingInExcel);
        }
        log.flush();
        log.flush();
        assertEquals(List.of("first", "next", "waiting"), reasons(log.file()));
        assertFalse(log.backlog().behind());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aLineAnotherProcessMovedToTheLogIsNotWrittenTwice() throws Exception {
        OpenLog tray = new OpenLog(folder.resolve("openings.csv"));
        OpenLog command = new OpenLog(folder.resolve("openings.csv"));
        tray.record("first", true, "");
        WinNT.HANDLE excel = holdLikeExcel(tray.file());
        try {
            tray.record("while Excel has it", true, "");
        } finally {
            Kernel32.INSTANCE.CloseHandle(excel);
        }

        command.record("by the command", true, "");
        assertEquals(List.of("first", "while Excel has it", "by the command"), reasons(tray.file()));
        tray.flush();
        assertEquals(List.of("first", "while Excel has it", "by the command"), reasons(tray.file()));
        assertEquals(new OpenLog.Backlog(0, 0, 0), tray.backlog());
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
        return reasons(Files.readAllLines(csv, StandardCharsets.UTF_8).stream().skip(1).toList());
    }

    private static List<String> reasons(List<String> lines) {
        return lines.stream().map(line -> line.split(",")[1]).toList();
    }

    /** What Excel does with a file it opened: others may read it, nobody may write it. */
    private static WinNT.HANDLE holdLikeExcel(Path file) {
        WinNT.HANDLE excel = Kernel32.INSTANCE.CreateFile(file.toString(), WinNT.GENERIC_READ, WinNT.FILE_SHARE_READ,
                null, WinNT.OPEN_EXISTING, WinNT.FILE_ATTRIBUTE_NORMAL, null);
        assertNotEquals(WinBase.INVALID_HANDLE_VALUE, excel);
        return excel;
    }
}
