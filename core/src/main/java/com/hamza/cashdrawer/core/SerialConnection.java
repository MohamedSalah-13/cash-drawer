package com.hamza.cashdrawer.core;

import com.fazecast.jSerialComm.SerialPort;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

/**
 * The drawer on a serial port, with no printer: a USB drawer trigger (which Windows shows as a COM port), or an RS-232
 * drawer. Most triggers open on any byte they receive, so the printer's own command opens them too; some listen to no
 * byte and open on a pulse of the port's DTR or RTS line.
 */
public final class SerialConnection implements DrawerConnection {

    public static final int DEFAULT_BAUD = 9600;
    private static final int TIMEOUT_MILLIS = 2000;
    private static final int ANSWER_MILLIS = 1000;
    /** Beyond the bits' own time: the port's hardware buffer, and the driver's reply that the buffer is empty. */
    private static final int SLACK_MILLIS = 20;
    /**
     * Windows' ERROR_ACCESS_DENIED: another program has the port open. One that this program has open is refused with
     * the code of a port that is not there, so within the program it is {@link Turns} that keeps them apart.
     */
    static final int BUSY = 5;
    /** How often, and how many times, a port another program has open is tried: longer than a question holds it. */
    static final int BUSY_MILLIS = 50;
    static final int BUSY_TRIES = 30;

    /** What opens the drawer on the port. */
    public enum Opening {
        /** The command, sent as bytes. */
        DATA,
        /** A pulse of the DTR line. */
        DTR,
        /** A pulse of the RTS line. */
        RTS;

        /** The way a stored name means; the command's bytes for none or an unknown one. */
        public static Opening named(String name) {
            return Named.of(Opening.values(), name, DATA);
        }
    }

    /** The part of a serial port a line's pulse needs; a test puts its own in its place. */
    interface Lines {
        /** Sets both lines' levels; before the port is open, the levels it opens with. */
        boolean set(boolean dtr, boolean rts);

        boolean open();

        void close();
    }

    /** Waits, as {@link Thread#sleep(long)} does. */
    @FunctionalInterface
    interface Pause {
        void millis(long millis) throws InterruptedException;
    }

    private final String port;
    private final int baud;
    private final Opening opening;
    private final int pulseMillis;

    public SerialConnection(String port, int baud) {
        this(port, baud, Opening.DATA, DrawerKick.DEFAULT_PULSE_MILLIS);
    }

    /** {@code pulseMillis} is the pulse's length, where the drawer is opened by one. */
    public SerialConnection(String port, int baud, Opening opening, int pulseMillis) {
        this.port = Objects.requireNonNull(port, "port").strip();
        this.baud = baud <= 0 ? DEFAULT_BAUD : baud;
        this.opening = Objects.requireNonNull(opening, "opening");
        this.pulseMillis = pulseMillis;
    }

    /** The serial ports this computer has now, by the name a setting keeps: COM3. */
    public static List<String> portNames() {
        return Arrays.stream(SerialPort.getCommPorts()).map(SerialPort::getSystemPortName).sorted().toList();
    }

    @Override
    public void send(byte[] command) throws DrawerException {
        SerialPort serial = port();
        Turns.in(port, () -> {
            send(serial, command);
            return null;
        });
    }

    private void send(SerialPort serial, byte[] command) throws DrawerException {
        if (opening != Opening.DATA) {
            pulse(new Lines() {
                @Override
                public boolean set(boolean dtr, boolean rts) {
                    return serial.setDTRandRTS(dtr, rts);
                }

                @Override
                public boolean open() {
                    return opened(serial);
                }

                @Override
                public void close() {
                    serial.closePort();
                }
            }, opening, pulseMillis, port, Thread::sleep);
            return;
        }
        serial.setComPortTimeouts(SerialPort.TIMEOUT_WRITE_BLOCKING, 0, TIMEOUT_MILLIS);
        open(serial);
        try {
            write(serial, command);
            // Closing the port clears whatever the driver has not sent yet (jSerialComm calls PurgeComm), so the
            // command is let out first. flushIOBuffers() would clear it too: it purges, it does not wait.
            drain(serial, command.length);
        } finally {
            serial.closePort();
        }
    }

