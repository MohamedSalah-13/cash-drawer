package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerException;
import com.hamza.cashdrawer.core.PrintWatcher;

import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.ComponentOrientation;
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

/** The program beside the clock: a menu that opens the drawer, the key that opens it from any window, and the settings. */
final class TrayApp {

    /** Jobs this close together are one receipt. */
    private static final long PRINT_QUIET_MILLIS = 2000;

    private final Licensing licensing = Licensing.ofThisBuild();
    private final DrawerService service = new DrawerService(new OpenLog(AppPaths.logFile()),
            () -> licensing.current().allowsOpening());
    /** One opening at a time, off the screen's thread and off the key's. */
    private final ExecutorService openings = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "cash-drawer-open");
        thread.setDaemon(true);
        return thread;
    });

    private volatile Settings settings;
    private TrayIcon icon;
    private GlobalHotkey hotkey;
    private PrintWatcher watcher;
    private LocalHttpServer webDoor;
    private volatile long lastPrintOpening;
    private SettingsDialog dialog;
    private LicenseDialog licenseDialog;
    private boolean askingPin;
    private FileChannel lock;

    /** Starts the tray program; false when it could not, said in a message. */
    boolean start() {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // the default look works
        }
        if (!SystemTray.isSupported()) {
            message(Messages.text("tray.unsupported"), JOptionPane.ERROR_MESSAGE);
            return false;
        }
        if (!alone()) {
            message(Messages.text("tray.running"), JOptionPane.INFORMATION_MESSAGE);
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
        menu.add(item("tray.license", this::showLicense));
        menu.addSeparator();
        menu.add(item("tray.exit", this::exit));

        icon = new TrayIcon(AppIcon.draw(32), Messages.text("app.name"), menu);
        icon.setImageAutoSize(true);
        icon.addActionListener(event -> openByHand(DrawerService.REASON_TRAY, true));
        try {
            SystemTray.getSystemTray().add(icon);
        } catch (Exception e) {
            message(Messages.text("tray.unsupported"), JOptionPane.ERROR_MESSAGE);
            return false;
        }
        registerHotkey();
        watchPrinter();
        openWebDoor();
        sayLicense();
        if (firstRun) {
            SwingUtilities.invokeLater(this::showSettings);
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

    /** At start: a trial says its days, and one that ended opens the licence window. Read off the screen's thread. */
    private void sayLicense() {
        openings.execute(() -> {
            Licensing.State now = licensing.current();
            if (now.kind() == Licensing.Kind.TRIAL) {
                icon.displayMessage(Messages.text("app.name"), Messages.text("license.state.trial", now.daysLeft()),
                        TrayIcon.MessageType.INFO);
            } else if (now.kind() == Licensing.Kind.ENDED) {
                showLicense();
            }
        });
    }

    /** An opening a person asked for - the menu, the icon or the key: the secret number first, where one is set. */
    private void openByHand(String reason, boolean sayOpened) {
        SwingUtilities.invokeLater(() -> {
            if (!settings.hasPin() || pinGiven(reason)) {
                open(reason, sayOpened);
            }
        });
    }

    /** Asks for the secret number; false when it was wrong, which is written in the log, or not given. */
    private boolean pinGiven(String reason) {
        if (askingPin) {
            return false;
        }
        askingPin = true;
        try {
            JPasswordField field = new JPasswordField(10);
            field.setComponentOrientation(ComponentOrientation.LEFT_TO_RIGHT);
            JOptionPane pane = new JOptionPane(new Object[]{Messages.text("pin.ask"), field},
                    JOptionPane.QUESTION_MESSAGE, JOptionPane.OK_CANCEL_OPTION);
            pane.applyComponentOrientation(ComponentOrientation.RIGHT_TO_LEFT);
            var window = pane.createDialog(Messages.text("app.name"));
            window.setAlwaysOnTop(true);
            window.addWindowFocusListener(new java.awt.event.WindowAdapter() {
                @Override
                public void windowGainedFocus(java.awt.event.WindowEvent event) {
                    field.requestFocusInWindow();
                }
            });
            window.setVisible(true);
            window.dispose();
            if (!Integer.valueOf(JOptionPane.OK_OPTION).equals(pane.getValue())) {
                return false;
            }
            char[] typed = field.getPassword();
            boolean right = Pin.matches(settings.pin(), typed);
            Pin.forget(typed);
            if (!right) {
                service.refusedForPin(reason);
                message(Messages.text("pin.wrong"), JOptionPane.ERROR_MESSAGE);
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
        SwingUtilities.invokeLater(() -> {
            if (dialog != null && dialog.isDisplayable()) {
                dialog.toFront();
                return;
            }
            if (settings.hasPin() && !pinGiven("settings")) {
                return;
            }
            dialog = new SettingsDialog(settings, service, saved -> {
                settings = saved;
                registerHotkey();
                watchPrinter();
                openWebDoor();
            });
            dialog.setVisible(true);
        });
    }

    private void showLicense() {
        SwingUtilities.invokeLater(() -> {
            if (licenseDialog != null && licenseDialog.isDisplayable()) {
                licenseDialog.toFront();
                return;
            }
            licenseDialog = new LicenseDialog(licensing, () -> { });
            licenseDialog.setVisible(true);
        });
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
        SystemTray.getSystemTray().remove(icon);
        System.exit(0);
    }

    private static MenuItem item(String key, Runnable action) {
        MenuItem item = new MenuItem(Messages.text(key));
        item.addActionListener(event -> action.run());
        return item;
    }

    private static void message(String text, int kind) {
        JOptionPane.showMessageDialog(null, text, Messages.text("app.name"), kind);
    }
}
