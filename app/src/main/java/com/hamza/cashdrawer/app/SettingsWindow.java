package com.hamza.cashdrawer.app;

import atlantafx.base.theme.Styles;
import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerException;
import com.hamza.cashdrawer.core.DrawerKick;
import com.hamza.cashdrawer.core.NetworkConnection;
import com.hamza.cashdrawer.core.Printers;
import com.hamza.cashdrawer.core.SerialConnection;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.NodeOrientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.Separator;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.StringConverter;
import org.kordamp.ikonli.Ikon;
import org.kordamp.ikonli.materialdesign2.MaterialDesignC;
import org.kordamp.ikonli.materialdesign2.MaterialDesignK;
import org.kordamp.ikonli.materialdesign2.MaterialDesignP;
import org.kordamp.ikonli.materialdesign2.MaterialDesignR;
import org.kordamp.ikonli.materialdesign2.MaterialDesignS;
import org.kordamp.ikonli.materialdesign2.MaterialDesignU;
import org.kordamp.ikonli.materialdesign2.MaterialDesignW;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

/** The one window: where the drawer is, how it is opened, its guards, and the program's version. */
final class SettingsWindow extends Stage {

    /** What this computer has to choose from: its printers, its default one, its COM ports. */
    record Machine(List<String> printers, String defaultPrinter, List<String> ports) {
        static Machine thisComputer() {
            List<String> ports;
            try {
                ports = SerialConnection.portNames();
            } catch (Throwable e) {
                ports = List.of();
            }
            return new Machine(Printers.names(), Printers.defaultName(), ports);
        }
    }

    /** The installed version, as the window shows it, and what "check for updates" does. */
    record Updates(String version, Runnable check) {
    }

    private final ComboBox<DrawerConfig.Type> type = new ComboBox<>();
    private final ComboBox<String> printer = new ComboBox<>();
    private final TextField host = new TextField();
    private final TextField port = new TextField();
    private final ComboBox<String> serialPort = new ComboBox<>();
    private final ComboBox<Integer> baud = new ComboBox<>();
    private final ComboBox<DrawerKick.Pin> pin = new ComboBox<>();
    private final ComboBox<String> pulse = new ComboBox<>();
    private final TextField hotkey = new TextField();
    private final CheckBox watch = new CheckBox(Messages.text("settings.watch"));
    private final ComboBox<String> watchPrinter = new ComboBox<>();
    private final Label secretState = new Label();
    private final Button changePin = new Button();
    private final CheckBox web = new CheckBox(Messages.text("settings.web"));
    private final TextField webPort = new TextField();
    private final Button copyAddress = new Button(Messages.text("settings.web.copy"), Fx.icon(MaterialDesignC.CONTENT_COPY, 16));
    private final Button newToken = new Button(Messages.text("settings.web.token.new"), Fx.icon(MaterialDesignR.REFRESH, 16));
    private final Button test = new Button(Messages.text("settings.test"), Fx.icon(MaterialDesignC.CASH_REGISTER, 18));

    /** The rows each way of connecting shows; the others are hidden. */
    private final List<Node> printerRow = new ArrayList<>();
    private final List<Node> networkRows = new ArrayList<>();
    private final List<Node> serialRows = new ArrayList<>();

    /** The web door's token; made when the door is first ticked, and changed only by its button. */
    private String webToken;
    /** The secret number as the settings keep it; changed by its button, saved with the rest. */
    private String secret;

    private final DrawerService service;
    private final Consumer<Settings> saved;

