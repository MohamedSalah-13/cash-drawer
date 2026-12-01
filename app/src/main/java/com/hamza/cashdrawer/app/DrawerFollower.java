package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;

import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Follows the drawer after each opening, one at a time: a newer opening takes the older one's place. A drawer whose
 * printer does not say whether it is open is asked once, until the settings change.
 */
final class DrawerFollower {

    /** One thread, so that two never ask at once. */
    private final Executor asking;
    private final LongSupplier nanoTime;
    private final DrawerSense.Pause pause;
    /** Counts the openings followed; a follower that is not the newest ends. */
    private final AtomicLong follows = new AtomicLong();
    /** The drawer whose printer did not say whether it is open: not asked again until the settings change. */
    private volatile DrawerConfig silent;

    DrawerFollower(Executor asking, LongSupplier nanoTime, DrawerSense.Pause pause) {
        this.asking = asking;
        this.nanoTime = nanoTime;
        this.pause = pause;
    }

    /** After an opening of {@code config}, asks {@code drawer} until it is closed, where the settings say so. */
    void opened(DrawerConfig config, Settings.Sense sense, DrawerSense.Drawer drawer, DrawerSense.Events events) {
        if (!sense.asks() || !config.answersStatus() || config.equals(silent)) {
            return;
        }
        long follow = follows.incrementAndGet();
        asking.execute(() -> {
            try {
                // The drawer is looked up among the silent again before each question: an opening that waited here
                // while the one before it was still asking must not ask a trigger a second time, and open it.
                DrawerSense.follow(drawer, sense.open(), sense.alertSeconds(), nanoTime, pause,
                        () -> follows.get() != follow || config.equals(silent), new DrawerSense.Events() {
                            @Override
                            public void closed(long seconds) {
                                events.closed(seconds);
                            }

                            @Override
                            public void leftOpen(long seconds) {
                                events.leftOpen(seconds);
                            }

                            @Override
                            public void noStatus() {
                                silent = config;
                                events.noStatus();
                            }
                        });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    /** The settings changed: what was being followed is let go, and a drawer that said nothing may be asked again. */
    void settingsChanged() {
        silent = null;
        follows.incrementAndGet();
    }
}
