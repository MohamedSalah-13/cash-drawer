package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerException;
import com.hamza.cashdrawer.core.PrintWatcher;
import com.hamza.updater.AppUpdater;
import com.hamza.updater.InstallerKind;
import com.hamza.updater.ReleaseSource;
import com.hamza.updater.fx.UpdatePrompt;
import javafx.application.Platform;
import javafx.scene.control.Alert;

import java.awt.Desktop;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The program beside the clock: a menu that opens the drawer, the key that opens it from any window, and the settings.
 *
 * <p>The icon and its menu are AWT's, since JavaFX has no tray; the windows are JavaFX, themed by AtlantaFX.
 */
final class TrayApp {

    /** Jobs this close together are one receipt. */
    private static final long PRINT_QUIET_MILLIS = 2000;
    /** The name the update window and its folder carry. */
    private static final String UPDATER_NAME = "Cash Drawer";
    /** The releases an installed copy looks at, and the installer among each one's files. */
    private static final String RELEASES = "MohamedSalah-13/cash-drawer";
    private static final String INSTALLER = "CashDrawer-Setup-*.exe";

    private final DrawerService service = new DrawerService(new OpenLog(AppPaths.logFile()));
    /** One opening at a time, off the JavaFX thread and off the key's. */
    private final ExecutorService openings = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "cash-drawer-open");
        thread.setDaemon(true);
        return thread;
    });
    private final AppUpdater updater = AppUpdater.builder(UPDATER_NAME)
            .source(ReleaseSource.github(RELEASES).asset(INSTALLER))
            .installer(InstallerKind.INNO_SETUP)
            .build();

    private volatile Settings settings;
    private TrayIcon icon;
    private GlobalHotkey hotkey;
    private PrintWatcher watcher;
    private LocalHttpServer webDoor;
    private volatile long lastPrintOpening;
    /** Touched on the JavaFX thread only. */
    private SettingsWindow window;
    private boolean askingPin;
    private UpdatePrompt updates;
    private FileChannel lock;

    /** Starts the tray program; false when it could not, said in a message. */
    boolean start() {
        Fx.start();
        if (!SystemTray.isSupported()) {
            sayAndWait(Messages.text("tray.unsupported"), Alert.AlertType.ERROR);
            return false;
        }
        if (!alone()) {
            sayAndWait(Messages.text("tray.running"), Alert.AlertType.INFORMATION);
            return false;
        }
        boolean firstRun = !Files.exists(AppPaths.settingsFile());
        try {
            settings = Settings.load(AppPaths.settingsFile());
        } catch (IOException e) {
            settings = Settings.defaults();
        }

        PopupMenu menu = new PopupMenu();
        menu.add(item("tray.open", () -> openByHand(DrawerService.REASON_TRAY, true)));
        menu.addSeparator();
        menu.add(item("tray.settings", this::showSettings));
        menu.add(item("tray.log", this::showLog));
        menu.add(item("tray.updates", () -> Platform.runLater(() -> updates.checkNow())));
        menu.addSeparator();
        menu.add(item("tray.exit", this::exit));

        icon = new TrayIcon(AppIcon.draw(32), Messages.text("app.name"), menu);
        icon.setImageAutoSize(true);
        icon.addActionListener(event -> openByHand(DrawerService.REASON_TRAY, true));
        try {
            SystemTray.getSystemTray().add(icon);
        } catch (Exception e) {
            sayAndWait(Messages.text("tray.unsupported"), Alert.AlertType.ERROR);
            return false;
        }
        registerHotkey();
        watchPrinter();
        openWebDoor();
        Platform.runLater(() -> updates = UpdatePrompt.create(updater, null)
                .language("ar")
                .onExit(this::exit)
                .start());
        if (firstRun) {
            showSettings();
        }
        return true;
    }

    /** Whether this is the only tray program of this folder: two would each answer the key. */
    private boolean alone() {
        try {
            Files.createDirectories(AppPaths.directory());
            lock = FileChannel.open(AppPaths.lockFile(), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            FileLock held = lock.tryLock();
            return held != null;
        } catch (IOException | RuntimeException e) {
            return true;
        }
    }

    /** An opening a person asked for - the menu, the icon or the key: the secret number first, where one is set. */
    private void openByHand(String reason, boolean sayOpened) {
        Platform.runLater(() -> {
            if (!settings.hasPin() || pinGiven(reason)) {
                open(reason, sayOpened);
            }
        });
    }

    /** Asks for the secret number on the JavaFX thread; false when it was wrong, which is logged, or not given. */
    private boolean pinGiven(String reason) {
        if (askingPin) {
            return false;
        }
        askingPin = true;
        try {
            Optional<char[]> typed = new PinPrompt(window != null && window.isShowing() ? window : null).ask();
            if (typed.isEmpty()) {
                return false;
            }
            boolean right = Pin.matches(settings.pin(), typed.get());
            Pin.forget(typed.get());
            if (!right) {
                service.refusedForPin(reason);
                Fx.say(null, Alert.AlertType.ERROR, Messages.text("pin.wrong"));
            }
            return right;
        } finally {
            askingPin = false;
        }
    }

    private void open(String reason, boolean sayOpened) {
        Settings now = settings;
        openings.execute(() -> {
            try {
                service.open(now.drawer(), reason);
                if (sayOpened) {
                    icon.displayMessage(Messages.text("app.name"), Messages.text("tray.opened"), TrayIcon.MessageType.NONE);
                }
            } catch (DrawerException e) {
                icon.displayMessage(Messages.text("app.name"), Messages.of(e), TrayIcon.MessageType.ERROR);
            }
        });
    }

    private void registerHotkey() {
        if (hotkey != null) {
            hotkey.close();
            hotkey = null;
        }
        String text = settings.hotkey();
        icon.setToolTip(text.isEmpty() ? Messages.text("tray.tooltip.nokey") : Messages.text("tray.tooltip", text));
        if (text.isEmpty()) {
            return;
        }
        Optional<Hotkey> parsed = Hotkey.parse(text);
        if (parsed.isEmpty()) {
            icon.displayMessage(Messages.text("app.name"), Messages.text("tray.hotkey.invalid", text),
                    TrayIcon.MessageType.WARNING);
            return;
        }
        // The key says nothing when the drawer opens: the cashier hears the drawer.
        hotkey = GlobalHotkey.register(parsed.get(), () -> openByHand(DrawerService.REASON_HOTKEY, false));
        if (!hotkey.registered()) {
            icon.displayMessage(Messages.text("app.name"), Messages.text("tray.hotkey.failed", text),
                    TrayIcon.MessageType.WARNING);
        }
    }

    /** Starts, moves or stops the watch of the printer whose jobs open the drawer, as the settings now say. */
    private void watchPrinter() {
        if (watcher != null) {
            watcher.close();
            watcher = null;
        }
        if (!settings.watch()) {
            return;
        }
        String printer = settings.watchedPrinter();
        try {
            watcher = PrintWatcher.watch(printer, job -> openForAPrint());
        } catch (DrawerException e) {
            icon.displayMessage(Messages.text("app.name"), Messages.text("tray.watch.failed", printer, Messages.of(e)),
                    TrayIcon.MessageType.WARNING);
        }
    }

    /** Opens, moves or shuts the door a web program opens the drawer through, as the settings now say. */
    private void openWebDoor() {
        if (webDoor != null) {
            webDoor.close();
            webDoor = null;
        }
        Settings.Web web = settings.web();
        if (!web.serves()) {
            return;
        }
        try {
            // The page waits for the answer, so the drawer is opened on the request's own thread.
            webDoor = new LocalHttpServer(web.port(), web.token(), reason -> service.open(settings.drawer(), reason));
        } catch (IOException | RuntimeException e) {
            icon.displayMessage(Messages.text("app.name"), Messages.text("tray.web.failed", web.port()),
                    TrayIcon.MessageType.WARNING);
        }
    }

    /** One opening for a receipt, though a program may send it as two jobs or three. A sale asks no secret number. */
    private void openForAPrint() {
        long now = System.currentTimeMillis();
        if (now - lastPrintOpening < PRINT_QUIET_MILLIS) {
            return;
        }
        lastPrintOpening = now;
        open(DrawerService.REASON_PRINT, false);
    }

    /** The settings, behind the secret number where one is set: they are where it is removed. */
    private void showSettings() {
        Platform.runLater(() -> {
            if (window != null && window.isShowing()) {
                window.toFront();
                return;
            }
            if (settings.hasPin() && !pinGiven("settings")) {
                return;
            }
            window = new SettingsWindow(settings, SettingsWindow.Machine.thisComputer(), service,
                    new SettingsWindow.Updates(installedVersion(), () -> updates.checkNow()),
                    saved -> {
                        settings = saved;
                        registerHotkey();
                        watchPrinter();
                        openWebDoor();
                    });
            window.show();
            window.toFront();
        });
    }

    private String installedVersion() {
        return updater.currentVersion().map(Object::toString).orElse(Messages.text("settings.updates.dev"));
    }

    private void showLog() {
        if (!Files.exists(AppPaths.logFile())) {
            icon.displayMessage(Messages.text("app.name"), Messages.text("tray.log.none"), TrayIcon.MessageType.INFO);
            return;
        }
        try {
            Desktop.getDesktop().open(AppPaths.logFile().toFile());
        } catch (Exception e) {
            icon.displayMessage(Messages.text("app.name"), String.valueOf(e.getMessage()), TrayIcon.MessageType.ERROR);
        }
    }

    /** Ends the program: from the menu, or once an update's installer waits for it to close. */
    private void exit() {
        if (hotkey != null) {
            hotkey.close();
        }
        if (watcher != null) {
            watcher.close();
        }
        if (webDoor != null) {
            webDoor.close();
        }
        if (icon != null) {
            SystemTray.getSystemTray().remove(icon);
        }
        Platform.exit();
        System.exit(0);
    }

    private static MenuItem item(String key, Runnable action) {
        MenuItem item = new MenuItem(Messages.text(key));
        item.addActionListener(event -> action.run());
        return item;
    }

    /** A message before the tray icon exists, waited for so the program does not end under it. */
    private static void sayAndWait(String text, Alert.AlertType kind) {
        Fx.andWait(() -> {
            Fx.say(null, kind, text);
            return null;
        });
    }
}
