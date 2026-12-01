package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.PrinterState;
import com.hamza.cashdrawer.core.Printers;
import com.hamza.cashdrawer.core.SerialConnection;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Supplier;

/**
 * One report a customer sends as it is, in place of four commands and questions on the telephone. It says nothing secret:
 * whether there is a secret number and a token, never what they are - not even the hash, which a short number can be
 * guessed from.
 */
final class Diagnosis {

    private static final int LOG_LINES = 10;

    private final StringBuilder text = new StringBuilder();

    private Diagnosis() {
    }

    /** The report of this computer, as the settings file and the log stand now. It opens nothing. */
    static String report() {
        return new Diagnosis().write();
    }

    private String write() {
        line("Cash Drawer diagnosis", LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString());
        line("Version", System.getProperty("jpackage.app-version", "development"));
        line("Windows", System.getProperty("os.name") + " " + System.getProperty("os.version") + ", Java "
                + Runtime.version());
        line("Data folder", AppPaths.directory().toAbsolutePath().toString());
        Settings settings;
        try {
            settings = Settings.load(AppPaths.settingsFile());
        } catch (IOException e) {
            line("Settings", "could not be read: " + e.getMessage());
            settings = Settings.defaults();
        }
        settings(settings);
        printers(settings);
        section("COM ports");
        line("Found", said(() -> String.join(", ", SerialConnection.portNames())));
        section("Running");
        line("Tray program", said(Diagnosis::tray));
        boolean serves = settings.web().serves();
        int port = settings.web().port();
        line("HTTP address", serves ? said(() -> web(port)) : "off");
        log();
        return text.toString();
    }

    private void settings(Settings settings) {
        DrawerConfig drawer = settings.drawer();
        section("Settings");
        line("Connection", drawer.type().name());
        line("Printer", drawer.printer());
        line("Network", drawer.host() + ":" + drawer.port());
        line("Serial", drawer.serialPort() + " at " + drawer.baud() + ", opened by " + drawer.serialOpening());
        line("Command", drawer.kick().language() + ", pin " + drawer.kick().pin() + ", " + drawer.kick().pulseMillis()
                + " ms" + (drawer.kick().custom().isEmpty() ? "" : ", custom bytes " + drawer.kick().custom()));
        line("Drawer state", settings.sense().asks()
                ? "asked, open is " + settings.sense().open() + ", alert after " + settings.sense().alertSeconds() + " s"
                + (drawer.answersStatus() ? "" : " - but this connection does not answer") : "not asked");
        line("Hotkey", settings.hotkey());
        line("Print watch", settings.watch() ? "on, " + settings.watchedPrinter() + ", documents: "
                + (settings.watchDocuments().isEmpty() ? "all" : settings.watchDocuments()) : "off");
        line("Secret number", settings.hasPin() ? "set" : "none");
        line("Cashiers", String.valueOf(settings.cashiers().size()));
        line("Limit without a sale", settings.noSaleLimit() == 0 ? "none" : String.valueOf(settings.noSaleLimit()));
        line("Web programs", settings.web().enabled() ? "on, port " + settings.web().port() + ", token "
                + (settings.web().token().isEmpty() ? "missing" : "set") : "off");
        line("Language", settings.language().name());
    }

    private void printers(Settings settings) {
        section("Printers");
        line("Installed", said(() -> String.join(", ", Printers.names())));
        line("Default", said(Printers::defaultName));
        List.of(settings.drawer().printer(), settings.watchedPrinter()).stream().filter(name -> !name.isEmpty()).distinct()
                .forEach(name -> line("\"" + name + "\"", said(() -> PrinterState.of(name)
                        .map(state -> "driver " + state.driver() + " (version " + state.driverVersion() + "), port "
                                + state.port() + ", " + state.jobs() + " jobs waiting, " + state.says())
                        .orElse("Windows has no such printer, or does not say"))));
    }

    private void log() {
        section("The log's last " + LOG_LINES + " lines");
        try {
            List<String> lines = new OpenLog(AppPaths.logFile()).lines();
            lines.stream().skip(Math.max(0, lines.size() - LOG_LINES)).forEach(l -> text.append(l).append(System.lineSeparator()));
            if (lines.isEmpty()) {
                text.append("empty").append(System.lineSeparator());
            }
        } catch (IOException e) {
            text.append("could not be read: ").append(e.getMessage()).append(System.lineSeparator());
        }
    }

    /** The tray program holds its lock while it runs. The lock is never made here: a report changes nothing. */
    private static String tray() {
        Path lock = AppPaths.lockFile();
        if (!Files.exists(lock)) {
            return "not running";
        }
        try (FileChannel channel = FileChannel.open(lock, StandardOpenOption.WRITE); FileLock held = channel.tryLock()) {
            return held == null ? "running" : "not running";
        } catch (OverlappingFileLockException e) {
            return "running";
        } catch (IOException e) {
            return "could not be told: " + e.getMessage();
        }
    }

    private static String web(int port) {
        try {
            HttpURLConnection asked = (HttpURLConnection) URI.create("http://127.0.0.1:" + port + "/status").toURL()
                    .openConnection(Proxy.NO_PROXY);
            asked.setConnectTimeout(1500);
            asked.setReadTimeout(1500);
            try (InputStream in = asked.getInputStream()) {
                String body = new String(in.readNBytes(200), StandardCharsets.UTF_8);
                return body.contains("\"running\":true") ? "answers on port " + port
                        : "another program answers on port " + port;
            } finally {
                asked.disconnect();
            }
        } catch (IOException | RuntimeException e) {
            return "does not answer on port " + port + ": " + e.getMessage();
        }
    }

    /** One answer; a failure - a missing native library, say - is the answer, and the rest of the report goes on. */
    private static String said(Supplier<String> answer) {
        try {
            return answer.get();
        } catch (RuntimeException | LinkageError e) {
            return "failed: " + e;
        }
    }

    private void section(String title) {
        text.append(System.lineSeparator()).append("== ").append(title).append(System.lineSeparator());
    }

    private void line(String what, String value) {
        text.append(what).append(": ").append(value == null || value.isEmpty() ? "-" : value).append(System.lineSeparator());
    }
}
