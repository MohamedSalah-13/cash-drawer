package com.hamza.cashdrawer.core;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Objects;

/** The drawer hung on a network receipt printer: the command sent straight to its raw port, 9100 on most. */
public final class NetworkConnection implements DrawerConnection {

    public static final int DEFAULT_PORT = 9100;
    private static final int TIMEOUT_MILLIS = 3000;

    private final String host;
    private final int port;

    public NetworkConnection(String host, int port) {
        this.host = Objects.requireNonNull(host, "host").strip();
        this.port = port <= 0 || port > 65535 ? DEFAULT_PORT : port;
    }

    @Override
    public void send(byte[] command) throws DrawerException {
        if (host.isEmpty()) {
            throw new DrawerException(DrawerException.Reason.NO_HOST, "");
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), TIMEOUT_MILLIS);
            socket.setSoTimeout(TIMEOUT_MILLIS);
            OutputStream out = socket.getOutputStream();
            out.write(command);
            out.flush();
        } catch (IOException | IllegalArgumentException e) {
            throw new DrawerException(DrawerException.Reason.NETWORK_FAILED, host + ":" + port, e.getMessage(), e);
        }
    }
}
