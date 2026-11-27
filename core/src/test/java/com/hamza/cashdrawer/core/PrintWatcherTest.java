package com.hamza.cashdrawer.core;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
