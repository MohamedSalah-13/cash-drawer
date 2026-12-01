package com.hamza.cashdrawer.app;

/** Someone who may open the drawer by hand: a name for the log, and a secret number as {@link Pin} encodes it. */
public record Cashier(String name, String secret) {

    /** More is no shop's till, and every number typed is tried against each. */
    public static final int MOST = 20;
    private static final int LONGEST_NAME = 40;

    public Cashier {
        name = OpenLog.plain(name, LONGEST_NAME);
        secret = secret == null ? "" : secret.strip();
    }

    /** Whether this is somebody: a name to write, and a number to know them by. */
    boolean whole() {
        return !name.isEmpty() && !secret.isEmpty();
    }
}
