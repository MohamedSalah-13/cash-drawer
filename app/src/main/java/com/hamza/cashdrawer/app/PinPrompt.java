package com.hamza.cashdrawer.app;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.NodeOrientation;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.kordamp.ikonli.materialdesign2.MaterialDesignL;

import java.util.Optional;

/** The secret number asked before a manual opening and before the settings: a small window over any other. */
final class PinPrompt extends Dialog<ButtonType> {

    private final PasswordField field = new PasswordField();

    PinPrompt(Window owner) {
        Label question = new Label(Messages.text("pin.ask"));
        question.getStyleClass().add("title-4");
        HBox heading = new HBox(10, Fx.icon(MaterialDesignL.LOCK_OUTLINE, 22), question);
        field.setNodeOrientation(NodeOrientation.LEFT_TO_RIGHT);
        field.setPrefColumnCount(12);
        VBox content = new VBox(12, heading, field);
        content.setPadding(new Insets(6, 4, 0, 4));
        getDialogPane().setContent(content);
        getDialogPane().getButtonTypes().addAll(Fx.OK, Fx.CANCEL);
        Fx.dress(this, owner);
        setOnShown(event -> Platform.runLater(() -> {
            // Closed again already, or never given a window: nothing to bring forward.
            if (getDialogPane().getScene() == null || getDialogPane().getScene().getWindow() == null) {
                return;
            }
            getDialogPane().getScene().getWindow().requestFocus();
            field.requestFocus();
        }));
    }

    /** The number typed, once OK is pressed; empty when the prompt was closed. The caller wipes it. */
    Optional<char[]> ask() {
        Optional<ButtonType> chosen = showAndWait();
        if (chosen.isEmpty() || chosen.get() != Fx.OK) {
            return Optional.empty();
        }
        return Optional.of(field.getText().toCharArray());
    }
}
