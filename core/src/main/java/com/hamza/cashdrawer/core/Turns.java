package com.hamza.cashdrawer.core;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * One at a time on each port and printer: a question about the drawer's state holds the COM port, or a network
 * printer's only connection, for up to a second, and an opening meanwhile waits for it and does not fail.
 */
final class Turns {

    /** What is done in a turn. */
    @FunctionalInterface
    interface Work<T> {
        T done() throws DrawerException;
    }

    private static final ConcurrentMap<String, ReentrantLock> LOCKS = new ConcurrentHashMap<>();

    private Turns() {
    }

    /** The lock of {@code place} - a port's or a printer's name, whatever its case. Fair: who waited longest is next. */
    static ReentrantLock of(String place) {
        return LOCKS.computeIfAbsent(place.toUpperCase(Locale.ROOT), name -> new ReentrantLock(true));
    }

    static <T> T in(String place, Work<T> work) throws DrawerException {
        ReentrantLock lock = of(place);
        lock.lock();
        try {
            return work.done();
        } finally {
            lock.unlock();
        }
    }
}