    SettingsWindow(Settings settings, Machine machine, DrawerService service, Updates updates, Consumer<Settings> saved) {
        this.service = service;
        this.saved = saved;
        setTitle(Messages.text("settings.title"));
        setResizable(false);
        setAlwaysOnTop(true);
        AppIcon.windows().applyTo(this);

        type.getItems().addAll(DrawerConfig.Type.values());
        type.setConverter(named(value -> Messages.text("settings.connection." + value.name())));
        pin.getItems().addAll(DrawerKick.Pin.values());
        pin.setConverter(named(value -> Messages.text("settings.pin." + value.name())));
        baud.getItems().addAll(9600, 19200, 38400, 57600, 115200);
        pulse.getItems().addAll("50", "100", "200", "400");
        pulse.setEditable(true);
        serialPort.setEditable(true);
        for (ComboBox<?> box : List.of(type, printer, serialPort, baud, pin, pulse, watchPrinter)) {
            box.setMaxWidth(Double.MAX_VALUE);
        }
        // What is typed here is Latin: an address, a number, a key's name.
        for (Node field : List.of(host, port, hotkey, webPort, serialPort, pulse)) {
            field.setNodeOrientation(NodeOrientation.LEFT_TO_RIGHT);
        }

        VBox first = new VBox(18, drawerSection(), openSection());
        VBox second = new VBox(18, secretSection(), webSection(), updatesSection(updates));
        HBox.setHgrow(first, Priority.ALWAYS);
        HBox.setHgrow(second, Priority.ALWAYS);
        first.setPrefWidth(420);
        second.setPrefWidth(380);
        HBox columns = new HBox(28, first, new Separator(javafx.geometry.Orientation.VERTICAL), second);
        columns.setPadding(new Insets(20, 22, 10, 22));

        Button save = new Button(Messages.text("settings.save"), Fx.icon(MaterialDesignC.CONTENT_SAVE_OUTLINE, 18));
        save.getStyleClass().add(Styles.ACCENT);
        save.setDefaultButton(true);
        Button cancel = new Button(Messages.text("settings.cancel"));
        cancel.setCancelButton(true);
        ButtonBar.setButtonData(test, ButtonBar.ButtonData.LEFT);
        ButtonBar buttons = new ButtonBar();
        buttons.getButtons().addAll(test, save, cancel);
        buttons.setPadding(new Insets(10, 22, 18, 22));

        VBox root = new VBox(columns, new Separator(), buttons);
        root.setNodeOrientation(NodeOrientation.RIGHT_TO_LEFT);
        setScene(new Scene(root));

        show(settings, machine);
        type.valueProperty().addListener((property, was, now) -> enableForType());
        watch.selectedProperty().addListener((property, was, now) -> enableForType());
        web.selectedProperty().addListener((property, was, now) -> {
            if (now && webToken.isEmpty()) {
                webToken = LocalHttpServer.newToken();
            }
            enableForType();
        });
        test.setOnAction(event -> tryIt());
        changePin.setOnAction(event -> changePin());
        copyAddress.setOnAction(event -> copyAddress());
        newToken.setOnAction(event -> {
            if (Fx.confirm(this, Messages.text("settings.web.token.confirm"))) {
                webToken = LocalHttpServer.newToken();
                copyAddress();
            }
        });
        save.setOnAction(event -> save());
        cancel.setOnAction(event -> close());
        enableForType();
    }

    // ---- the sections ----

    private Node drawerSection() {
        GridPane grid = grid();
        int row = 0;
        row(grid, row++, "settings.connection", type);
        printerRow.addAll(row(grid, row++, "settings.printer", printer));
        networkRows.addAll(row(grid, row++, "settings.host", host));
        networkRows.addAll(row(grid, row++, "settings.port", port));
        serialRows.addAll(row(grid, row++, "settings.serial", serialPort));
        serialRows.addAll(row(grid, row++, "settings.baud", baud));
        row(grid, row++, "settings.pin", pin);
        row(grid, row, "settings.pulse", pulse);
        return section(MaterialDesignP.PRINTER_POS, "settings.section.drawer", grid);
    }

    private Node openSection() {
        GridPane grid = grid();
        row(grid, 0, "settings.hotkey", hotkey);
        grid.add(hint("settings.hotkey.hint"), 1, 1);
        grid.add(watch, 0, 2, 2, 1);
        GridPane.setMargin(watch, new Insets(6, 0, 0, 0));
        row(grid, 3, "settings.watch.printer", watchPrinter);
        return section(MaterialDesignK.KEYBOARD_OUTLINE, "settings.section.open", grid);
    }

    private Node secretSection() {
        secretState.getStyleClass().add(Styles.TEXT_BOLD);
        VBox box = new VBox(8, secretState, hint("settings.secret.hint"), changePin);
        return section(MaterialDesignS.SHIELD_LOCK_OUTLINE, "settings.section.secret", box);
    }

