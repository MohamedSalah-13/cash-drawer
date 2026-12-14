package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * The door a web point of sale opens the drawer through: a page in the cashier's browser asks
 * {@code http://127.0.0.1:PORT/open?token=...}, and the answer says whether the drawer took its command.
 *
 * <p>Three things keep the door to that page alone. It listens on loopback only, so no other computer reaches it. It
 * refuses a request whose {@code Host} is not this computer by its loopback name, so a site that points a name of its
 * own at 127.0.0.1 is not answered. And an opening needs the token the settings show - any site the cashier visits can
 * ask this address, and only the shop's own program was given the token.
 */
public final class LocalHttpServer implements AutoCloseable {

    public static final int DEFAULT_PORT = 17354;
    /** The header a program may send the token in, instead of the address. */
    public static final String TOKEN_HEADER = "X-Drawer-Token";

    /** What opens the drawer when the door is asked. */
    @FunctionalInterface
    public interface Opener {
        /**
         * {@code reference} is what the program opens it for - an invoice's number; empty when it did not say.
         * {@code askedNanos} is when the request arrived, as {@link System#nanoTime()} counts: it may have waited for a
         * worker since.
         */
        void open(String reason, String reference, long askedNanos) throws DrawerException;
    }

    /** When the request a worker handles arrived. */
    private static final ThreadLocal<Long> ARRIVED = new ThreadLocal<>();

    private final HttpServer server;
    private final ExecutorService workers;
    private final byte[] token;
    private final Opener opener;
    private final Supplier<DrawerConfig.Type> connection;

    /** Starts listening on loopback at {@code port}; 0 asks Windows for a free one. Fails when the port is taken. */
    public LocalHttpServer(int port, String token, Opener opener) throws IOException {
        this(port, token, opener, () -> DrawerConfig.Type.PRINTER);
    }

    /** As {@link #LocalHttpServer(int, String, Opener)}; {@code connection} is how the drawer is reached, for the page. */
    public LocalHttpServer(int port, String token, Opener opener, Supplier<DrawerConfig.Type> connection) throws IOException {
        this.connection = Objects.requireNonNull(connection, "connection");
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("The door is not opened without a token");
        }
        this.token = token.strip().getBytes(StandardCharsets.UTF_8);
        this.opener = Objects.requireNonNull(opener, "opener");
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 16);
        workers = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "cash-drawer-http");
            thread.setDaemon(true);
            return thread;
        });
        // Each request is timed as it arrives, not when a worker is free for it.
        server.setExecutor(request -> {
            long arrived = System.nanoTime();
            workers.execute(() -> {
                ARRIVED.set(arrived);
                try {
                    request.run();
                } finally {
                    ARRIVED.remove();
                }
            });
        });
        server.createContext("/", this::handle);
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    /** A token nobody could guess, for the settings to show. */
    public static String newToken() {
        byte[] random = new byte[18];
        new SecureRandom().nextBytes(random);
        StringBuilder text = new StringBuilder();
        for (byte b : random) {
            text.append(String.format("%02x", b));
        }
        return text.toString();
    }

    /** The address a program is given: everything it needs to open the drawer. */
    public static String openAddress(int port, String token) {
        return "http://127.0.0.1:" + port + "/open?token=" + token;
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!fromThisComputerByName(exchange)) {
                answer(exchange, 403, "{\"error\":\"HOST\"}");
                return;
            }
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            if ("OPTIONS".equals(method)) {
                // A browser's question before the real request: allowed, and nothing is opened.
                answer(exchange, 204, "");
            } else if (!"GET".equals(method) && !"POST".equals(method)) {
                answer(exchange, 405, "{\"error\":\"METHOD\"}");
            } else if ("/".equals(path)) {
                page(exchange);
            } else if ("/status".equals(path)) {
                answer(exchange, 200, "{\"running\":true}");
            } else if ("/open".equals(path)) {
                open(exchange);
            } else {
                answer(exchange, 404, "{\"error\":\"NOT_FOUND\"}");
            }
        }
    }

    private void open(HttpExchange exchange) throws IOException {
        Map<String, String> query = query(exchange.getRequestURI().getRawQuery());
        String given = exchange.getRequestHeaders().getFirst(TOKEN_HEADER);
        if (given == null) {
            given = query.getOrDefault("token", "");
        }
        if (!MessageDigest.isEqual(token, given.strip().getBytes(StandardCharsets.UTF_8))) {
            answer(exchange, 403, "{\"opened\":false,\"error\":\"TOKEN\"}");
            return;
        }
        try {
            String reference = query.getOrDefault("reason", "");
            Long arrived = ARRIVED.get();
            opener.open(DrawerService.REASON_HTTP, reference.isBlank() ? query.getOrDefault("ref", "") : reference,
                    arrived == null ? System.nanoTime() : arrived);
            answer(exchange, 200, "{\"opened\":true}");
        } catch (DrawerException e) {
            answer(exchange, 502, "{\"opened\":false,\"error\":\"" + e.reason().name() + "\"}");
        }
    }

    /** The page a person opens in the browser. Unlike the answers, no other site may read it. */
    private void page(HttpExchange exchange) throws IOException {
        WebPage page = WebPage.of(port(), connection.get());
        byte[] body = page.html().getBytes(StandardCharsets.UTF_8);
        var headers = exchange.getResponseHeaders();
        headers.set("Content-Type", "text/html; charset=utf-8");
        headers.set("Content-Security-Policy", page.policy());
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Referrer-Policy", "no-referrer");
        headers.set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    /** Whether the request names this computer by loopback: {@code 127.0.0.1}, {@code localhost} or {@code [::1]}. */
    private static boolean fromThisComputerByName(HttpExchange exchange) {
        String host = exchange.getRequestHeaders().getFirst("Host");
        if (host == null) {
            return false;
        }
        String name = host.strip().toLowerCase();
        if (name.startsWith("[")) {
            int end = name.indexOf(']');
            name = end < 0 ? name : name.substring(0, end + 1);
        } else {
            int colon = name.lastIndexOf(':');
            name = colon < 0 ? name : name.substring(0, colon);
        }
        return name.equals("127.0.0.1") || name.equals("localhost") || name.equals("[::1]");
    }

    static Map<String, String> query(String raw) {
        Map<String, String> values = new HashMap<>();
        if (raw == null || raw.isEmpty()) {
            return values;
        }
        for (String pair : raw.split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0) {
                try {
                    values.put(URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8),
                            URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
                } catch (IllegalArgumentException ignored) {
                    // a pair that is not an encoded one is no parameter
                }
            }
        }
        return values;
    }

    private static void answer(HttpExchange exchange, int status, String json) throws IOException {
        var headers = exchange.getResponseHeaders();
        // The token is what guards an opening, so any page may read the answer; without these a browser hides it.
        headers.set("Access-Control-Allow-Origin", "*");
        headers.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        headers.set("Access-Control-Allow-Headers", TOKEN_HEADER + ", Content-Type");
        // A page on the internet asking this computer: browsers ask leave for that first.
        headers.set("Access-Control-Allow-Private-Network", "true");
        headers.set("Cache-Control", "no-store");
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        if (body.length == 0) {
            exchange.sendResponseHeaders(status, -1);
            return;
        }
        headers.set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    @Override
    public void close() {
        server.stop(0);
        workers.shutdownNow();
    }
}
