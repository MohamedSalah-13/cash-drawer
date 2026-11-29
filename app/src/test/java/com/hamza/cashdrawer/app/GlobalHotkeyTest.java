package com.hamza.cashdrawer.app;

import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinUser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** On Windows itself: a combination nobody uses, so the test takes nothing from the person at the computer. */
@EnabledOnOs(OS.WINDOWS)
class GlobalHotkeyTest {

    private static final Hotkey RARE = Hotkey.parse("CTRL+ALT+SHIFT+F24").orElseThrow();

    @Test
    void aPressReachesTheListenerAndCloseEndsTheWaitAtOnce() throws Exception {
        CountDownLatch pressed = new CountDownLatch(1);
        GlobalHotkey key = GlobalHotkey.register(RARE, pressed::countDown);
        try {
            // A session with no desktop of its own - a CI machine's service - is given no hotkey at all.
            assumeTrue(key.registered(), "Windows gives this session no hotkey");
            // What Windows does when the keys are pressed: a WM_HOTKEY in the registering thread's queue.
            User32.INSTANCE.PostThreadMessage(key.threadId(), WinUser.WM_HOTKEY, new WinDef.WPARAM(1), new WinDef.LPARAM(0));
            assertTrue(pressed.await(2, TimeUnit.SECONDS), "the listener heard the key");
        } finally {
            long before = System.nanoTime();
            key.close();
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before) < 1000, "close does not wait out a poll");
        }
        assertFalse(key.listening());
        assertFalse(key.registered());
    }

    @Test
    void aClosedKeyIsGivenBackToWindows() {
        GlobalHotkey first = GlobalHotkey.register(RARE, () -> { });
        assumeTrue(first.registered(), "Windows gives this session no hotkey");
        first.close();
        GlobalHotkey second = GlobalHotkey.register(RARE, () -> { });
        try {
            assertTrue(second.registered(), "the combination was unregistered on close");
        } finally {
            second.close();
        }
    }
}