    private Node webSection() {
        GridPane grid = grid();
        grid.add(web, 0, 0, 2, 1);
        row(grid, 1, "settings.web.port", webPort);
        HBox buttons = new HBox(8, copyAddress, newToken);
        row(grid, 2, "settings.web.address", buttons);
        return section(MaterialDesignW.WEB, "settings.section.web", grid);
    }

    private Node updatesSection(Updates updates) {
        Label version = new Label(Messages.text("settings.updates.version", updates.version()));
        Button check = new Button(Messages.text("settings.updates.check"), Fx.icon(MaterialDesignU.UPDATE, 16));
        check.setOnAction(event -> updates.check().run());
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        HBox line = new HBox(10, version, space, check);
        line.setAlignment(Pos.CENTER_LEFT);
        return section(MaterialDesignU.UPDATE, "settings.section.updates", line);
    }

    private static Node section(Ikon ikon, String titleKey, Node content) {
        Label title = new Label(Messages.text(titleKey), Fx.icon(ikon, 20));
        title.getStyleClass().add(Styles.TITLE_4);
        title.setGraphicTextGap(8);
        return new VBox(10, title, content);
    }

    private static GridPane grid() {
        GridPane grid = new GridPane();
        grid.setHgap(12);
        grid.setVgap(8);
        ColumnConstraints label = new ColumnConstraints();
        label.setMinWidth(Region.USE_PREF_SIZE);
        ColumnConstraints field = new ColumnConstraints();
        field.setHgrow(Priority.ALWAYS);
        field.setFillWidth(true);
        grid.getColumnConstraints().addAll(label, field);
        return grid;
    }

    private static List<Node> row(GridPane grid, int row, String labelKey, Node field) {
        Label label = new Label(Messages.text(labelKey));
        grid.add(label, 0, row);
        grid.add(field, 1, row);
        return List.of(label, field);
    }

    private static Label hint(String key) {
        Label hint = new Label(Messages.text(key));
        hint.getStyleClass().addAll(Styles.TEXT_MUTED, Styles.TEXT_SMALL);
        hint.setWrapText(true);
        return hint;
    }

    // ---- showing and reading ----

    private void show(Settings settings, Machine machine) {
        DrawerConfig drawer = settings.drawer();
        List<String> printers = new ArrayList<>(machine.printers());
        if (!drawer.printer().isEmpty() && !printers.contains(drawer.printer())) {
            printers.addFirst(drawer.printer());
        }
        printer.getItems().setAll(printers);
        printer.setValue(drawer.printer().isEmpty() ? machine.defaultPrinter() : drawer.printer());
        String watched = settings.watchPrinter().isEmpty() ? printer.getValue() : settings.watchPrinter();
        List<String> watchable = new ArrayList<>(printers);
        if (watched != null && !watchable.contains(watched)) {
            watchable.addFirst(watched);
        }
        watchPrinter.getItems().setAll(watchable);
        watchPrinter.setValue(watched);
        watch.setSelected(settings.watch());

        serialPort.getItems().setAll(machine.ports());
        serialPort.setValue(drawer.serialPort());

        type.setValue(drawer.type());
        host.setText(drawer.host());
        port.setText(String.valueOf(drawer.port()));
        baud.setValue(drawer.baud());
        pin.setValue(drawer.kick().pin());
        pulse.setValue(String.valueOf(drawer.kick().pulseMillis()));
        hotkey.setText(settings.hotkey());
        secret = settings.pin();
        web.setSelected(settings.web().enabled());
        webPort.setText(String.valueOf(settings.web().port()));
        webToken = settings.web().token();
        showPin();
    }

    private void enableForType() {
        DrawerConfig.Type chosen = type.getValue();
        shown(printerRow, chosen == DrawerConfig.Type.PRINTER);
        shown(networkRows, chosen == DrawerConfig.Type.NETWORK);
        shown(serialRows, chosen == DrawerConfig.Type.SERIAL);
        watchPrinter.setDisable(!watch.isSelected());
        webPort.setDisable(!web.isSelected());
        copyAddress.setDisable(!web.isSelected());
        newToken.setDisable(!web.isSelected());
        if (isShowing()) {
            sizeToScene();
        }
    }

