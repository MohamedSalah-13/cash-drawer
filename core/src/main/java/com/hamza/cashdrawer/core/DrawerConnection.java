package com.hamza.cashdrawer.core;

/** A way the drawer's command reaches the drawer. */
@FunctionalInterface
public interface DrawerConnection {

    /** Sends {@code command} as it is; nothing is printed. */
    void send(byte[] command) throws DrawerException;
}
