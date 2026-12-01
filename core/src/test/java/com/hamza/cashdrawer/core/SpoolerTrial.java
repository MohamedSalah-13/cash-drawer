package com.hamza.cashdrawer.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The real Windows queue, with no drawer: a "Generic / Text Only" printer on a port that is a file. Not a test - it
 * needs such a printer, which an administrator makes - but run by hand it shows what the tests cannot: that the bytes
 * the spooler hands to the port are the drawer's command and nothing else, and that the watch tells another program's
 * job once and the drawer's own never.
 * <pre>
 * Add-PrinterPort -Name C:\cash-drawer-trial\out.prn          # as an administrator; the folder must be there
 * Add-PrinterDriver -Name "Generic / Text Only"
 * Add-Printer -Name "Drawer trial" -DriverName "Generic / Text Only" -PortName C:\cash-drawer-trial\out.prn
 *
 * mvn -pl core test-compile
 * java -cp "core/target/classes;core/target/test-classes;(jna and jna-platform jars)" ^
 *      com.hamza.cashdrawer.core.SpoolerTrial "Drawer trial" C:\cash-drawer-trial\out.prn
 *
 * Remove-Printer -Name "Drawer trial"; Remove-PrinterPort -Name C:\cash-drawer-trial\out.prn
 * </pre>
 */
public final class SpoolerTrial {

    private SpoolerTrial() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            System.err.println("Usage: SpoolerTrial <printer> <the file its port writes>");
            System.exit(2);
        }
        Path written = Path.of(args[1]);
        byte[] command = DrawerKick.standard().command();
        List<PrintWatcher.Job> told = new CopyOnWriteArrayList<>();
        boolean passed;
        try (PrintWatcher watcher = PrintWatcher.watch(args[0], told::add)) {
            Files.deleteIfExists(written);
            new SpoolerConnection(args[0]).send(command);
            byte[] port = wait(written);
            passed = check("the port was given the command and nothing else", Arrays.equals(command, port),
                    HexFormat.ofDelimiter(" ").withUpperCase().formatHex(port));
            Thread.sleep(1500);
            passed &= check("the drawer's own job was not told", told.isEmpty(), told.toString());

            System.out.println("Now print a page to \"" + watcher.printer() + "\" from Notepad; waiting a minute...");
            for (int i = 0; i < 600 && told.isEmpty(); i++) {
                Thread.sleep(100);
            }
            Thread.sleep(3000);
            passed &= check("another program's job was told once", told.size() == 1, told.toString());
        }
        System.exit(passed ? 0 : 1);
    }

    private static byte[] wait(Path file) throws Exception {
        for (int i = 0; i < 100; i++) {
            if (Files.exists(file) && Files.size(file) > 0) {
                Thread.sleep(300);
                return Files.readAllBytes(file);
            }
            Thread.sleep(100);
        }
        return new byte[0];
    }

    private static boolean check(String what, boolean passed, String found) {
        System.out.println((passed ? "passed: " : "FAILED: ") + what + (passed ? "" : " - found " + found));
        return passed;
    }
}
