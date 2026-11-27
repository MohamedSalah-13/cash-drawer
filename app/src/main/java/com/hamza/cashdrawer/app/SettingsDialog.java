package com.hamza.cashdrawer.app;

import com.hamza.cashdrawer.core.DrawerConfig;
import com.hamza.cashdrawer.core.DrawerException;
import com.hamza.cashdrawer.core.DrawerKick;
import com.hamza.cashdrawer.core.NetworkConnection;
import com.hamza.cashdrawer.core.Printers;
import com.hamza.cashdrawer.core.SerialConnection;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.ComponentOrientation;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

/** The one window: where the drawer is, how it is opened, the key that opens it, and a button that tries it. */
final class SettingsDialog extends JDialog {

    private final JComboBox<DrawerConfig.Type> type = new JComboBox<>(DrawerConfig.Type.values());
    private final JComboBox<String> printer = new JComboBox<>();
    private final JTextField host = new JTextField(16);
    private final JTextField port = new JTextField(6);
    private final JComboBox<String> serialPort = new JComboBox<>();
    private final JComboBox<Integer> baud = new JComboBox<>(new Integer[]{9600, 19200, 38400, 57600, 115200});
    private final JComboBox<DrawerKick.Pin> pin = new JComboBox<>(DrawerKick.Pin.values());
    private final JComboBox<Integer> pulse = new JComboBox<>(new Integer[]{50, 100, 200, 400});
    private final JTextField hotkey = new JTextField(12);
    private final JCheckBox watch = new JCheckBox(Messages.text("settings.watch"));
    private final JComboBox<String> watchPrinter = new JComboBox<>();
    private final JButton test = new JButton(Messages.text("settings.test"));
    private final JButton changePin = new JButton();
    private final JCheckBox web = new JCheckBox(Messages.text("settings.web"));
    private final JTextField webPort = new JTextField(6);
    private final JButton copyAddress = new JButton(Messages.text("settings.web.copy"));
    private final JButton newToken = new JButton(Messages.text("settings.web.token.new"));
    /** The web door's token; made when the door is first ticked, and changed only by its button. */
    private String webToken;
    /** The secret number as the settings keep it; changed by its button, saved with the rest. */
    private String secret;

    private final DrawerService service;
    private final Consumer<Settings> saved;

    SettingsDialog(Settings settings, DrawerService service, Consumer<Settings> saved) {
        super((java.awt.Frame) null, Messages.text("settings.title"), false);
        this.service = service;
        this.saved = saved;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setAlwaysOnTop(true);

        type.setRenderer(named(value -> Messages.text("settings.connection." + ((DrawerConfig.Type) value).name())));
        pin.setRenderer(named(value -> Messages.text("settings.pin." + ((DrawerKick.Pin) value).name())));
        serialPort.setEditable(true);
        pulse.setEditable(true);

        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createEmptyBorder(14, 16, 6, 16));
        int row = 0;
        row = add(form, row, "settings.connection", type);
        row = add(form, row, "settings.printer", printer);
        row = add(form, row, "settings.host", host);
        row = add(form, row, "settings.port", port);
        row = add(form, row, "settings.serial", serialPort);
        row = add(form, row, "settings.baud", baud);
        row = add(form, row, "settings.pin", pin);
        row = add(form, row, "settings.pulse", pulse);
        row = add(form, row, "settings.hotkey", hotkey);
        GridBagConstraints hint = new GridBagConstraints();
        hint.gridx = 1;
        hint.gridy = row;
        hint.anchor = GridBagConstraints.LINE_START;
        hint.insets = new Insets(0, 6, 6, 6);
        JLabel hintLabel = new JLabel(Messages.text("settings.hotkey.hint"));
        hintLabel.setFont(hintLabel.getFont().deriveFont(hintLabel.getFont().getSize2D() - 1f));
        form.add(hintLabel, hint);
        row++;
        GridBagConstraints watchBox = new GridBagConstraints();
        watchBox.gridx = 0;
        watchBox.gridy = row++;
        watchBox.gridwidth = 2;
        watchBox.anchor = GridBagConstraints.LINE_START;
        watchBox.insets = new Insets(8, 2, 0, 6);
        form.add(watch, watchBox);
        row = add(form, row, "settings.watch.printer", watchPrinter);
        row = add(form, row, "settings.secret", changePin);
        GridBagConstraints webBox = new GridBagConstraints();
        webBox.gridx = 0;
        webBox.gridy = row++;
        webBox.gridwidth = 2;
        webBox.anchor = GridBagConstraints.LINE_START;
        webBox.insets = new Insets(8, 2, 0, 6);
        form.add(web, webBox);
        row = add(form, row, "settings.web.port", webPort);
        JPanel webButtons = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        webButtons.add(copyAddress);
        webButtons.add(newToken);
        add(form, row, "settings.web.address", webButtons);