    private static void shown(List<Node> nodes, boolean shown) {
        for (Node node : nodes) {
            node.setVisible(shown);
            node.setManaged(shown);
        }
    }

    /** What the window holds now; empty, with the reason said, when a number is not one or the key is not a key. */
    private Optional<Settings> read() {
        Optional<Integer> portNumber = number(port.getText(), NetworkConnection.DEFAULT_PORT, "settings.port");
        if (portNumber.isEmpty()) {
            return Optional.empty();
        }
        Optional<Integer> webPortNumber = number(webPort.getText(), LocalHttpServer.DEFAULT_PORT, "settings.web.port");
        if (webPortNumber.isEmpty()) {
            return Optional.empty();
        }
        Optional<Integer> pulseMillis = number(pulse.getEditor().getText(), DrawerKick.DEFAULT_PULSE_MILLIS, "settings.pulse");
        if (pulseMillis.isEmpty()) {
            return Optional.empty();
        }
        String key = hotkey.getText().strip();
        if (!key.isEmpty() && Hotkey.parse(key).isEmpty()) {
            Fx.say(this, Alert.AlertType.WARNING, Messages.text("tray.hotkey.invalid", key));
            return Optional.empty();
        }
        DrawerConfig drawer = new DrawerConfig(type.getValue(),
                printer.getValue() == null ? "" : printer.getValue(),
                host.getText(),
                portNumber.get(),
                serialPort.getEditor().getText(),
                baud.getValue() == null ? 0 : baud.getValue(),
                new DrawerKick(pin.getValue(), pulseMillis.get()));
        String watched = watchPrinter.getValue();
        return Optional.of(new Settings(drawer, key, watch.isSelected(), watched == null ? "" : watched,
                secret, new Settings.Web(web.isSelected(), webPortNumber.get(), webToken)));
    }

    private Optional<Integer> number(String text, int whenBlank, String labelKey) {
        if (text == null || text.isBlank()) {
            return Optional.of(whenBlank);
        }
        try {
            return Optional.of(Integer.parseInt(text.strip()));
        } catch (NumberFormatException e) {
            Fx.say(this, Alert.AlertType.WARNING, Messages.text("settings.number", Messages.text(labelKey)));
            return Optional.empty();
        }
    }

    // ---- the buttons ----

    /** Tries what the window holds, saved or not, off the JavaFX thread: a printer that is off takes seconds to say so. */
    private void tryIt() {
        Optional<Settings> now = read();
        if (now.isEmpty()) {
            return;
        }
        test.setDisable(true);
        Thread trial = new Thread(() -> {
            String failure;
            try {
                service.open(now.get().drawer(), DrawerService.REASON_TEST);
                failure = null;
            } catch (DrawerException e) {
                failure = Messages.of(e);
            } catch (RuntimeException e) {
                failure = String.valueOf(e.getMessage());
            }
            String said = failure;
            Platform.runLater(() -> {
                test.setDisable(false);
                if (said == null) {
                    Fx.say(this, Alert.AlertType.INFORMATION, Messages.text("settings.test.ok"));
                } else {
                    Fx.say(this, Alert.AlertType.ERROR, said);
                }
            });
        }, "cash-drawer-test");
        trial.setDaemon(true);
        trial.start();
    }

    private void save() {
        read().ifPresent(settings -> {
            try {
                settings.save(AppPaths.settingsFile());
            } catch (AccessDeniedException protectedByWindows) {
                saveAsAdministrator(settings);
                return;
            } catch (Exception e) {
                Fx.say(this, Alert.AlertType.ERROR, Messages.text("settings.save.failed", e.getMessage()));
                return;
            }
            saved.accept(settings);
            close();
        });
    }

