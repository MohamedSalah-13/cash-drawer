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
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * The program beside the clock: a menu that opens the drawer, the key that opens it from any window, and the settings.
 *
 * <p>The icon and its menu are AWT's, since JavaFX has no tray; the windows are JavaFX, themed by AtlantaFX.
 */
final class TrayApp {

    /** Jobs this close together are one receipt. */
    private static final long PRINT_QUIET_MILLIS = 2000;
    /** How often what waits for the log is written, as Excel may have let it go meanwhile. */
    private static final long LOG_SECONDS = 30;
    /** How often settings that could not be read are read again. */
    private static final long SETTINGS_SECONDS = 30;
    /** How long to wait before each new try at a watch that would not start or that stopped; the last repeats. */
    private static final long[] WATCH_RETRY_SECONDS = {5, 15, 30, 60};
    /** The name the update window and its folder carry. */
    private static final String UPDATER_NAME = "Cash Drawer";
    /** The releases an installed copy looks at, and the installer among each one's files. */
    private static final String RELEASES = "MohamedSalah-13/cash-drawer";
    private static final String INSTALLER = "CashDrawer-Setup-*.exe";

    private final OpenLog log = new OpenLog(AppPaths.logFile());
    private final DrawerService service = new DrawerService(log);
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

    /** Starts the print watch again after it failed; a watch that stopped is given back to it. */
    private final ScheduledExecutorService keeper = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "cash-drawer-keeper");
        thread.setDaemon(true);
        return thread;
    });
    /** Follows the drawer after an opening; the one that asks the printer, so that two never ask at once. */
    private final ExecutorService sensing = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "cash-drawer-sense");
        thread.setDaemon(true);
        return thread;
    });
    private final DrawerFollower follower = new DrawerFollower(sensing, System::nanoTime, Thread::sleep);

    /** Guards the watch, its tries and its generation: the settings, the keeper and the watch's own thread meet here. */
    private final Object watchLock = new Object();

    private volatile Settings settings;
    private TrayIcon icon;
    private GlobalHotkey hotkey;
    private PrintWatcher watcher;
    /**
     * Counts the watches the settings asked for; a try or an end of an older one is ignored, and its jobs open nothing.
     * Written with the watch's lock held.
     */
    private volatile int watchGeneration;
    private int watchTries;
    private ScheduledFuture<?> watchRetry;
    /** What has stopped, for the tray's icon and its tooltip. */
    private volatile boolean watchDown;
    private volatile boolean hotkeyDown;
    private volatile boolean webDown;
    /**
     * Why the settings could not be read, while they could not. The program runs on the defaults meanwhile, which open
     * nothing, and keeps its settings window shut: saving from it would put the defaults in place of the settings.
     */
    private volatile String settingsUnread;
    private volatile ScheduledFuture<?> settingsRetry;
    /** The log's lines written again that the tray has said. */
    private final AtomicInteger restoredSaid = new AtomicInteger();
    /** An opening by hand waits to be tried, or is being tried: another is not asked for meanwhile. */
    private final AtomicBoolean byHandWaiting = new AtomicBoolean();
    private final Object healthLock = new Object();
    private LocalHttpServer webDoor;
    private volatile long lastPrintOpening;
    /** Touched on the JavaFX thread only. */
    private SettingsWindow window;
    private boolean askingPin;
    private UpdatePrompt updates;
    private FileChannel lock;

    /** Starts the tray program; false when it could not, said in a message. */
    boolean start() {
        // The language first: what could not start is said in it too.
        try {
            settings = Settings.load(AppPaths.settingsFile());
        } catch (IOException e) {
            settings = Settings.defaults();
            settingsUnread = reason(e);
        }
        Messages.use(settings.language());
        Fx.start();
        if (!SystemTray.isSupported()) {
            sayAndWait(Messages.text("tray.unsupported"), Alert.AlertType.ERROR);
            return false;
        }
        if (!alone()) {
            sayAndWait(Messages.text("tray.running"), Alert.AlertType.INFORMATION);
            return false;
        }
        // The installer leaves the settings file empty, so that only an administrator may fill it.
        boolean firstRun = !Files.exists(AppPaths.settingsFile()) || isEmpty(AppPaths.settingsFile());
        icon = new TrayIcon(AppIcon.draw(32), Messages.text("app.name"), menu());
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
        // At once too: lines an earlier run or a command left waiting show on the icon from the start.
        keeper.scheduleWithFixedDelay(this::keepLog, 0, LOG_SECONDS, TimeUnit.SECONDS);
        // Lines only this process holds go to a file before it ends: from the menu, for an update, or with Windows.
        Runtime.getRuntime().addShutdownHook(new Thread(log::flush, "cash-drawer-log"));
        if (settingsUnread != null) {
            icon.displayMessage(Messages.text("app.name"), unreadSettings(), TrayIcon.MessageType.ERROR);
            settingsRetry = keeper.scheduleWithFixedDelay(this::rereadSettings, SETTINGS_SECONDS, SETTINGS_SECONDS,
                    TimeUnit.SECONDS);
        }
        Platform.runLater(() -> updates = UpdatePrompt.create(updater, null)
                .language(Messages.arabic() ? "ar" : "en")
                .onExit(this::exit)
                .start());
        if (firstRun) {
            showSettings();
        }
        return true;
    }

    /** The icon's menu, in the language of now. */
    private PopupMenu menu() {
        PopupMenu menu = new PopupMenu();
        menu.add(item("tray.open", () -> openByHand(DrawerService.REASON_TRAY, true)));
        menu.addSeparator();
        menu.add(item("tray.settings", this::showSettings));
        menu.add(item("tray.log", this::showLog));
        menu.add(item("tray.report", this::showReport));
        menu.add(item("tray.updates", () -> Platform.runLater(() -> updates.checkNow())));
        menu.addSeparator();
        menu.add(item("tray.exit", this::exit));
        return menu;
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
            // A cashier who presses again while the printer is slow asks for one opening, not one more each time -
            // looked at before the secret number is asked for, or a second prompt would ask for a second opening.
            if (!byHandWaiting.compareAndSet(false, true)) {
                icon.displayMessage(Messages.text("app.name"), Messages.text("tray.opening"), TrayIcon.MessageType.INFO);
                return;
            }
            boolean handedOn = false;
            try {
                Settings now = settings;
                Optional<String> who = now.asksToOpen() ? numberOf(reason, now::whose) : Optional.of("");
                if (who.isPresent()) {
                    open(reason, "", who.get(), sayOpened);
                    handedOn = true;
                }
            } finally {
                if (!handedOn) {
                    byHandWaiting.set(false);
                }
            }
        });
    }

    /** Whether the owner's secret number was given: a cashier's opens the drawer, never the settings. */
    private boolean ownersNumberGiven(String reason) {
        Settings now = settings;
        return numberOf(reason, typed -> Pin.matches(now.pin(), typed) ? Optional.of("") : Optional.empty()).isPresent();
    }

    /**
     * Asks for a secret number on the JavaFX thread and answers whose it is, as {@code whose} knows; nothing when it was
     * nobody's, which is logged, or not given.
     */
    private Optional<String> numberOf(String reason, Function<char[], Optional<String>> whose) {
        if (askingPin) {
            return Optional.empty();
        }
        askingPin = true;
        try {
            Optional<char[]> typed = new PinPrompt(window != null && window.isShowing() ? window : null).ask();
            if (typed.isEmpty()) {
                return Optional.empty();
            }
            Optional<String> who = whose.apply(typed.get());
            Pin.forget(typed.get());
            if (who.isEmpty()) {
                service.refusedForPin(reason);
                sayLog();
                Fx.say(null, Alert.AlertType.ERROR, Messages.text("pin.wrong"));
            }
            return who;
        } finally {
            askingPin = false;
        }
    }

    private void open(String reason, String reference, String cashier, boolean sayOpened) {
        Settings now = settings;
        // An opening by hand holds byHandWaiting from before its secret number until it is done.
        boolean byHand = reason.equals(DrawerService.REASON_HOTKEY) || reason.equals(DrawerService.REASON_TRAY);
        long asked = System.nanoTime();
        openings.execute(() -> {
            try {
                service.open(now.drawer(), reason, reference, cashier, asked);
                followDrawer(now);
                if (sayOpened) {
                    icon.displayMessage(Messages.text("app.name"), Messages.text("tray.opened"), TrayIcon.MessageType.NONE);
                }
            } catch (DrawerException e) {
                // Without its settings the drawer has no printer: that is not what to look into.
                icon.displayMessage(Messages.text("app.name"), settingsUnread != null ? unreadSettings() : Messages.of(e),
                        TrayIcon.MessageType.ERROR);
                return;
            } finally {
                if (byHand) {
                    byHandWaiting.set(false);
                }
                sayLog();
            }
            if (byHand) {
                warnOfTooMany(now.noSaleLimit());
            }
        });
    }

    /** Says that today's openings without a sale are more than the owner allows. Off the JavaFX thread: it reads the log. */
    private void warnOfTooMany(int limit) {
        if (limit <= 0) {
            return;
        }
        try {
            int today = OpenReport.of(log.entries(), LocalDate.now()).withoutSale();
            if (today > limit) {
                icon.displayMessage(Messages.text("app.name"), Messages.text("tray.nosale", today, limit),
                        TrayIcon.MessageType.WARNING);
            }
        } catch (IOException e) {
            System.err.println("The log could not be counted: " + e.getMessage());
        }
    }

    /** After an opening, asks the printer until the drawer is closed, where the settings say so. */
    private void followDrawer(Settings now) {
        follower.opened(now.drawer(), now.sense(), now.drawer()::drawerLine, new DrawerSense.Events() {
            @Override
            public void closed(long seconds) {
                service.closed(seconds);
            }

            @Override
            public void leftOpen(long seconds) {
                service.leftOpen(seconds);
                icon.displayMessage(Messages.text("app.name"), Messages.text("tray.leftopen", seconds),
                        TrayIcon.MessageType.WARNING);
            }

            @Override
            public void noStatus() {
                icon.displayMessage(Messages.text("app.name"), Messages.text("tray.nostatus"),
                        TrayIcon.MessageType.WARNING);
            }
        });
    }

    private void registerHotkey() {
        if (hotkey != null) {
            hotkey.close();
            hotkey = null;
        }
        String text = settings.hotkey();
        hotkeyDown = false;
        if (!text.isEmpty()) {
            Optional<Hotkey> parsed = Hotkey.parse(text);
            if (parsed.isEmpty()) {
                hotkeyDown = true;
                icon.displayMessage(Messages.text("app.name"), Messages.text("tray.hotkey.invalid", text),
                        TrayIcon.MessageType.WARNING);
            } else {
                // The key says nothing when the drawer opens: the cashier hears the drawer.
                hotkey = GlobalHotkey.register(parsed.get(), () -> openByHand(DrawerService.REASON_HOTKEY, false));
                if (!hotkey.registered()) {
                    hotkeyDown = true;
                    icon.displayMessage(Messages.text("app.name"), Messages.text("tray.hotkey.failed", text),
                            TrayIcon.MessageType.WARNING);
                }
            }
        }
        showHealth();
    }

    /** Starts, moves or stops the watch of the printer whose jobs open the drawer, as the settings now say. */
    private void watchPrinter() {
        synchronized (watchLock) {
            watchGeneration++;
            if (watchRetry != null) {
                watchRetry.cancel(false);
                watchRetry = null;
            }
            if (watcher != null) {
                watcher.close();
                watcher = null;
            }
            watchTries = 0;
            boolean wasDown = watchDown;
            watchDown = false;
            if (settings.watch()) {
                startWatch(watchGeneration, wasDown);
            } else {
                showHealth();
            }
        }
    }

    /**
     * One try at the watch; a refusal is said the first time and tried again later. Windows may take ten seconds to
     * answer: the keeper's tries wait without the watch's lock, so that a save meanwhile is not held, and a try the
     * settings overtook is dropped.
     */
    private void startWatch(int generation, boolean wasDown) {
        String printer = settings.watchedPrinter();
        PrintWatcher started = null;
        DrawerException refused = null;
        try {
            started = PrintWatcher.watch(printer, job -> {
                        // A watch the settings replaced may still run a moment: it opens nothing.
                        if (generation == watchGeneration) {
                            openForAPrint(job);
                        }
                    },
                    () -> keeper.execute(() -> watchBegan(generation, printer)),
                    failure -> keeper.execute(() -> watchStopped(generation, printer)));
        } catch (DrawerException e) {
            refused = e;
        }
        synchronized (watchLock) {
            if (generation == watchGeneration) {
                tried(generation, printer, wasDown, started, refused);
                return;
            }
        }
        if (started != null) {
            started.close();
        }
    }

    /** What a try of the watch the settings still ask for came to. Holds the watch's lock. */
    private void tried(int generation, String printer, boolean wasDown, PrintWatcher started, DrawerException refused) {
        if (refused != null) {
            if (!wasDown) {
                icon.displayMessage(Messages.text("app.name"),
                        Messages.text("tray.watch.failed", printer, Messages.of(refused)), TrayIcon.MessageType.WARNING);
            }
            watchDown = true;
            retryWatch(generation);
        } else {
            watcher = started;
            if (started.watching()) {
                watchRuns(printer, wasDown);
            } else {
                // No answer from Windows yet, as of a printer shared by a computer that is off. Nothing to try again:
                // this watch says itself whether it began or was refused.
                if (!wasDown) {
                    icon.displayMessage(Messages.text("app.name"), Messages.text("tray.watch.waiting", printer),
                            TrayIcon.MessageType.WARNING);
                }
                watchDown = true;
            }
        }
        showHealth();
    }

    private void watchRuns(String printer, boolean wasDown) {
        watchDown = false;
        watchTries = 0;
        if (wasDown) {
            icon.displayMessage(Messages.text("app.name"), Messages.text("tray.watch.back", printer),
                    TrayIcon.MessageType.INFO);
        }
    }

    /** Windows answered at last for a printer it had not answered for in time, and the watch runs. */
    private void watchBegan(int generation, String printer) {
        synchronized (watchLock) {
            if (generation != watchGeneration || !watchDown) {
                return;
            }
            watchRuns(printer, true);
            showHealth();
        }
    }

    /**
     * The watch ended on its own - the spooler restarted, the printer went - or was refused after a long wait: said
     * once, unless it was known not to run, and tried again.
     */
    private void watchStopped(int generation, String printer) {
        synchronized (watchLock) {
            if (generation != watchGeneration) {
                return;
            }
            watcher = null;
            if (!watchDown) {
                icon.displayMessage(Messages.text("app.name"), Messages.text("tray.watch.lost", printer),
                        TrayIcon.MessageType.WARNING);
            }
            watchDown = true;
            showHealth();
            retryWatch(generation);
        }
    }

    private void retryWatch(int generation) {
        long seconds = WATCH_RETRY_SECONDS[Math.min(watchTries++, WATCH_RETRY_SECONDS.length - 1)];
        watchRetry = keeper.schedule(() -> {
            synchronized (watchLock) {
                if (generation != watchGeneration) {
                    return;
                }
                watchRetry = null;
            }
            startWatch(generation, true);
        }, seconds, TimeUnit.SECONDS);
    }

    /**
     * The tray's icon and tooltip as things stand: a red mark, and what stopped, while anything has. One thread at a
     * time, so that none draws what it saw over what a later one saw.
     */
    private void showHealth() {
        synchronized (healthLock) {
            drawHealth();
        }
    }

    private void drawHealth() {
        String key = settings.hotkey();
        StringBuilder tip = new StringBuilder(key.isEmpty() ? Messages.text("tray.tooltip.nokey")
                : Messages.text("tray.tooltip", key));
        if (watchDown) {
            tip.append('\n').append(Messages.text("tray.problem.watch"));
        }
        if (hotkeyDown) {
            tip.append('\n').append(Messages.text("tray.problem.hotkey"));
        }
        if (webDown) {
            tip.append('\n').append(Messages.text("tray.problem.web"));
        }
        if (settingsUnread != null) {
            tip.append('\n').append(Messages.text("tray.problem.settings"));
        }
        OpenLog.Backlog backlog = log.backlog();
        if (backlog.behind()) {
            tip.append('\n').append(Messages.text("tray.problem.log", backlog.waiting() + backlog.unwritten()));
        }
        boolean down = watchDown || hotkeyDown || webDown || settingsUnread != null || backlog.behind();
        icon.setImage(down ? AppIcon.drawWarning(32) : AppIcon.draw(32));
        icon.setToolTip(tip.toString());
    }

    /** Writes what waits for the log, and shows what still does. On the keeper, every {@link #LOG_SECONDS}. */
    private void keepLog() {
        try {
            log.flush();
            sayLog();
        } catch (RuntimeException e) {
            // Tried again next time: a task that throws is never run again.
        }
    }

    /** Shows on the icon what is not in the log yet, and says once of lines written again after they went missing. */
    private void sayLog() {
        int restored = log.backlog().restored();
        int said = restoredSaid.getAndAccumulate(restored, Math::max);
        if (restored > said) {
            icon.displayMessage(Messages.text("app.name"), Messages.text("tray.log.restored", restored - said),
                    TrayIcon.MessageType.WARNING);
        }
        showHealth();
    }

    /** Opens, moves or shuts the door a web program opens the drawer through, as the settings now say. */
    private void openWebDoor() {
        if (webDoor != null) {
            webDoor.close();
            webDoor = null;
        }
        Settings.Web web = settings.web();
        webDown = false;
        if (web.serves()) {
            try {
                // The page waits for the answer, so the drawer is opened on the request's own thread.
                webDoor = new LocalHttpServer(web.port(), web.token(), (reason, reference, asked) -> {
                    Settings now = settings;
                    try {
                        service.open(now.drawer(), reason, reference, "", asked);
                    } finally {
                        sayLog();
                    }
                    followDrawer(now);
                }, () -> settings.drawer().type());
            } catch (IOException | RuntimeException e) {
                webDown = true;
                icon.displayMessage(Messages.text("app.name"), Messages.text("tray.web.failed", web.port()),
                        TrayIcon.MessageType.WARNING);
            }
        }
        showHealth();
    }

    /** One opening for a receipt, though a program may send it as two jobs or three. A sale asks no secret number. */
    private void openForAPrint(PrintWatcher.Job job) {
        // A report printed on the receipts' printer is no sale, and does not make the receipt after it wait.
        if (!new DocumentFilter(settings.watchDocuments()).accepts(job.document())) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastPrintOpening < PRINT_QUIET_MILLIS) {
            return;
        }
        lastPrintOpening = now;
        open(DrawerService.REASON_PRINT, job.document(), "", false);
    }

    /** The settings, behind the secret number where one is set: they are where it is removed. */
    private void showSettings() {
        Platform.runLater(() -> {
            if (window != null && window.isShowing()) {
                window.toFront();
                return;
            }
            if (settingsUnread != null) {
                Fx.say(null, Alert.AlertType.ERROR, unreadSettings());
                return;
            }
            if (settings.hasPin() && !ownersNumberGiven("settings")) {
                return;
            }
            window = new SettingsWindow(settings, SettingsWindow.Machine.thisComputer(), service,
                    new SettingsWindow.Updates(installedVersion(), () -> updates.checkNow()),
                    this::follow);
            window.show();
            window.toFront();
        });
    }

    /** Runs as {@code now} says from here on: its language, menu, key, print watch and web door. */
    private void follow(Settings now) {
        settings = now;
        follower.settingsChanged();
        Messages.use(now.language());
        icon.setPopupMenu(menu());
        registerHotkey();
        watchPrinter();
        openWebDoor();
    }

    /** Reads the settings that could not be read, again; once they can, the program follows them. On the keeper. */
    private void rereadSettings() {
        Settings read;
        try {
            read = Settings.load(AppPaths.settingsFile());
        } catch (IOException e) {
            settingsUnread = reason(e);
            return;
        } catch (RuntimeException e) {
            // Tried again next time: a task that throws is never run again.
            return;
        }
        settingsRetry.cancel(false);
        Platform.runLater(() -> {
            settingsUnread = null;
            follow(read);
            icon.displayMessage(Messages.text("app.name"), Messages.text("tray.settings.read"),
                    TrayIcon.MessageType.INFO);
        });
    }

    /** What to say while the settings could not be read: which file, and why. */
    private String unreadSettings() {
        return Messages.text("tray.settings.unread", AppPaths.settingsFile(), settingsUnread);
    }

    /** Why a file could not be read, without its name: the message says that. */
    private static String reason(IOException e) {
        if (e instanceof AccessDeniedException) {
            return "access denied";
        }
        if (e instanceof FileSystemException failed && failed.getReason() != null) {
            return failed.getReason();
        }
        return e.getMessage();
    }

    private String installedVersion() {
        return updater.currentVersion().map(Object::toString).orElse(Messages.text("settings.updates.dev"));
    }

    /**
     * Opens a copy of the log, made now: Excel keeps the file it opened from being written, and the copy is what it
     * holds, never the log the next opening goes into.
     */
    private void showLog() {
        try {
            Optional<Path> copy = log.copyForReading(Path.of(System.getProperty("java.io.tmpdir"), "CashDrawer"));
            if (copy.isEmpty()) {
                icon.displayMessage(Messages.text("app.name"), Messages.text("tray.log.none"), TrayIcon.MessageType.INFO);
                return;
            }
            Desktop.getDesktop().open(copy.get().toFile());
        } catch (Exception e) {
            icon.displayMessage(Messages.text("app.name"), String.valueOf(e.getMessage()), TrayIcon.MessageType.ERROR);
        }
    }

    /**
     * The day's openings, behind the owner's number where there is one: a cashier who knows how many openings the owner
     * counts knows how many more there may be.
     */
    private void showReport() {
        Platform.runLater(() -> {
            Settings now = settings;
            if (now.hasPin() && !ownersNumberGiven("report")) {
                return;
            }
            Thread reading = new Thread(() -> {
                try {
                    List<OpenLog.Entry> entries = log.entries();
                    Platform.runLater(() -> {
                        ReportWindow report = new ReportWindow(entries, LocalDate.now(), now.noSaleLimit());
                        report.show();
                        report.toFront();
                    });
                } catch (IOException e) {
                    icon.displayMessage(Messages.text("app.name"), String.valueOf(e.getMessage()), TrayIcon.MessageType.ERROR);
                }
            }, "cash-drawer-report");
            reading.setDaemon(true);
            reading.start();
        });
    }

    /** Ends the program: from the menu, or once an update's installer waits for it to close. */
    private void exit() {
        keeper.shutdownNow();
        sensing.shutdownNow();
        if (hotkey != null) {
            hotkey.close();
        }
        synchronized (watchLock) {
            watchGeneration++;
            if (watcher != null) {
                watcher.close();
            }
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

    private static boolean isEmpty(java.nio.file.Path file) {
        try {
            return Files.size(file) == 0;
        } catch (IOException e) {
            return false;
        }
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