    /** Sends {@code question} and answers what comes back within a second; nothing when nothing does. */
    byte[] ask(byte[] question) throws DrawerException {
        SerialPort serial = port();
        return Turns.in(port, () -> ask(serial, question));
    }

    private byte[] ask(SerialPort serial, byte[] question) throws DrawerException {
        serial.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING | SerialPort.TIMEOUT_WRITE_BLOCKING,
                ANSWER_MILLIS, TIMEOUT_MILLIS);
        open(serial);
        try {
            write(serial, question);
            byte[] answer = new byte[16];
            int read = serial.readBytes(answer, answer.length);
            return Arrays.copyOf(answer, Math.max(0, read));
        } finally {
            serial.closePort();
        }
    }

    /**
     * One pulse of a line: low, high for {@code millis}, low. Both lines are made low before the port is opened: opening
     * a port raises them by default, which would already open the drawer - and leave it driven until the port is closed.
     */
    static void pulse(Lines lines, Opening line, int millis, String port, Pause pause) throws DrawerException {
        if (!lines.set(false, false)) {
            throw new DrawerException(DrawerException.Reason.SERIAL_FAILED, port, "the port's lines cannot be set");
        }
        if (!lines.open()) {
            throw new DrawerException(DrawerException.Reason.SERIAL_FAILED, port, "the port did not open");
        }
        try {
            if (!lines.set(line == Opening.DTR, line == Opening.RTS)) {
                throw new DrawerException(DrawerException.Reason.SERIAL_FAILED, port, "the " + line + " line was not raised");
            }
            try {
                pause.millis(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (!lines.set(false, false)) {
                throw new DrawerException(DrawerException.Reason.SERIAL_FAILED, port, "the " + line + " line was not lowered");
            }
        } finally {
            lines.close();
        }
    }

    private SerialPort port() throws DrawerException {
        if (port.isEmpty()) {
            throw new DrawerException(DrawerException.Reason.NO_SERIAL_PORT, "");
        }
        try {
            SerialPort serial = SerialPort.getCommPort(port);
            serial.setComPortParameters(baud, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY);
            return serial;
        } catch (RuntimeException e) {
            throw new DrawerException(DrawerException.Reason.SERIAL_FAILED, port, e.getMessage(), e);
        }
    }

    private void open(SerialPort serial) throws DrawerException {
        if (!opened(serial)) {
            throw new DrawerException(DrawerException.Reason.SERIAL_FAILED, port, "the port did not open");
        }
    }

    private static boolean opened(SerialPort serial) {
        return opened(serial::openPort, serial::getLastErrorCode, Thread::sleep);
    }

    /**
     * Opens the port, and tries again for a moment while another program has it: the tray program asking about the
     * drawer as "CashDrawerCli open" comes, or the other way round. A port that is not there is refused at once.
     */
    static boolean opened(BooleanSupplier open, IntSupplier error, Pause pause) {
        for (int tries = 1; !open.getAsBoolean(); tries++) {
            if (error.getAsInt() != BUSY || tries >= BUSY_TRIES) {
                return false;
            }
            try {
                pause.millis(BUSY_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    private void write(SerialPort serial, byte[] bytes) throws DrawerException {
        if (serial.writeBytes(bytes, bytes.length) != bytes.length) {
            throw new DrawerException(DrawerException.Reason.SERIAL_FAILED, port, "the port did not take the command");
        }
    }

    /** Waits until the driver has handed every byte to the wire, and for the bits to leave it. */
    private void drain(SerialPort serial, int bytes) {
        long deadline = System.nanoTime() + TIMEOUT_MILLIS * 1_000_000L;
        try {
            while (serial.bytesAwaitingWrite() > 0 && System.nanoTime() < deadline) {
                Thread.sleep(2);
            }
            Thread.sleep(lineMillis(bytes, baud) + SLACK_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** How long {@code bytes} take on the wire at {@code baud}: ten bits each, a start bit and a stop bit included. */
    static long lineMillis(int bytes, int baud) {
        return (bytes * 10L * 1000 + baud - 1) / baud;
    }
}
