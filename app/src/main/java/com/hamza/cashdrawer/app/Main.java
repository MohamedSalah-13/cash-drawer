package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerException;
import com.hamza.cashdrawer.core.PrintWatcher;
import com.hamza.cashdrawer.core.Printers;
import com.hamza.cashdrawer.core.SerialConnection;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * With no argument, the program beside the clock. With one, a command that does its work and ends - which is how another
 * program opens the drawer: it runs {@code cash-drawer open} after it saves a sale.
 */
public final class Main {

    static final int OK = 0;
    static final int FAILED = 1;
    static final int USAGE = 2;

    private Main() {
    }

    public static void main(String[] args) {
        AppPaths.adoptUserFiles();
        if (args.length == 0) {
            if (!new TrayApp().start()) {
                System.exit(FAILED);
            }
            return;
        }
        System.exit(run(args, new DrawerService(new OpenLog(AppPaths.logFile())), System.out, System.err));
    }

    /** Runs one command, and answers the process's exit code: 0 done, 1 failed, 2 not a command. */
    static int run(String[] args, DrawerService service, PrintStream out, PrintStream err) {
        String command = args[0].toLowerCase();
        return switch (command) {
            case "open" -> open(service, args.length > 1 ? args[1] : DrawerService.REASON_COMMAND, out, err);
            case "printers" -> list(Printers.names(), out);
            case "ports" -> list(SerialConnection.portNames(), out);
            case "watch" -> watch(args.length > 1 ? args[1] : null, out, err);
            case "where" -> {
                out.println(AppPaths.directory().toAbsolutePath());
                yield OK;
            }
            case "apply-settings" -> applySettings(args, err);
            case "help", "-h", "--help", "/?" -> {
                usage(out);
                yield OK;
            }
            default -> {
                err.println("Unknown command: " + args[0]);
                usage(err);
                yield USAGE;
            }
        };
    }

    private static int open(DrawerService service, String reason, PrintStream out, PrintStream err) {
        Settings settings;
        try {
            settings = Settings.load(AppPaths.settingsFile());
        } catch (IOException e) {
            err.println("The settings could not be read: " + e.getMessage());
            return FAILED;
        }
        try {
            service.open(settings.drawer(), reason);
            out.println("The drawer was sent its command.");
            return OK;
        } catch (DrawerException e) {
            err.println("The drawer did not open: " + e.getMessage());
            return FAILED;
        }
    }

    /**
     * Says each job added to a printer's queue until the process is stopped, and opens nothing: how a technician sees
     * whether an accounting program's receipts reach the queue this program would watch.
     */
    private static int watch(String named, PrintStream out, PrintStream err) {
        String printer = named;
        if (printer == null || printer.isBlank()) {
            try {
                Settings settings = Settings.load(AppPaths.settingsFile());
                printer = settings.watchPrinter().isEmpty() ? settings.drawer().printer() : settings.watchPrinter();
            } catch (IOException e) {
                err.println("The settings could not be read: " + e.getMessage());
                return FAILED;
            }
        }
        try (PrintWatcher watcher = PrintWatcher.watch(printer,
                job -> out.println(LocalTime.now().truncatedTo(ChronoUnit.SECONDS) + "  job " + job.id() + "  "
                        + job.document()))) {
            out.println("Watching " + watcher.printer() + ". Print something to it; Ctrl+C stops.");
            Thread.currentThread().join();
            return OK;
        } catch (DrawerException e) {
            err.println("The printer is not watched: " + e.getMessage());
            return FAILED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return OK;
        }
    }

    /**
     * Puts the settings a cashier's settings window wrote to {@code args[1]} in place of this computer's. What the
     * window runs as an administrator, after Windows asked: only an administrator may write the settings.
     */
    private static int applySettings(String[] args, PrintStream err) {
        if (args.length != 2) {
            err.println("Usage: apply-settings <file>");
            return USAGE;
        }
        try {
            Settings.load(Path.of(args[1])).save(AppPaths.settingsFile());
            return OK;
        } catch (IOException | RuntimeException e) {
            err.println("The settings were not saved: " + e.getMessage());
            return FAILED;
        }
    }

    private static int list(List<String> names, PrintStream out) {
        names.forEach(out::println);
        return OK;
    }

    private static void usage(PrintStream out) {
        out.println("""
                Cash Drawer
                  (no argument)    start beside the clock: menu, hotkey, settings
                  open [reason]    open the drawer now; the reason is written in the log
                  printers         list this computer's printers
                  ports            list this computer's serial (COM) ports
                  watch [printer]  show each job added to a printer's queue, opening nothing
                  where            print the folder holding the settings and the log
                Exit code: 0 opened, 1 failed, 2 unknown command.""");
    }
}