    /**
     * An installed copy's settings are the administrator's: the settings are written to a file of the cashier's own,
     * and the program, run again as an administrator after Windows asked, puts them in place. Off the JavaFX thread:
     * Windows' question waits for the person.
     */
    private void saveAsAdministrator(Settings settings) {
        getScene().getRoot().setDisable(true);
        Thread saving = new Thread(() -> {
            String failure;
            Path written = null;
            try {
                written = Files.createTempFile("cash-drawer-settings", ".properties");
                settings.save(written);
                int code = AsAdministrator.run(List.of("apply-settings", written.toString()));
                failure = code == Main.OK ? null : Messages.text("settings.save.admin.failed", code);
            } catch (AsAdministrator.Declined e) {
                failure = Messages.text("settings.save.declined");
            } catch (IOException | RuntimeException e) {
                failure = Messages.text("settings.save.failed", e.getMessage());
            } finally {
                if (written != null) {
                    try {
                        Files.deleteIfExists(written);
                    } catch (IOException ignored) {
                        // a file in the cashier's own temp folder; Windows clears it
                    }
                }
            }
            String said = failure;
            Platform.runLater(() -> {
                getScene().getRoot().setDisable(false);
                if (said != null) {
                    Fx.say(this, Alert.AlertType.ERROR, said);
                    return;
                }
                saved.accept(settings);
                close();
            });
        }, "cash-drawer-save");
        saving.setDaemon(true);
        saving.start();
    }

    /** Puts on the clipboard the one address a web program is given, token and all. */
    private void copyAddress() {
        Optional<Integer> chosen = number(webPort.getText(), LocalHttpServer.DEFAULT_PORT, "settings.web.port");
        if (chosen.isEmpty()) {
            return;
        }
        ClipboardContent content = new ClipboardContent();
        content.putString(LocalHttpServer.openAddress(new Settings.Web(true, chosen.get(), webToken).port(), webToken));
        Clipboard.getSystemClipboard().setContent(content);
        Fx.say(this, Alert.AlertType.INFORMATION, Messages.text("settings.web.copied"));
    }

    private void showPin() {
        secretState.setText(Messages.text(secret.isEmpty() ? "settings.secret.none" : "settings.secret.on"));
        changePin.setText(Messages.text(secret.isEmpty() ? "settings.secret.set" : "settings.secret.change"));
        changePin.setGraphic(Fx.icon(MaterialDesignS.SHIELD_KEY_OUTLINE, 16));
    }

    /** A new secret number typed twice; both left empty removes it. Kept when the settings are saved. */
    private void changePin() {
        PasswordField first = new PasswordField();
        PasswordField second = new PasswordField();
        first.setNodeOrientation(NodeOrientation.LEFT_TO_RIGHT);
        second.setNodeOrientation(NodeOrientation.LEFT_TO_RIGHT);
        Dialog<ButtonType> asked = new Dialog<>();
        asked.getDialogPane().setContent(new VBox(8,
                new Label(Messages.text("settings.secret.new", Pin.SHORTEST)), first,
                new Label(Messages.text("settings.secret.again")), second));
        asked.getDialogPane().getButtonTypes().addAll(Fx.OK, Fx.CANCEL);
        Fx.dress(asked, this);
        asked.setTitle(Messages.text("settings.secret"));
        Optional<ButtonType> chosen = asked.showAndWait();
        if (chosen.isEmpty() || chosen.get() != Fx.OK) {
            return;
        }
        char[] typed = first.getText().toCharArray();
        char[] again = second.getText().toCharArray();
        first.clear();
        second.clear();
        try {
            if (!Arrays.equals(typed, again)) {
                Fx.say(this, Alert.AlertType.WARNING, Messages.text("settings.secret.differ"));
            } else if (typed.length == 0) {
                secret = "";
            } else if (typed.length < Pin.SHORTEST) {
                Fx.say(this, Alert.AlertType.WARNING, Messages.text("settings.secret.short", Pin.SHORTEST));
            } else {
                secret = Pin.encode(typed);
            }
        } finally {
            Pin.forget(typed);
            Pin.forget(again);
        }
        showPin();
    }

    private static <T> StringConverter<T> named(Function<T, String> name) {
        return new StringConverter<>() {
            @Override
            public String toString(T value) {
                return value == null ? "" : name.apply(value);
            }

            @Override
            public T fromString(String text) {
                throw new UnsupportedOperationException("not editable");
            }
        };
    }
}
