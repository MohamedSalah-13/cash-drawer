package com.hamza.cashdrawer.app;

import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinUser;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A key combination Windows hands to this program whichever window has the keyboard. Windows delivers it to the thread
 * that registered it, so one thread registers, waits and unregisters.
 */
public final class GlobalHotkey implements AutoCloseable {

    private static final int ID = 1;
    private static final int MOD_NOREPEAT = 0x4000;
    private static final int PM_REMOVE = 1;

    private final Thread thread;
    private volatile boolean running = true;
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

    private void listen(Hotkey hotkey, Runnable pressed, CountDownLatch started) {
        try {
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
            WinUser.MSG message = new WinUser.MSG();
            while (running) {
                while (User32.INSTANCE.PeekMessage(message, null, 0, 0, PM_REMOVE)) {
                    if (message.message == WinUser.WM_HOTKEY && running) {
                        try {
                            pressed.run();
                        } catch (RuntimeException ignored) {
                            // the listener reports its own failures; the key must keep working
                        }
                    }
                }
                try {
                    Thread.sleep(40);
                } catch (InterruptedException e) {
                    break;
                }
            }
        } finally {
            User32.INSTANCE.UnregisterHotKey(null, ID);
            registered = false;
        }
    }

    @Override
    public void close() {
        running = false;
        thread.interrupt();
        try {
            thread.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
