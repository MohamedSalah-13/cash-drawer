package com.hamza.cashdrawer.app;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Every opening of the drawer, one line each, appended to a CSV file a shop's owner opens in Excel: when, why, the
 * Windows user, and whether the drawer took the command.
 *
 * <p>Excel keeps the file it opened from being written. A line that cannot be appended then waits in
 * {@code openings.pending.csv} beside it, and goes into the log, in order, at the next opening once Excel has let go -
 * none is lost. The program's own "opening log" shows a copy (see {@link #copyForReading(Path)}), so Excel never holds
 * the real file in the first place.
 */
public final class OpenLog {

    /** What became of an opening, as the log's result column says it. */
    static final String OPENED = "OPENED";
    static final String FAILED = "FAILED";
    static final String CLOSED = "CLOSED";
    static final String LEFT_OPEN = "LEFT_OPEN";
    /** The detail of an opening refused for its secret number. */
    static final String WRONG_PIN = "WRONG_PIN";

    /** One line of the log, read back. */
    record Entry(LocalDateTime time, String reason, String user, String result, String detail) {
    }

    private static final String HEADER = "time,reason,user,result,detail";
    /** The mark that makes Excel read the file as UTF-8. */
    private static final String BOM = "﻿";
    private static final DateTimeFormatter COPY_NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss");

    private final Path file;

    public OpenLog(Path file) {
        this.file = Objects.requireNonNull(file, "file").toAbsolutePath();
    }

    public Path file() {
        return file;
    }

    /** Where lines wait while the log cannot be written: {@code openings.pending.csv}. */
    Path pendingFile() {
        return sibling(".pending.csv");
    }

    /** Taken by whichever process writes - the tray program, or a command another program runs. */
    private Path lockFile() {
        return sibling(".lock");
    }

