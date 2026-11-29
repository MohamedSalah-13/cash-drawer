package com.hamza.cashdrawer.app;

import atlantafx.base.theme.PrimerLight;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.NodeOrientation;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.kordamp.ikonli.Ikon;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * The program's JavaFX: started once beside the AWT tray icon, with the AtlantaFX theme, and the few things every window
 * of it does - right to left, the program's icon, its name in the title.
 */
final class Fx {

    /** JavaFX's own OK and Cancel speak no Arabic: these do. */
    static final ButtonType OK = new ButtonType(Messages.text("dialog.ok"), ButtonBar.ButtonData.OK_DONE);
    static final ButtonType CANCEL = new ButtonType(Messages.text("dialog.cancel"), ButtonBar.ButtonData.CANCEL_CLOSE);

    private static volatile boolean started;

    private Fx() {
    }

    /**
     * Starts JavaFX with the theme. It stays up with no window shown: the program lives in the tray. Called once, off
     * the JavaFX thread; a second call does nothing.
     */
    static synchronized void start() {
        if (started) {
            return;
        }
        CountDownLatch ready = new CountDownLatch(1);
        Platform.startup(() -> {
            Application.setUserAgentStylesheet(new PrimerLight().getUserAgentStylesheet());
            ready.countDown();
        });
        Platform.setImplicitExit(false);
        await(ready);
        started = true;
    }

    /** Runs {@code work} on the JavaFX thread and waits for its answer. Not for the JavaFX thread itself. */
    static <T> T andWait(Supplier<T> work) {
        if (Platform.isFxApplicationThread()) {
            return work.get();
        }
        AtomicReference<T> answer = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                answer.set(work.get());
            } finally {
                done.countDown();
            }
        });
        await(done);
        return answer.get();
    }

    /** A message with one OK button, waited for. On the JavaFX thread. */
    static void say(Window owner, Alert.AlertType kind, String text) {
        Alert alert = new Alert(kind, text, OK);
        alert.setHeaderText(null);
        dress(alert, owner);
        alert.showAndWait();
    }

    /** A question with OK and Cancel; true for OK. On the JavaFX thread. */
    static boolean confirm(Window owner, String text) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, text, OK, CANCEL);
        alert.setHeaderText(null);
        dress(alert, owner);
        Optional<ButtonType> chosen = alert.showAndWait();
        return chosen.isPresent() && chosen.get() == OK;
    }

    /** The program's name, icon and reading direction on a dialog, owned by {@code owner} when there is one. */
    static void dress(Dialog<?> dialog, Window owner) {
        dialog.setTitle(Messages.text("app.name"));
        dialog.getDialogPane().setNodeOrientation(NodeOrientation.RIGHT_TO_LEFT);
        if (owner != null && owner.isShowing()) {
            dialog.initOwner(owner);
        }
        Window window = dialog.getDialogPane().getScene().getWindow();
        if (window instanceof Stage stage) {
            AppIcon.windows().applyTo(stage);
            if (owner == null) {
                // A dialog of a program in the tray comes over whatever window the cashier is in.
                stage.setAlwaysOnTop(true);
            }
        }
    }

    /** An icon from the Material Design pack, sized for a button or a heading. */
    static FontIcon icon(Ikon ikon, int size) {
        FontIcon icon = new FontIcon(ikon);
        icon.setIconSize(size);
        return icon;
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
