package com.hamza.cashdrawer.app;

import com.hamza.license.client.LicenseCheck;
import com.hamza.license.client.MachineIdTool;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.ComponentOrientation;
import java.awt.FlowLayout;
import java.nio.file.Path;

/** Where this copy stands - licensed, on trial, or ended - with the two things a customer does about it. */
final class LicenseDialog extends JDialog {

    private final Licensing licensing;
    private final Runnable changed;
    private final JLabel state = new JLabel();

    LicenseDialog(Licensing licensing, Runnable changed) {
        super((java.awt.Frame) null, Messages.text("license.title"), false);
        this.licensing = licensing;
        this.changed = changed;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setAlwaysOnTop(true);

        state.setBorder(BorderFactory.createEmptyBorder(16, 18, 10, 18));
        JButton machine = new JButton(Messages.text("license.machine"));
        JButton choose = new JButton(Messages.text("license.choose"));
        JButton close = new JButton(Messages.text("license.close"));
        machine.setEnabled(licensing.hasKey());
        choose.setEnabled(licensing.hasKey());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 8, 10));
        buttons.add(machine);
        buttons.add(choose);
        buttons.add(close);
        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(state, BorderLayout.CENTER);
        getContentPane().add(buttons, BorderLayout.SOUTH);

        // The library's own window: the machine's number, a copy button, a QR and a ready message.
        machine.addActionListener(event -> MachineIdTool.show(Messages.text("app.name"), true));
        choose.addActionListener(event -> chooseFile());
        close.addActionListener(event -> dispose());

        applyComponentOrientation(ComponentOrientation.RIGHT_TO_LEFT);
        state.setText(Messages.text("license.reading"));
        pack();
        setLocationRelativeTo(null);
        refresh();
    }

    /** Reads the state off the screen's thread: a licence bound to a machine reads the machine, which takes a second. */
    private void refresh() {
        new SwingWorker<Licensing.State, Void>() {
            @Override
            protected Licensing.State doInBackground() {
                return licensing.current();
            }

            @Override
            protected void done() {
                try {
                    state.setText("<html><div style='width:360px'>" + describe(get()).replace("\n", "<br>") + "</div></html>");
                } catch (Exception e) {
                    state.setText(String.valueOf(e.getMessage()));
                }
                pack();
            }
        }.execute();
    }

    static String describe(Licensing.State now) {
        return switch (now.kind()) {
            case OPEN_BUILD -> Messages.text("license.state.open");
            case LICENSED -> {
                String customer = now.license().getCustomer();
                String who = customer == null || customer.isBlank() ? "" : Messages.text("license.state.customer", customer) + "\n";
                yield who + (now.daysLeft() < 0 ? Messages.text("license.state.permanent")
                        : Messages.text("license.state.dated", String.valueOf(now.license().getExpiresAt()), now.daysLeft()));
            }
            case TRIAL -> Messages.text("license.state.trial", now.daysLeft()) + rejection(now);
            case ENDED -> Messages.text("license.state.ended") + rejection(now);
        };
    }

    /** Why the licence file on this computer is not accepted; nothing when there is none. */
    private static String rejection(Licensing.State now) {
        return switch (now.status()) {
            case MISSING, VALID -> "";
            default -> "\n" + Messages.text("license.status." + now.status().name());
        };
    }

    private void chooseFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(Messages.text("license.choose"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path chosen = chooser.getSelectedFile().toPath();
        new SwingWorker<LicenseCheck, Void>() {
            @Override
            protected LicenseCheck doInBackground() throws Exception {
                return licensing.activate(chosen);
            }

            @Override
            protected void done() {
                try {
                    LicenseCheck check = get();
                    if (check.isValid()) {
                        changed.run();
                        say(Messages.text("license.activated"), JOptionPane.INFORMATION_MESSAGE);
                    } else {
                        say(Messages.text("license.status." + check.getStatus().name()), JOptionPane.ERROR_MESSAGE);
                    }
                } catch (Exception e) {
                    say(String.valueOf(e.getCause() == null ? e.getMessage() : e.getCause().getMessage()),
                            JOptionPane.ERROR_MESSAGE);
                }
                refresh();
            }
        }.execute();
    }

    private void say(String message, int kind) {
        JOptionPane.showMessageDialog(this, message, Messages.text("app.name"), kind);
    }
}
