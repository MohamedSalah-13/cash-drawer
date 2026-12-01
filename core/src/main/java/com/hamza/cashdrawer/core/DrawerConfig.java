package com.hamza.cashdrawer.core;

import java.util.Objects;

/**
 * Where a computer's drawer is and how it is opened. One of the three ways is in use, named by {@link #type()}; the
 * other ways' fields are kept, so switching back needs nothing typed again.
 */
public record DrawerConfig(Type type, String printer, String host, int port, String serialPort, int baud,
                           DrawerKick kick, SerialConnection.Opening serialOpening) {

    public enum Type {
        /** Through a printer installed in Windows. */
        PRINTER,
        /** Through a network printer's raw port. */
        NETWORK,
        /** Through a serial port: a USB trigger or an RS-232 drawer. */
        SERIAL;

        /** The type a stored name means; the printer for none or an unknown one. */
        public static Type named(String name) {
            return Named.of(Type.values(), name, PRINTER);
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
        serialOpening = serialOpening == null ? SerialConnection.Opening.DATA : serialOpening;
    }

    /** A serial port that is sent the command, as most triggers want. */
    public DrawerConfig(Type type, String printer, String host, int port, String serialPort, int baud, DrawerKick kick) {
        this(type, printer, host, port, serialPort, baud, kick, SerialConnection.Opening.DATA);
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
            case SERIAL -> new SerialConnection(serialPort, baud, serialOpening, kick.pulseMillis());
        };
    }

    /** Opens the drawer this describes. */
    public void open() throws DrawerException {
        connection().send(kick.command());
    }

    /**
     * Whether the drawer's state can be asked: an ESC/POS printer reached by a way that answers. The Windows queue takes
     * bytes and gives none back, and a trigger on a line pulse reads nothing.
     */
    public boolean answersStatus() {
        return kick.language() == DrawerKick.Language.ESC_POS
                && (type == Type.NETWORK || type == Type.SERIAL && serialOpening == SerialConnection.Opening.DATA);
    }

    /** What the printer says of the drawer's line now; see {@link DrawerStatus}. Only where {@link #answersStatus()}. */
    public DrawerStatus.Line drawerLine() throws DrawerException {
        byte[] question = DrawerStatus.question();
        return switch (type) {
            case NETWORK -> DrawerStatus.read(new NetworkConnection(host, port).ask(question), host + ":" + port);
            case SERIAL -> DrawerStatus.read(new SerialConnection(serialPort, baud).ask(question), serialPort);
            case PRINTER -> throw new DrawerException(DrawerException.Reason.NO_STATUS, printer);
        };
    }
}
