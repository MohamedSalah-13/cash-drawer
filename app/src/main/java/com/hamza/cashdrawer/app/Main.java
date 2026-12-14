package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerException;
import com.hamza.cashdrawer.core.PrintWatcher;
import com.hamza.cashdrawer.core.Printers;
import com.hamza.cashdrawer.core.SerialConnection;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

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
            case "open" -> open(service, args.length > 1 ? args[1] : "", out, err);
            case "printers" -> list(Printers.names(), out);
            case "ports" -> list(SerialConnection.portNames(), out);
            case "watch" -> watch(args.length > 1 ? args[1] : null, out, err);
            case "where" -> {
                out.println(AppPaths.directory().toAbsolutePath());
                yield OK;
            }
            case "report" -> report(args.length > 1 ? args[1] : null, service, out, err);
            case "diagnose" -> diagnose(args.length > 1 ? args[1] : null, out, err);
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

    /**
     * {@code reference} is what the calling program gave, the invoice's number. It is written beside the reason and never
     * as the reason: the day's report counts by that, so "open print" would pass for an opening with a print.
     */
    private static int open(DrawerService service, String reference, PrintStream out, PrintStream err) {
        Settings settings;
        try {
            settings = Settings.load(AppPaths.settingsFile());
        } catch (IOException e) {
            err.println("The settings could not be read: " + e.getMessage());
            return FAILED;
        }
        try {
            service.open(settings.drawer(), DrawerService.REASON_COMMAND, reference, "");
            out.println("The drawer was sent its command.");
            return OK;
        } catch (DrawerException e) {
            err.println("The drawer did not open: " + e.getMessage());
            return FAILED;
        } finally {
            // This process ends now, and with it a line it still holds. The code still says what the drawer did: a
            // program that tried again would open it twice.
            if (service.log().backlog().unwritten() > 0) {
                err.println("The opening is in no log: neither the log nor the file beside it could be written.");
            }
        }
    }

    /**
     * Says each job added to a printer's queue until the process is stopped or the watch ends, and opens nothing: how a
     * technician sees whether an accounting program's receipts reach the queue this program would watch.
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
        String watching = "Watching " + printer.strip() + ". Print something to it; Ctrl+C stops.";
        BlockingQueue<DrawerException> ended = new ArrayBlockingQueue<>(1);
        // Windows may answer just as the watch is returned: "Watching" is said once, and after "not answered" if both.
        AtomicBoolean said = new AtomicBoolean();
        Runnable began = () -> {
            synchronized (said) {
                if (said.compareAndSet(false, true)) {
                    out.println(watching);
                }
            }
        };
        try (PrintWatcher watcher = PrintWatcher.watch(printer,
                job -> out.println(LocalTime.now().truncatedTo(ChronoUnit.SECONDS) + "  job " + job.id() + "  "
                        + job.document()),
                began, ended::offer)) {
            synchronized (said) {
                if (watcher.watching()) {
                    began.run();
                } else if (!said.get()) {
                    out.println("Windows has not answered for " + watcher.printer() + " yet. Waiting; Ctrl+C stops.");
                }
            }
            throw ended.take();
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
            Path written = Path.of(args[1]);
            // Read as none, it would save the defaults over this computer's settings.
            if (!Files.isRegularFile(written) || Files.size(written) == 0) {
                err.println("The settings were not saved: there are none in " + written);
                return FAILED;
            }
            Settings.load(written).save(AppPaths.settingsFile());
            return OK;
        } catch (IOException | RuntimeException e) {
            err.println("The settings were not saved: " + e.getMessage());
            return FAILED;
        }
    }

    /** One day's openings, counted: today's, or those of the day {@code named}, as 2026-11-30. */
    private static int report(String named, DrawerService service, PrintStream out, PrintStream err) {
        LocalDate day;
        try {
            day = named == null ? LocalDate.now() : LocalDate.parse(named);
        } catch (DateTimeParseException e) {
            err.println("Not a day: " + named + ". Write it as 2026-11-30.");
            return USAGE;
        }
        try {
            out.print(OpenReport.of(service.log().entries(), day).text());
            return OK;
        } catch (IOException e) {
            err.println("The log could not be read: " + e.getMessage());
            return FAILED;
        }
    }

    /** The support report, on the console or - a console shows no Arabic - in the file {@code named}. */
    private static int diagnose(String named, PrintStream out, PrintStream err) {
        String report = Diagnosis.report();
        if (named == null) {
            out.print(report);
            return OK;
        }
        try {
            // CREATE_NEW: a report never takes the place of a file that is there.
            Path file = Path.of(named).toAbsolutePath();
            Files.writeString(file, "\uFEFF" + report, StandardOpenOption.CREATE_NEW);
            out.println(file);
            return OK;
        } catch (FileAlreadyExistsException e) {
            err.println("There is already a file " + e.getFile() + ".");
            return FAILED;
        } catch (IOException | InvalidPathException e) {
            err.println("The report was not written: " + e.getMessage());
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
                  open [number]    open the drawer now; the invoice's number is written in the log
                  printers         list this computer's printers
                  ports            list this computer's serial (COM) ports
                  watch [printer]  show each job added to a printer's queue, opening nothing
                  where            print the folder holding the settings and the log
                  report [day]     count a day's openings: today's, or 2026-11-30's
                  diagnose [file]  write a support report, with no secret in it; opens nothing
                Exit code: 0 opened, 1 failed, 2 unknown command.""");
    }
}
