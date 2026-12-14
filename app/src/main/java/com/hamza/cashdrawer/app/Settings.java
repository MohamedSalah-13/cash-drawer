package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerKick;
import com.hamza.cashdrawer.core.DrawerStatus;
import com.hamza.cashdrawer.core.SerialConnection;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;

/**
 * What this computer keeps: its drawer, the key that opens it from anywhere, the printer whose every job opens it - the
 * receipt printer of a program that knows nothing of drawers - the secret number asked before a manual opening, as
 * {@link Pin} encodes it, and the door a web program opens it through. Beside them: which documents open the drawer, the
 * cashiers with a number of their own, how many openings without a sale a day may have, whether the printer is asked if
 * the drawer is open, and the language of the windows.
 */
public record Settings(DrawerConfig drawer, String hotkey, boolean watch, String watchPrinter, String pin, Web web,
                       String watchDocuments, List<Cashier> cashiers, int noSaleLimit, Sense sense, Language language) {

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

    /** Whether the printer is asked if the drawer is open, the level that says so, and how long is left open: 0, never. */
    public record Sense(boolean asks, DrawerStatus.Line open, int alertSeconds) {
        public static final int DEFAULT_ALERT_SECONDS = 60;

        public Sense {
            open = open == null ? DrawerStatus.Line.LOW : open;
            alertSeconds = Math.max(0, Math.min(3600, alertSeconds));
        }

        public static Sense off() {
            return new Sense(false, DrawerStatus.Line.LOW, DEFAULT_ALERT_SECONDS);
        }
    }

    public Settings {
        Objects.requireNonNull(drawer, "drawer");
        hotkey = hotkey == null ? "" : hotkey.strip().toUpperCase();
        watchPrinter = watchPrinter == null ? "" : watchPrinter.strip();
        pin = pin == null ? "" : pin.strip();
        web = web == null ? Web.off() : web;
        watchDocuments = watchDocuments == null ? "" : watchDocuments.strip();
        cashiers = cashiers == null ? List.of() : cashiers.stream().filter(Cashier::whole).limit(Cashier.MOST).toList();
        noSaleLimit = Math.max(0, noSaleLimit);
        sense = sense == null ? Sense.off() : sense;
        language = language == null ? Language.ARABIC : language;
    }

    /** Every document of the watched printer, no cashiers, no limit, the drawer not asked, in Arabic. */
    public Settings(DrawerConfig drawer, String hotkey, boolean watch, String watchPrinter, String pin, Web web) {
        this(drawer, hotkey, watch, watchPrinter, pin, web, "", List.of(), 0, Sense.off(), Language.ARABIC);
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

    /** Whether the settings ask for the secret number: the owner's, which no cashier's stands in for. */
    public boolean hasPin() {
        return !pin.isEmpty();
    }

    /** Whether a manual opening asks for a secret number: the owner's, or a cashier's. */
    public boolean asksToOpen() {
        return hasPin() || !cashiers.isEmpty();
    }

    /**
     * Whether cashiers have numbers and the owner has none: the settings and the day's report would then ask for
     * nothing, and be any cashier's. Such settings are not saved by their window.
     */
    boolean cashiersWithoutOwner() {
        return !hasPin() && !cashiers.isEmpty();
    }

    /** Whose number {@code typed} is: a cashier's name, or an empty one for the owner's. Nothing for nobody's. */
    Optional<String> whose(char[] typed) {
        if (hasPin() && Pin.matches(pin, typed)) {
            return Optional.of("");
        }
        return cashiers.stream().filter(cashier -> Pin.matches(cashier.secret(), typed)).map(Cashier::name).findFirst();
    }

    /** The printer whose jobs open the drawer; empty when none is watched. Unnamed, it is the drawer's own printer. */
    public String watchedPrinter() {
        if (!watch) {
            return "";
        }
        return watchPrinter.isEmpty() ? drawer.printer() : watchPrinter;
    }

    /** A computer nobody has set up; its windows speak Windows' language. */
    public static Settings defaults() {
        return new Settings(DrawerConfig.unset(), DEFAULT_HOTKEY, false, "", "", Web.off(), "", List.of(), 0, Sense.off(),
                Language.AUTO);
    }

    /**
     * The settings in {@code file}; the defaults when there is none. An unreadable value reads as its default, but a file
     * that cannot be read as a whole is an {@link IOException}: running on the defaults instead would pass for settings.
     */
    public static Settings load(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            return defaults();
        }
        Properties stored = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            stored.load(reader);
        } catch (CharacterCodingException e) {
            // As an editor saves it in the ANSI code page.
            throw new IOException("it is not UTF-8 text", e);
        } catch (IllegalArgumentException e) {
            // A backslash and a u not followed by four hex digits, as a printer's share written by hand may have.
            throw new IOException(e.getMessage(), e);
        }
        // The installer makes the file empty: nobody has set this computer up yet.
        if (stored.isEmpty()) {
            return defaults();
        }
        List<Cashier> cashiers = new ArrayList<>();
        for (int i = 1; i <= Cashier.MOST; i++) {
            cashiers.add(new Cashier(stored.getProperty("cashier." + i + ".name"), stored.getProperty("cashier." + i + ".secret")));
        }
        DrawerConfig drawer = new DrawerConfig(
                DrawerConfig.Type.named(stored.getProperty("connection")),
                stored.getProperty("printer", ""),
                stored.getProperty("host", ""),
                number(stored.getProperty("port")),
                stored.getProperty("serialPort", ""),
                number(stored.getProperty("baud")),
                new DrawerKick(DrawerKick.Pin.named(stored.getProperty("pin")), number(stored.getProperty("pulse")),
                        DrawerKick.Language.named(stored.getProperty("command")), stored.getProperty("commandBytes", "")),
                SerialConnection.Opening.named(stored.getProperty("serialOpening")));
        return new Settings(drawer, stored.getProperty("hotkey", DEFAULT_HOTKEY),
                Boolean.parseBoolean(stored.getProperty("watch", "false").strip()),
                stored.getProperty("watchPrinter", ""),
                stored.getProperty("secret", ""),
                new Web(Boolean.parseBoolean(stored.getProperty("web", "false").strip()),
                        number(stored.getProperty("webPort")), stored.getProperty("webToken", "")),
                stored.getProperty("watchDocuments", ""), cashiers, number(stored.getProperty("noSaleLimit")),
                new Sense(Boolean.parseBoolean(stored.getProperty("sense", "false").strip()),
                        DrawerStatus.Line.named(stored.getProperty("senseOpen")),
                        stored.containsKey("senseAlert") ? number(stored.getProperty("senseAlert")) : Sense.DEFAULT_ALERT_SECONDS),
                Language.named(stored.getProperty("language")));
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
        stored.setProperty("command", drawer.kick().language().name());
        stored.setProperty("commandBytes", drawer.kick().custom());
        stored.setProperty("serialOpening", drawer.serialOpening().name());
        stored.setProperty("watchDocuments", watchDocuments);
        for (int i = 0; i < cashiers.size(); i++) {
            stored.setProperty("cashier." + (i + 1) + ".name", cashiers.get(i).name());
            stored.setProperty("cashier." + (i + 1) + ".secret", cashiers.get(i).secret());
        }
        stored.setProperty("noSaleLimit", String.valueOf(noSaleLimit));
        stored.setProperty("sense", String.valueOf(sense.asks()));
        stored.setProperty("senseOpen", sense.open().name());
        stored.setProperty("senseAlert", String.valueOf(sense.alertSeconds()));
        stored.setProperty("language", language.name());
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
