package com.hamza.cashdrawer.core;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.Arrays;
import java.util.Objects;

/** The drawer hung on a network receipt printer: the command sent straight to its raw port, 9100 on most. */
public final class NetworkConnection implements DrawerConnection {

    public static final int DEFAULT_PORT = 9100;
    private static final int TIMEOUT_MILLIS = 3000;
    private static final int ANSWER_MILLIS = 1000;

    private final String host;
    private final int port;

    public NetworkConnection(String host, int port) {
        this.host = Objects.requireNonNull(host, "host").strip();
        this.port = port <= 0 || port > 65535 ? DEFAULT_PORT : port;
    }

    @Override
    public void send(byte[] command) throws DrawerException {
        exchange(command, false);
    }

    /** Sends {@code question} and answers what the printer says within a second; nothing when it says nothing. */
    byte[] ask(byte[] question) throws DrawerException {
        return exchange(question, true);
    }

    private byte[] exchange(byte[] bytes, boolean answered) throws DrawerException {
        if (host.isEmpty()) {
            throw new DrawerException(DrawerException.Reason.NO_HOST, "");
        }
        // Many printers take one connection at a time.
        return Turns.in(host + ":" + port, () -> connected(bytes, answered));
    }

    private byte[] connected(byte[] bytes, boolean answered) throws DrawerException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), TIMEOUT_MILLIS);
            socket.setSoTimeout(answered ? ANSWER_MILLIS : TIMEOUT_MILLIS);
            OutputStream out = socket.getOutputStream();
            out.write(bytes);
            out.flush();
            if (!answered) {
                return new byte[0];
            }
            byte[] answer = new byte[16];
            try {
                int read = socket.getInputStream().read(answer);
                return Arrays.copyOf(answer, Math.max(0, read));
            } catch (SocketTimeoutException silent) {
                return new byte[0];
            }
        } catch (IOException | IllegalArgumentException e) {
            throw new DrawerException(DrawerException.Reason.NETWORK_FAILED, host + ":" + port, e.getMessage(), e);
        }
    }
}
