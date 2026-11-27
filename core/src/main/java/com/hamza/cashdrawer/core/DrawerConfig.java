package com.hamza.cashdrawer.core;

import java.util.Objects;

/**
 * Where a computer's drawer is and how it is opened. One of the three ways is in use, named by {@link #type()}; the
 * other ways' fields are kept, so switching back needs nothing typed again.
 */
public record DrawerConfig(Type type, String printer, String host, int port, String serialPort, int baud,
                           DrawerKick kick) {

    public enum Type {
        /** Through a printer installed in Windows. */
        PRINTER,
        /** Through a network printer's raw port. */
        NETWORK,
        /** Through a serial port: a USB trigger or an RS-232 drawer. */
        SERIAL;

        /** The type a stored name means; the printer for none or an unknown one. */
        public static Type named(String name) {
            if (name != null) {
                for (Type type : values()) {
                    if (type.name().equalsIgnoreCase(name.strip())) {
                        return type;
                    }
                }
            }
            return PRINTER;
        }
    }

    public DrawerConfig {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(kick, "kick");
        printer = printer == null ? "" : printer.strip();
        host = host == null ? "" : host.strip();
        serialPort = serialPort == null ? "" : serialPort.strip();
        port = port <= 0 || port > 65535 ? NetworkConnection.DEFAULT_PORT : port;
        baud = baud <= 0 ? SerialConnection.DEFAULT_BAUD : baud;
    }

    /** A computer nobody has set up: through a printer, none chosen yet. */
    public static DrawerConfig unset() {
        return new DrawerConfig(Type.PRINTER, "", "", 0, "", 0, DrawerKick.standard());
    }

    /** The connection this describes. */
    public DrawerConnection connection() {
        return switch (type) {
            case PRINTER -> new SpoolerConnection(printer);
            case NETWORK -> new NetworkConnection(host, port);
            case SERIAL -> new SerialConnection(serialPort, baud);
        };
    }

    /** Opens the drawer this describes. */
    public void open() throws DrawerException {
        connection().send(kick.command());
    }
}
