package com.hamza.cashdrawer.app;

import javafx.geometry.Insets;
import javafx.geometry.NodeOrientation;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** The cashiers with a number of their own: added, removed, and kept when the settings are saved. */
final class CashiersWindow extends Dialog<ButtonType> {

    private final ListView<Cashier> list = new ListView<>();
    private final String ownersSecret;
    private final Window owner;

    CashiersWindow(Window owner, List<Cashier> cashiers, String ownersSecret) {
        this.owner = owner;
        this.ownersSecret = ownersSecret;
        list.getItems().setAll(cashiers);
        list.setPrefSize(320, 220);
        list.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(Cashier cashier, boolean empty) {
                super.updateItem(cashier, empty);
                setText(empty || cashier == null ? null : cashier.name());
            }
        });
        Button add = new Button(Messages.text("cashiers.add"));
        add.setOnAction(event -> add());
        Button remove = new Button(Messages.text("cashiers.remove"));
        remove.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        remove.setOnAction(event -> list.getItems().remove(list.getSelectionModel().getSelectedItem()));
        Label hint = new Label(Messages.text("cashiers.hint"));
        hint.setWrapText(true);
        hint.setMaxWidth(320);
        VBox content = new VBox(10, hint, list, new HBox(8, add, remove));
        content.setPadding(new Insets(6, 4, 0, 4));
        getDialogPane().setContent(content);
        getDialogPane().getButtonTypes().addAll(Fx.ok(), Fx.cancel());
        Fx.dress(this, owner);
        setTitle(Messages.text("cashiers.title"));
    }

    /** The cashiers as they were left, once OK is pressed; empty when the window was closed. */
    Optional<List<Cashier>> ask() {
        return Fx.accepted(showAndWait()) ? Optional.of(List.copyOf(list.getItems())) : Optional.empty();
    }

    private void add() {
        if (list.getItems().size() >= Cashier.MOST) {
            say("cashiers.full", Cashier.MOST);
            return;
        }
        TextField name = new TextField();
        PasswordField first = new PasswordField();
        PasswordField second = new PasswordField();
        first.setNodeOrientation(NodeOrientation.LEFT_TO_RIGHT);
        second.setNodeOrientation(NodeOrientation.LEFT_TO_RIGHT);
        Dialog<ButtonType> asked = new Dialog<>();
        asked.getDialogPane().setContent(new VBox(8, new Label(Messages.text("cashiers.name")), name,
                new Label(Messages.text("cashiers.number", Pin.SHORTEST)), first,
                new Label(Messages.text("settings.secret.again")), second));
        asked.getDialogPane().getButtonTypes().addAll(Fx.ok(), Fx.cancel());
        Fx.dress(asked, owner);
        asked.setTitle(Messages.text("cashiers.add"));
        if (!Fx.accepted(asked.showAndWait())) {
            return;
        }
        char[] typed = first.getText().toCharArray();
        char[] again = second.getText().toCharArray();
        first.clear();
        second.clear();
        try {
            String wrong = refusal(name.getText(), typed, again, list.getItems(), ownersSecret);
            if (wrong != null) {
                say(wrong, Pin.SHORTEST);
            } else {
                list.getItems().add(new Cashier(name.getText(), Pin.encode(typed)));
            }
        } finally {
            Pin.forget(typed);
            Pin.forget(again);
        }
    }

    /** Why a cashier cannot be added, as a key of the messages; null when they can. */
    static String refusal(String name, char[] typed, char[] again, List<Cashier> cashiers, String ownersSecret) {
        String plain = new Cashier(name, "-").name();
        if (plain.isEmpty()) {
            return "cashiers.unnamed";
        }
        if (cashiers.stream().anyMatch(cashier -> cashier.name().equalsIgnoreCase(plain))) {
            return "cashiers.named";
        }
        if (!Arrays.equals(typed, again)) {
            return "settings.secret.differ";
        }
        if (typed.length < Pin.SHORTEST) {
            return "settings.secret.short";
        }
        // Two people with one number: the log could not say which of them opened the drawer.
        if (Pin.matches(ownersSecret, typed) || cashiers.stream().anyMatch(c -> Pin.matches(c.secret(), typed))) {
            return "cashiers.taken";
        }
        return null;
    }

    private void say(String key, Object value) {
        Fx.say(owner, Alert.AlertType.WARNING, Messages.text(key, value));
    }
}
