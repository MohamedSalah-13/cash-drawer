package com.hamza.cashdrawer.app;

import atlantafx.base.theme.Styles;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

import java.time.LocalDate;
import java.util.List;

/** One day's openings, counted, with the day to choose. */
final class ReportWindow extends Stage {

    private static final int TOTAL = 0;
    private static final int PART = 1;

    private final List<OpenLog.Entry> entries;
    private final int limit;
    private final GridPane table = new GridPane();
    private int rows;

    /** {@code limit} is how many openings without a sale a day may have; 0 for no limit. */
    ReportWindow(List<OpenLog.Entry> entries, LocalDate day, int limit) {
        this.entries = entries;
        this.limit = limit;
        setTitle(Messages.text("report.title"));
        AppIcon.windows().applyTo(this);
        setResizable(false);
        table.setHgap(40);
        table.setVgap(6);
        DatePicker picker = new DatePicker(day);
        picker.setEditable(false);
        picker.valueProperty().addListener((property, was, now) -> show(now));
        HBox chosen = new HBox(10, new Label(Messages.text("report.day")), picker);
        chosen.setAlignment(Pos.CENTER_LEFT);
        VBox root = new VBox(16, chosen, table);
        root.setPadding(new Insets(20, 24, 24, 24));
        root.setMinWidth(380);
        root.setNodeOrientation(Messages.orientation());
        setScene(new Scene(root));
        show(day);
    }

    private void show(LocalDate day) {
        OpenReport report = OpenReport.of(entries, day);
        table.getChildren().clear();
        rows = 0;
        row("report.opened", report.opened(), TOTAL, false);
        row("report.print", report.print(), PART, false);
        row("report.http", report.http(), PART, false);
        row("report.command", report.command(), PART, false);
        // Of the two lines above, not a third way: one step further in.
        row("report.unnumbered", report.unnumbered(), PART + 1, false);
        row("report.nosale", report.withoutSale(), TOTAL, limit > 0 && report.withoutSale() > limit);
        row("report.hotkey", report.hotkey(), PART, false);
        row("report.tray", report.tray(), PART, false);
        row("report.test", report.test(), PART, false);
        report.byHand().forEach((who, count) -> line(Messages.text("report.by", who), count, PART, false));
        row("report.failed", report.failed(), TOTAL, false);
        row("report.wrongpin", report.wrongPin(), TOTAL, report.wrongPin() > 0);
        row("report.leftopen", report.leftOpen(), TOTAL, false);
        if (isShowing()) {
            sizeToScene();
        }
    }

    private void row(String key, int count, int depth, boolean alarming) {
        line(Messages.text(key), count, depth, alarming);
    }

    /** A total is at {@link #TOTAL} and bold; its parts are {@link #PART} or further in. */
    private void line(String text, int count, int depth, boolean alarming) {
        boolean total = depth == TOTAL;
        Label what = new Label(text);
        Label number = new Label(String.valueOf(count));
        for (Label label : List.of(what, number)) {
            if (total) {
                label.getStyleClass().add(Styles.TEXT_BOLD);
            }
            if (alarming) {
                label.getStyleClass().add(Styles.DANGER);
            }
        }
        if (!total) {
            GridPane.setMargin(what, new Insets(0, 0, 0, 16 * depth));
        }
        table.add(what, 0, rows);
        table.add(number, 1, rows++);
    }
}
