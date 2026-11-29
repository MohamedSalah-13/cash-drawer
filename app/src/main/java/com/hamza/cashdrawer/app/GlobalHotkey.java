package com.hamza.cashdrawer.app;

import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinUser;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A key combination Windows hands to this program whichever window has the keyboard. Windows delivers it to the thread
 * that registered it, so one thread registers, waits and unregisters.
 *
 * <p>The thread sleeps in {@code GetMessage} until Windows has something for it - the key, or the {@code WM_QUIT}
 * {@link #close()} posts - so it costs nothing while nobody presses the key.
 */
public final class GlobalHotkey implements AutoCloseable {

    private static final int ID = 1;
    private static final int MOD_NOREPEAT = 0x4000;
    private static final int PM_NOREMOVE = 0;

    private final Thread thread;
    private volatile int threadId;
    private volatile boolean registered;

    private GlobalHotkey(Hotkey hotkey, Runnable pressed) {
        CountDownLatch started = new CountDownLatch(1);
        thread = new Thread(() -> listen(hotkey, pressed, started), "cash-drawer-hotkey");
        thread.setDaemon(true);
        thread.start();
        try {
            started.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Registers {@code hotkey}; {@link #registered()} says whether Windows gave it, which it refuses when another program holds it. */
    public static GlobalHotkey register(Hotkey hotkey, Runnable pressed) {
        return new GlobalHotkey(hotkey, pressed);
    }

    public boolean registered() {
        return registered;
    }

    /** The thread Windows delivers the key to; 0 before it started. For a test that posts a key press itself. */
    int threadId() {
        return threadId;
    }

    /** Whether the thread still waits for the key. */
    boolean listening() {
        return thread.isAlive();
    }

    private void listen(Hotkey hotkey, Runnable pressed, CountDownLatch started) {
        WinUser.MSG message = new WinUser.MSG();
        try {
            threadId = Kernel32.INSTANCE.GetCurrentThreadId();
            // A thread has a message queue once it asks for a message; close() can post to it only then.
            User32.INSTANCE.PeekMessage(message, null, WinUser.WM_USER, WinUser.WM_USER, PM_NOREMOVE);
            registered = User32.INSTANCE.RegisterHotKey(null, ID, hotkey.modifiers() | MOD_NOREPEAT, hotkey.virtualKey());
        } catch (Throwable e) {
            registered = false;
        } finally {
            started.countDown();
        }
        if (!registered) {
            return;
        }
        try {
            // 0 is WM_QUIT, from close(); -1 is an error. Either ends the wait.
            while (User32.INSTANCE.GetMessage(message, null, 0, 0) > 0) {
                if (message.message == WinUser.WM_HOTKEY) {
                    try {
                        pressed.run();
                    } catch (RuntimeException ignored) {
                        // the listener reports its own failures; the key must keep working
                    }
                }
            }
        } finally {
            User32.INSTANCE.UnregisterHotKey(null, ID);
            registered = false;
        }
    }

    @Override
    public void close() {
        int id = threadId;
        if (id != 0 && thread.isAlive()) {
            User32.INSTANCE.PostThreadMessage(id, WinUser.WM_QUIT, new WinDef.WPARAM(0), new WinDef.LPARAM(0));
        }
        try {
            thread.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
