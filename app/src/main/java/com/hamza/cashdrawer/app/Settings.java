package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerKick;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.Properties;

/**
 * What this computer keeps: its drawer, the key that opens it from anywhere, the printer whose every job opens it - the
 * receipt printer of a program that knows nothing of drawers - the secret number asked before a manual opening, as
 * {@link Pin} encodes it, and the door a web program opens it through.
 */
public record Settings(DrawerConfig drawer, String hotkey, boolean watch, String watchPrinter, String pin, Web web) {

    /** Ctrl+F12; F12 alone is kept by Windows for a debugger and cannot be registered. */
    public static final String DEFAULT_HOTKEY = "CTRL+F12";

    /** The local HTTP door: whether it is open, its port on loopback, and the token an opening needs. */
    public record Web(boolean enabled, int port, String token) {
        public Web {
            port = port <= 0 || port > 65535 ? LocalHttpServer.DEFAULT_PORT : port;
            token = token == null ? "" : token.strip();
        }

        public static Web off() {
            return new Web(false, 0, "");
        }

        /** Whether the door can be opened: asked for, and with a token to guard it. */
        public boolean serves() {
            return enabled && !token.isEmpty();
        }
    }

    public Settings {
        Objects.requireNonNull(drawer, "drawer");
        hotkey = hotkey == null ? "" : hotkey.strip().toUpperCase();
        watchPrinter = watchPrinter == null ? "" : watchPrinter.strip();
        pin = pin == null ? "" : pin.strip();
        web = web == null ? Web.off() : web;
    }

    /** A drawer and its key, with no printer watched and no secret number. */
    public Settings(DrawerConfig drawer, String hotkey) {
        this(drawer, hotkey, false, "", "", Web.off());
    }

    /** With no secret number. */
    public Settings(DrawerConfig drawer, String hotkey, boolean watch, String watchPrinter) {
        this(drawer, hotkey, watch, watchPrinter, "", Web.off());
    }

    /** With no web door. */
    public Settings(DrawerConfig drawer, String hotkey, boolean watch, String watchPrinter, String pin) {
        this(drawer, hotkey, watch, watchPrinter, pin, Web.off());
    }

    /** Whether a manual opening, and the settings, ask for the secret number. */
    public boolean hasPin() {
        return !pin.isEmpty();
    }

    /** The printer whose jobs open the drawer; empty when none is watched. Unnamed, it is the drawer's own printer. */
    public String watchedPrinter() {
        if (!watch) {
            return "";
        }
        return watchPrinter.isEmpty() ? drawer.printer() : watchPrinter;
    }

    public static Settings defaults() {
        return new Settings(DrawerConfig.unset(), DEFAULT_HOTKEY);
    }

    /** The settings in {@code file}; the defaults when there is none. An unreadable value reads as its default. */
    public static Settings load(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            return defaults();
        }
        Properties stored = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            stored.load(reader);
        }
        DrawerConfig drawer = new DrawerConfig(
                DrawerConfig.Type.named(stored.getProperty("connection")),
                stored.getProperty("printer", ""),
                stored.getProperty("host", ""),
                number(stored.getProperty("port")),
                stored.getProperty("serialPort", ""),
                number(stored.getProperty("baud")),
                new DrawerKick(DrawerKick.Pin.named(stored.getProperty("pin")), number(stored.getProperty("pulse"))));
        return new Settings(drawer, stored.getProperty("hotkey", DEFAULT_HOTKEY),
                Boolean.parseBoolean(stored.getProperty("watch", "false").strip()),
                stored.getProperty("watchPrinter", ""),
                stored.getProperty("secret", ""),
                new Web(Boolean.parseBoolean(stored.getProperty("web", "false").strip()),
                        number(stored.getProperty("webPort")), stored.getProperty("webToken", "")));
    }

    public void save(Path file) throws IOException {
        Properties stored = new Properties();
        stored.setProperty("connection", drawer.type().name());
        stored.setProperty("printer", drawer.printer());
        stored.setProperty("host", drawer.host());
        stored.setProperty("port", String.valueOf(drawer.port()));
        stored.setProperty("serialPort", drawer.serialPort());
        stored.setProperty("baud", String.valueOf(drawer.baud()));
        // "pin" is the drawer connector's pin; the secret number is "secret".
        stored.setProperty("pin", drawer.kick().pin().name());
        stored.setProperty("pulse", String.valueOf(drawer.kick().pulseMillis()));
        stored.setProperty("hotkey", hotkey);
        stored.setProperty("watch", String.valueOf(watch));
        stored.setProperty("watchPrinter", watchPrinter);
        stored.setProperty("secret", pin);
        stored.setProperty("web", String.valueOf(web.enabled()));
        stored.setProperty("webPort", String.valueOf(web.port()));
        stored.setProperty("webToken", web.token());
        Path target = file.toAbsolutePath();
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        // Written beside the file, on the disk, then put in its place in one step: power lost halfway leaves the old
        // settings whole, never an empty file that reads as the defaults.
        // In an installed copy only an administrator may write here: a cashier's save fails at once with
        // AccessDeniedException, which the settings window answers by asking Windows for an administrator.
        Path written = target.resolveSibling(target.getFileName() + ".new");
        try (FileChannel channel = FileChannel.open(written, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING);
             Writer writer = new OutputStreamWriter(Channels.newOutputStream(channel), StandardCharsets.UTF_8)) {
            stored.store(writer, "Cash Drawer");
            writer.flush();
            channel.force(true);
        }
        try {
            Files.move(written, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(written, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static int number(String text) {
        try {
            return text == null ? 0 : Integer.parseInt(text.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
