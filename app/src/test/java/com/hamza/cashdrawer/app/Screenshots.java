package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerKick;
import com.hamza.cashdrawer.core.DrawerStatus;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.scene.transform.Transform;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/**
 * Takes the README's pictures of the windows, from made-up settings and printers so that nothing of the computer it
 * runs on shows. Not a test: run it by hand after a change to a window.
 * <pre>
 * mvn package          (a second argument, en, takes them in English)
 * java -cp "app/target/cash-drawer.jar;app/target/test-classes" com.hamza.cashdrawer.app.Screenshots docs/screenshots/ar
 * </pre>
 */
public final class Screenshots {

    private static final double SCALE = 2;

    private Screenshots() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2) {
            System.err.println("Usage: Screenshots <folder> [en]");
            System.exit(2);
        }
        Path folder = Path.of(args[0]);
        Files.createDirectories(folder);
        // The settings window saves nowhere here, but a pressed button would: keep it off the real folder.
        System.setProperty(AppPaths.DIRECTORY_PROPERTY, Files.createTempDirectory("cash-drawer-shots").toString());
        Messages.use(args.length == 2 && args[1].equals("en") ? Language.ENGLISH : Language.ARABIC);
        Fx.start();

        SettingsWindow.Machine machine = new SettingsWindow.Machine(
                List.of("XP-80C", "EPSON TM-T20III", "Microsoft Print to PDF"), "XP-80C", List.of("COM3", "COM4"));
        SettingsWindow.Updates updates = new SettingsWindow.Updates("0.2.0", () -> { });
        DrawerService service = new DrawerService(new OpenLog(AppPaths.logFile()));

        Settings printer = new Settings(
                new DrawerConfig(DrawerConfig.Type.PRINTER, "XP-80C", "", 0, "", 0, DrawerKick.standard()),
                "CTRL+F12", true, "XP-80C", Pin.encode("2468".toCharArray()),
                new Settings.Web(true, LocalHttpServer.DEFAULT_PORT, LocalHttpServer.newToken()), "Receipt*; فاتورة*",
                List.of(new Cashier("منى", Pin.encode("1111".toCharArray())), new Cashier("Ali", Pin.encode("2222".toCharArray()))),
                10, Settings.Sense.off(), Language.ARABIC);
        Settings network = new Settings(
                new DrawerConfig(DrawerConfig.Type.NETWORK, "", "192.168.1.50", 9100, "", 0, DrawerKick.standard()),
                "CTRL+F12", false, "", "", Settings.Web.off(), "", List.of(), 0,
                new Settings.Sense(true, DrawerStatus.Line.LOW, 60), Language.ARABIC);
        Settings serial = new Settings(
                new DrawerConfig(DrawerConfig.Type.SERIAL, "", "", 0, "COM3", 9600, new DrawerKick(DrawerKick.Pin.TWO, 100,
                        DrawerKick.Language.CUSTOM, "1B 70 00 19 FA")), "CTRL+F12");
        List<OpenLog.Entry> entries = entries();

        onFx(() -> shoot(new SettingsWindow(printer, machine, service, updates, saved -> { }),
                folder.resolve("01-settings.png")));
        onFx(() -> shoot(new SettingsWindow(network, machine, service, updates, saved -> { }),
                folder.resolve("02-settings-network.png")));
        onFx(() -> {
            PinPrompt prompt = new PinPrompt(null);
            prompt.show();
            write(prompt.getDialogPane().getScene(), folder.resolve("03-secret-number.png"));
            prompt.close();
        });
        String[] names = {"drawer", "open", "protection", "web", "program"};
        for (int tab = 1; tab < names.length; tab++) {
            int shown = tab;
            onFx(() -> shoot(new SettingsWindow(printer, machine, service, updates, saved -> { }),
                    folder.resolve("0" + (shown + 3) + "-" + names[shown] + ".png"), shown));
        }
        onFx(() -> shoot(new SettingsWindow(network, machine, service, updates, saved -> { }),
                folder.resolve("08-drawer-state.png"), 2));
        onFx(() -> shoot(new SettingsWindow(serial, machine, service, updates, saved -> { }),
                folder.resolve("09-serial.png"), 0));
        onFx(() -> {
            ReportWindow report = new ReportWindow(entries, java.time.LocalDate.of(2026, 11, 30), 3);
            report.show();
            report.sizeToScene();
            write(report.getScene(), folder.resolve("10-report.png"));
            report.close();
        });
        onFx(() -> {
            CashiersWindow cashiers = new CashiersWindow(null, printer.cashiers(), printer.pin());
            cashiers.show();
            write(cashiers.getDialogPane().getScene(), folder.resolve("11-cashiers.png"));
            cashiers.close();
        });
        Platform.exit();
    }

    /** A made-up day. */
    private static List<OpenLog.Entry> entries() {
        List<OpenLog.Entry> entries = new java.util.ArrayList<>();
        java.time.LocalDateTime nine = java.time.LocalDateTime.of(2026, 11, 30, 9, 0);
        for (int i = 0; i < 42; i++) {
            entries.add(new OpenLog.Entry(nine.plusMinutes(i), "print", "till", OpenLog.OPENED, "Receipt " + i));
        }
        for (String who : List.of("منى", "منى", "Ali", "منى")) {
            entries.add(new OpenLog.Entry(nine, "hotkey", who, OpenLog.OPENED, ""));
        }
        entries.add(new OpenLog.Entry(nine, "hotkey", "till", OpenLog.FAILED, OpenLog.WRONG_PIN));
        entries.add(new OpenLog.Entry(nine, "drawer", "till", OpenLog.LEFT_OPEN, "after 60 s"));
        return entries;
    }

    private static void shoot(SettingsWindow window, Path file) {
        shoot(window, file, 0);
    }

    private static void shoot(SettingsWindow window, Path file, int tab) {
        window.tabs().getSelectionModel().select(tab);
        window.show();
        window.sizeToScene();
        write(window.getScene(), file);
        window.close();
    }

    private static void write(Scene scene, Path file) {
        scene.getRoot().applyCss();
        scene.getRoot().layout();
        SnapshotParameters parameters = new SnapshotParameters();
        parameters.setTransform(Transform.scale(SCALE, SCALE));
        parameters.setFill(Color.WHITE);
        WritableImage shot = scene.getRoot().snapshot(parameters, null);
        try {
            ImageIO.write(pixels(shot), "png", file.toFile());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        System.out.println(file.toAbsolutePath());
    }

    private static BufferedImage pixels(WritableImage shot) {
        int width = (int) shot.getWidth();
        int height = (int) shot.getHeight();
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        PixelReader reader = shot.getPixelReader();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, reader.getArgb(x, y));
            }
        }
        return image;
    }

    /** Runs a step on the JavaFX thread and waits for it, with a moment for the window to be laid out. */
    private static void onFx(Runnable step) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                step.run();
            } finally {
                done.countDown();
            }
        });
        done.await();
    }
}