        JButton save = new JButton(Messages.text("settings.save"));
        JButton cancel = new JButton(Messages.text("settings.cancel"));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 8, 10));
        buttons.add(test);
        buttons.add(save);
        buttons.add(cancel);

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(form, BorderLayout.CENTER);
        getContentPane().add(buttons, BorderLayout.SOUTH);
        getRootPane().setDefaultButton(save);

        show(settings);
        type.addActionListener(event -> enableForType());
        watch.addActionListener(event -> enableForType());
        test.addActionListener(event -> tryIt());
        changePin.addActionListener(event -> changePin());
        web.addActionListener(event -> {
            if (web.isSelected() && webToken.isEmpty()) {
                webToken = LocalHttpServer.newToken();
            }
            enableForType();
        });
        copyAddress.addActionListener(event -> copyAddress());
        newToken.addActionListener(event -> {
            if (JOptionPane.showConfirmDialog(this, Messages.text("settings.web.token.confirm"),
                    Messages.text("app.name"), JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
                webToken = LocalHttpServer.newToken();
                copyAddress();
            }
        });
        save.addActionListener(event -> save());
        cancel.addActionListener(event -> dispose());

        applyComponentOrientation(ComponentOrientation.RIGHT_TO_LEFT);
        // What is typed here is Latin: an address, a number, a key's name.
        for (JTextField field : List.of(host, port, hotkey, webPort)) {
            field.setComponentOrientation(ComponentOrientation.LEFT_TO_RIGHT);
        }
        pack();
        setLocationRelativeTo(null);
    }

    private void show(Settings settings) {
        DrawerConfig drawer = settings.drawer();
        List<String> printers = new ArrayList<>(Printers.names());
        if (!drawer.printer().isEmpty() && !printers.contains(drawer.printer())) {
            printers.add(0, drawer.printer());
        }
        printers.forEach(printer::addItem);
        printer.setSelectedItem(drawer.printer().isEmpty() ? Printers.defaultName() : drawer.printer());
        String watched = settings.watchPrinter().isEmpty() ? String.valueOf(printer.getSelectedItem())
                : settings.watchPrinter();
        if (!printers.contains(watched)) {
            watchPrinter.addItem(watched);
        }
        printers.forEach(watchPrinter::addItem);
        watchPrinter.setSelectedItem(watched);
        watch.setSelected(settings.watch());

        List<String> ports;
        try {
            ports = SerialConnection.portNames();
        } catch (Throwable e) {
            ports = List.of();
        }
        ports.forEach(serialPort::addItem);
        serialPort.setSelectedItem(drawer.serialPort());

        type.setSelectedItem(drawer.type());
        host.setText(drawer.host());
        port.setText(String.valueOf(drawer.port()));
        baud.setSelectedItem(drawer.baud());
        pin.setSelectedItem(drawer.kick().pin());
        pulse.setSelectedItem(drawer.kick().pulseMillis());
        hotkey.setText(settings.hotkey());
        secret = settings.pin();
        web.setSelected(settings.web().enabled());
        webPort.setText(String.valueOf(settings.web().port()));
        webToken = settings.web().token();
        showPin();
        enableForType();
    }

    private void enableForType() {
        DrawerConfig.Type chosen = (DrawerConfig.Type) type.getSelectedItem();
        printer.setEnabled(chosen == DrawerConfig.Type.PRINTER);
        host.setEnabled(chosen == DrawerConfig.Type.NETWORK);
        port.setEnabled(chosen == DrawerConfig.Type.NETWORK);
        serialPort.setEnabled(chosen == DrawerConfig.Type.SERIAL);
        baud.setEnabled(chosen == DrawerConfig.Type.SERIAL);
        watchPrinter.setEnabled(watch.isSelected());
        webPort.setEnabled(web.isSelected());
        copyAddress.setEnabled(web.isSelected());
        newToken.setEnabled(web.isSelected());
    }

    /** What the window holds now; empty, with the reason said, when a number is not one or the key is not a key. */
    private Optional<Settings> read() {
        Optional<Integer> portNumber = number(port.getText(), NetworkConnection.DEFAULT_PORT, "settings.port");
        Optional<Integer> webPortNumber = number(webPort.getText(), LocalHttpServer.DEFAULT_PORT, "settings.web.port");
        if (webPortNumber.isEmpty()) {
            return Optional.empty();
        }
        Optional<Integer> pulseMillis = number(String.valueOf(pulse.getEditor().getItem()),
                DrawerKick.DEFAULT_PULSE_MILLIS, "settings.pulse");
        if (portNumber.isEmpty() || pulseMillis.isEmpty()) {
            return Optional.empty();
        }
        String key = hotkey.getText().strip();
        if (!key.isEmpty() && Hotkey.parse(key).isEmpty()) {
            say(Messages.text("tray.hotkey.invalid", key), JOptionPane.WARNING_MESSAGE);
            return Optional.empty();
        }
        Object serial = serialPort.getEditor().getItem();
        DrawerConfig drawer = new DrawerConfig(
                (DrawerConfig.Type) type.getSelectedItem(),
                printer.getSelectedItem() == null ? "" : printer.getSelectedItem().toString(),
                host.getText(),
                portNumber.get(),
                serial == null ? "" : serial.toString(),
                (Integer) baud.getSelectedItem(),
                new DrawerKick((DrawerKick.Pin) pin.getSelectedItem(), pulseMillis.get()));
        Object watched = watchPrinter.getSelectedItem();
        return Optional.of(new Settings(drawer, key, watch.isSelected(), watched == null ? "" : watched.toString(),
                secret, new Settings.Web(web.isSelected(), webPortNumber.get(), webToken)));
    }

    private Optional<Integer> number(String text, int whenBlank, String labelKey) {
        if (text == null || text.isBlank() || "null".equals(text)) {
            return Optional.of(whenBlank);
        }
        try {
            return Optional.of(Integer.parseInt(text.strip()));
        } catch (NumberFormatException e) {
            say(Messages.text("settings.number", Messages.text(labelKey)), JOptionPane.WARNING_MESSAGE);
            return Optional.empty();
        }
    }

    /** Tries what the window holds, saved or not, off the screen's thread: a printer that is off takes seconds to say so. */
    private void tryIt() {
        Optional<Settings> now = read();
        if (now.isEmpty()) {
            return;
        }
        test.setEnabled(false);
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                service.open(now.get().drawer(), DrawerService.REASON_TEST);
                return null;
            }

            @Override
            protected void done() {
                test.setEnabled(true);
                try {
                    get();
                    say(Messages.text("settings.test.ok"), JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    say(cause instanceof DrawerException failure ? Messages.of(failure) : String.valueOf(cause.getMessage()),
                            JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private void save() {
        read().ifPresent(settings -> {
            try {
                settings.save(AppPaths.settingsFile());
            } catch (Exception e) {
                say(Messages.text("settings.save.failed", e.getMessage()), JOptionPane.ERROR_MESSAGE);
                return;
            }
            saved.accept(settings);
            dispose();
        });
    }

    /** Puts on the clipboard the one address a web program is given, token and all. */
    private void copyAddress() {
        Optional<Integer> port = number(webPort.getText(), LocalHttpServer.DEFAULT_PORT, "settings.web.port");
        if (port.isEmpty()) {
            return;
        }
        String address = LocalHttpServer.openAddress(new Settings.Web(true, port.get(), webToken).port(), webToken);
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(address), null);
        say(Messages.text("settings.web.copied"), JOptionPane.INFORMATION_MESSAGE);
    }

    private void showPin() {
        changePin.setText(Messages.text(secret.isEmpty() ? "settings.secret.set" : "settings.secret.change"));
    }

    /** A new secret number typed twice; both left empty removes it. Kept when the settings are saved. */
    private void changePin() {
        JPasswordField first = new JPasswordField(10);
        JPasswordField second = new JPasswordField(10);
        first.setComponentOrientation(ComponentOrientation.LEFT_TO_RIGHT);
        second.setComponentOrientation(ComponentOrientation.LEFT_TO_RIGHT);
        Object[] asked = {Messages.text("settings.secret.new", Pin.SHORTEST), first,
                Messages.text("settings.secret.again"), second};
        if (JOptionPane.showConfirmDialog(this, asked, Messages.text("settings.secret"), JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        char[] typed = first.getPassword();
        char[] again = second.getPassword();
        try {
            if (!java.util.Arrays.equals(typed, again)) {
                say(Messages.text("settings.secret.differ"), JOptionPane.WARNING_MESSAGE);
            } else if (typed.length == 0) {
                secret = "";
            } else if (typed.length < Pin.SHORTEST) {
                say(Messages.text("settings.secret.short", Pin.SHORTEST), JOptionPane.WARNING_MESSAGE);
            } else {
                secret = Pin.encode(typed);
            }
        } finally {
            Pin.forget(typed);
            Pin.forget(again);
        }
        showPin();
    }

    private void say(String message, int kind) {
        JOptionPane.showMessageDialog(this, message, Messages.text("app.name"), kind);
    }

    private static int add(JPanel form, int row, String labelKey, Component field) {
        GridBagConstraints label = new GridBagConstraints();
        label.gridx = 0;
        label.gridy = row;
        label.anchor = GridBagConstraints.LINE_START;
        label.insets = new Insets(5, 6, 5, 6);
        form.add(new JLabel(Messages.text(labelKey)), label);

        GridBagConstraints value = new GridBagConstraints();
        value.gridx = 1;
        value.gridy = row;
        value.fill = GridBagConstraints.HORIZONTAL;
        value.weightx = 1;
        value.insets = new Insets(5, 6, 5, 6);
        form.add(field, value);
        return row + 1;
    }

    private static DefaultListCellRenderer named(Function<Object, String> name) {
        return new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected,
                                                          boolean focused) {
                return super.getListCellRendererComponent(list, value == null ? "" : name.apply(value), index, selected,
                        focused);
            }
        };
    }
}
