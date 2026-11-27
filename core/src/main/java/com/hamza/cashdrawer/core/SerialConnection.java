package com.hamza.cashdrawer.core;

import com.fazecast.jSerialComm.SerialPort;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * The drawer on a serial port, with no printer: a USB drawer trigger (which Windows shows as a COM port), or an RS-232
 * drawer. Most triggers open on any byte they receive, so the printer's own command opens them too.
 */
public final class SerialConnection implements DrawerConnection {

    public static final int DEFAULT_BAUD = 9600;
    private static final int TIMEOUT_MILLIS = 2000;

    private final String port;
    private final int baud;

    public SerialConnection(String port, int baud) {
        this.port = Objects.requireNonNull(port, "port").strip();
        this.baud = baud <= 0 ? DEFAULT_BAUD : baud;
    }

    /** The serial ports this computer has now, by the name a setting keeps: COM3. */
    public static List<String> portNames() {
        return Arrays.stream(SerialPort.getCommPorts()).map(SerialPort::getSystemPortName).sorted().toList();
    }

    @Override
    public void send(byte[] command) throws DrawerException {
        if (port.isEmpty()) {
            throw new DrawerException(DrawerException.Reason.NO_SERIAL_PORT, "");
        }
        SerialPort serial;
        try {
            serial = SerialPort.getCommPort(port);
        } catch (RuntimeException e) {
            throw new DrawerException(DrawerException.Reason.SERIAL_FAILED, port, e.getMessage(), e);
        }
        serial.setComPortParameters(baud, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY);
        serial.setComPortTimeouts(SerialPort.TIMEOUT_WRITE_BLOCKING, 0, TIMEOUT_MILLIS);
        if (!serial.openPort()) {
            throw new DrawerException(DrawerException.Reason.SERIAL_FAILED, port, "the port did not open");
        }
        try {
            int written = serial.writeBytes(command, command.length);
            if (written != command.length) {
                throw new DrawerException(DrawerException.Reason.SERIAL_FAILED, port, "the port did not take the command");
            }
            serial.flushIOBuffers();
        } finally {
            serial.closePort();
        }
    }
}