    private Path sibling(String ending) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return file.resolveSibling((dot > 0 ? name.substring(0, dot) : name) + ending);
    }

    /** Writes one opening. A log that cannot be written never stops a drawer from opening. */
    public void record(String reason, boolean opened, String detail) {
        record(reason, "", opened ? OPENED : FAILED, detail);
    }

    /** As {@link #record(String, boolean, String)}; the line is {@code who}'s, or the Windows user's when that is empty. */
    synchronized void record(String reason, String who, String result, String detail) {
        String line = String.join(",",
                DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS)),
                cell(reason), cell(who.isEmpty() ? System.getProperty("user.name", "") : who), result, cell(detail));
        try {
            locked(() -> write(List.of(line)));
        } catch (IOException e) {
            System.err.println("The opening was not logged: " + e.getMessage() + System.lineSeparator() + line);
        }
    }

    /** Puts the lines still waiting into the log, if it can be written now. */
    public synchronized void flush() {
        try {
            locked(() -> write(List.of()));
        } catch (IOException e) {
            System.err.println("The waiting openings were not logged: " + e.getMessage());
        }
    }

    /**
     * A copy of the log, the waiting lines included, in {@code folder}, named by the time: the file a person opens, so
     * that Excel holds the copy and never the log itself. Empty while nothing was logged.
     */
    public synchronized Optional<Path> copyForReading(Path folder) throws IOException {
        flush();
        List<String> waiting = waiting();
        if ((!Files.exists(file) || Files.size(file) == 0) && waiting.isEmpty()) {
            return Optional.empty();
        }
        Files.createDirectories(folder);
        String name = file.getFileName().toString().replaceFirst("\\.csv$", "");
        Path copy = folder.resolve(name + " " + COPY_NAME.format(LocalDateTime.now()) + ".csv");
        StringBuilder text = new StringBuilder();
        if (Files.exists(file) && Files.size(file) > 0) {
            text.append(Files.readString(file, StandardCharsets.UTF_8));
        } else {
            text.append(BOM).append(HEADER).append(System.lineSeparator());
        }
        waiting.forEach(line -> text.append(line).append(System.lineSeparator()));
        Files.writeString(copy, text, StandardCharsets.UTF_8);
        return Optional.of(copy);
    }

    /** The log's lines, the waiting ones last, without its header; a line of an older or a damaged log as it is. */
    synchronized List<String> lines() throws IOException {
        List<String> lines = new ArrayList<>();
        if (Files.isRegularFile(file)) {
            // Not readAllLines: one byte that is not UTF-8, from a program that saved the file, would hide every line.
            new String(Files.readAllBytes(file), StandardCharsets.UTF_8).lines().forEach(lines::add);
        }
        lines.addAll(waiting());
        lines.removeIf(line -> line.isBlank() || line.replace(BOM, "").equals(HEADER));
        return lines;
    }

    /** The log's lines read back; what is not a line of this program's is left out. */
    List<Entry> entries() throws IOException {
        List<Entry> entries = new ArrayList<>();
        for (String line : lines()) {
            List<String> cells = cells(line);
            if (cells.size() < 5) {
                continue;
            }
            try {
                entries.add(new Entry(LocalDateTime.parse(cells.get(0)), cells.get(1), cells.get(2), cells.get(3), cells.get(4)));
            } catch (DateTimeParseException notOurs) {
                // a line somebody typed into a copy, or of another program
            }
        }
        return entries;
    }

    /** The cells of one line, as {@link #cell} wrote them. */
    static List<String> cells(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted && c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                cell.append('"');
                i++;
            } else if (c == '"') {
                quoted = !quoted;
            } else if (c == ',' && !quoted) {
                cells.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        cells.add(cell.toString());
        return cells;
    }

    /**
     * Text from outside - a document's name, a web program's invoice, a cashier's name - fit for a line of the log: no
     * control characters, none that turn the direction of what follows them, and no longer than {@code longest}.
     */
    static String plain(String text, int longest) {
        if (text == null) {
            return "";
        }
        String clean = text.replaceAll("[\\p{Cc}\\u2028\\u2029\\u202A-\\u202E\\u2066-\\u2069]+", " ").strip();
        return clean.codePointCount(0, clean.length()) <= longest ? clean
                : clean.substring(0, clean.offsetByCodePoints(0, longest)).strip();
    }

    /** Appends the waiting lines and then {@code lines} to the log; what cannot be appended waits. Holds the lock. */
    private void write(List<String> lines) throws IOException {
        List<String> waiting = waiting();
        if (waiting.isEmpty() && lines.isEmpty()) {
            return;
        }
        List<String> all = new ArrayList<>(waiting);
        all.addAll(lines);
        try {
            append(all);
        } catch (IOException busy) {
            // Most often Excel, which keeps a file it opened from being written. The waiting lines are already
            // waiting; the new ones join them.
            if (!lines.isEmpty()) {
                Files.write(pendingFile(), lines, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND);
            }
            return;
        }
        if (!waiting.isEmpty()) {
            // Emptied, not deleted: in an installed copy the cashier may not make files in the folder, so a deleted one
            // could not be made again for the next lines that have to wait.
            Files.write(pendingFile(), new byte[0]);
        }
    }

    /** Adds lines to the log, never rewriting it: in an installed copy the cashier may only add to it. */
    private void append(List<String> lines) throws IOException {
        StringBuilder text = new StringBuilder();
        // The installer makes the log empty; its header comes with the first line.
        if (!Files.exists(file) || Files.size(file) == 0) {
            text.append(BOM).append(HEADER).append(System.lineSeparator());
        }
        lines.forEach(line -> text.append(line).append(System.lineSeparator()));
        AppendOnly.append(file, text.toString().getBytes(StandardCharsets.UTF_8));
    }

    private List<String> waiting() throws IOException {
        Path pending = pendingFile();
        return Files.isRegularFile(pending) ? Files.readAllLines(pending, StandardCharsets.UTF_8) : List.of();
    }

    /** Runs {@code work} holding the log's lock, so two processes never move the waiting lines at once. */
    private void locked(Work work) throws IOException {
        Files.createDirectories(file.getParent());
        try (FileChannel channel = FileChannel.open(lockFile(), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock ignored = channel.lock()) {
            work.run();
        }
    }

    @FunctionalInterface
    private interface Work {
        void run() throws IOException;
    }

    static String cell(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String flat = text.replace('\r', ' ').replace('\n', ' ');
        // A cell a spreadsheet would run as a formula is written as text.
        if ("=+-@".indexOf(flat.charAt(0)) >= 0) {
            flat = "'" + flat;
        }
        return flat.contains(",") || flat.contains("\"") ? "\"" + flat.replace("\"", "\"\"") + "\"" : flat;
    }
}
