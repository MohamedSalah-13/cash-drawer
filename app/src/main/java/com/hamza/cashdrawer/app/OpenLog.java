package com.hamza.cashdrawer.app;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Every opening of the drawer, one line each, appended to a CSV file a shop's owner opens in Excel: when, why, the
 * Windows user, and whether the drawer took the command.
 *
 * <p>Excel keeps the file it opened from being written. A line that cannot be appended then waits in
 * {@code openings.pending.csv} beside it, and goes into the log, in order, at the next opening once Excel has let go -
 * none is lost. The program's own "opening log" shows a copy (see {@link #copyForReading(Path)}), so Excel never holds
 * the real file in the first place.
 *
 * <p>A line waits for the log's lock two seconds at most. One that is put in neither file - the lock was not given, or
 * neither file can be written - is held by the process and written at the next chance. The waiting file is not
 * protected as the log is: the process remembers the lines it left there and writes again any that went from it.
 * {@link #backlog()} says what is not in the log yet, for the tray's icon.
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
    /** How long a line waits for the log's lock, while another process writes, before it is held for later. */
    private static final long LOCK_MILLIS = 2000;

    /** What is not in the log yet, as this process last saw it, and how many of its lines it wrote again. */
    record Backlog(int waiting, int unwritten, int restored) {

        /** Whether any line is not in the log yet: waiting in the file, or held by this process. */
        boolean behind() {
            return waiting > 0 || unwritten > 0;
        }
    }

    private final Path file;
    private final long lockMillis;
    /** This process's lines that are in no file yet. */
    private final List<String> held = new ArrayList<>();
    /** This process's lines left in the waiting file, until they are seen in the log. */
    private final List<String> queued = new ArrayList<>();
    /** The log's length when the first of {@link #queued} was left waiting: they can only be after it. */
    private long queuedFrom;
    private int restored;
    private volatile Backlog backlog = new Backlog(0, 0, 0);

    public OpenLog(Path file) {
        this(file, LOCK_MILLIS);
    }

    /** {@code lockMillis} is {@link #LOCK_MILLIS}, but for a test. */
    OpenLog(Path file, long lockMillis) {
        this.file = Objects.requireNonNull(file, "file").toAbsolutePath();
        this.lockMillis = lockMillis;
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
        held.add(line);
        try {
            locked(this::write);
        } catch (IOException e) {
            System.err.println("The opening could not be logged now: " + e.getMessage() + System.lineSeparator() + line);
        } finally {
            noteBacklog();
        }
    }

    /** Puts the lines still waiting into the log, if it can be written now. */
    public synchronized void flush() {
        try {
            locked(this::write);
        } catch (IOException e) {
            System.err.println("The waiting openings were not logged: " + e.getMessage());
        } finally {
            noteBacklog();
        }
    }

    /** What is not in the log yet, as of this process's last write; never waits for one. */
    Backlog backlog() {
        return backlog;
    }

    private void noteBacklog() {
        int waiting;
        int missing;
        try {
            List<String> inFile = waiting();
            waiting = inFile.size();
            missing = missing(inFile).size();
        } catch (IOException unreadable) {
            waiting = backlog.waiting();
            missing = 0;
        }
        backlog = new Backlog(waiting, held.size() + missing, restored);
    }

    /**
     * A copy of the log, the waiting lines included, in {@code folder}, named by the time: the file a person opens, so
     * that Excel holds the copy and never the log itself. Empty while nothing was logged.
     */
    public synchronized Optional<Path> copyForReading(Path folder) throws IOException {
        flush();
        List<String> waiting = notInLog();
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
        lines.addAll(notInLog());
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

    /**
     * Appends what is not in the log yet: the waiting file's lines, this process's that went from it, and those it
     * holds. What cannot be appended waits in the file. Holds the lock.
     */
    private void write() throws IOException {
        List<String> waiting = waiting();
        List<String> missing = missing(waiting);
        if (waiting.isEmpty() && missing.isEmpty() && held.isEmpty()) {
            queued.clear();
            return;
        }
        List<String> all = new ArrayList<>(waiting);
        all.addAll(missing);
        all.addAll(held);
        try {
            append(all);
        } catch (IOException busy) {
            // Most often Excel, which keeps a file it opened from being written. The waiting lines are already
            // waiting; this process's join them. One that went from the file is still remembered.
            if (!held.isEmpty()) {
                if (queued.isEmpty()) {
                    queuedFrom = Files.isRegularFile(file) ? Files.size(file) : 0;
                }
                Files.write(pendingFile(), held, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND);
                queued.addAll(held);
                held.clear();
            }
            return;
        }
        restored += missing.size();
        queued.clear();
        held.clear();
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

    /** The lines not in the log yet: the waiting file's, this process's that went from it, and those it holds. */
    private List<String> notInLog() throws IOException {
        List<String> waiting = waiting();
        List<String> lines = new ArrayList<>(waiting);
        lines.addAll(missing(waiting));
        lines.addAll(held);
        return lines;
    }

    /**
     * This process's lines it left waiting that are neither in the waiting file now nor in the log since, where another
     * process may have moved them. None while the log cannot be read: they are looked for again at the next write.
     */
    private List<String> missing(List<String> waiting) {
        if (queued.isEmpty()) {
            return List.of();
        }
        Map<String, Integer> found = new HashMap<>();
        try {
            linesSince(queuedFrom).forEach(line -> found.merge(line, 1, Integer::sum));
        } catch (IOException unreadable) {
            return List.of();
        }
        waiting.forEach(line -> found.merge(line, 1, Integer::sum));
        List<String> missing = new ArrayList<>();
        for (String line : queued) {
            if (found.merge(line, -1, Integer::sum) < 0) {
                missing.add(line);
            }
        }
        return missing;
    }

    /** The log's lines from byte {@code from} on; all of them if it is shorter than that now. */
    private List<String> linesSince(long from) throws IOException {
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        try (SeekableByteChannel channel = Files.newByteChannel(file)) {
            long size = channel.size();
            channel.position(size < from ? 0 : from);
            ByteBuffer tail = ByteBuffer.allocate(Math.toIntExact(size - channel.position()));
            while (tail.hasRemaining() && channel.read(tail) >= 0) {
                // read on
            }
            return new String(tail.array(), 0, tail.position(), StandardCharsets.UTF_8).lines().toList();
        }
    }

    /** Runs {@code work} holding the log's lock, so two processes never move the waiting lines at once. */
    private void locked(Work work) throws IOException {
        Files.createDirectories(file.getParent());
        try (FileChannel channel = FileChannel.open(lockFile(), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock ignored = lock(channel)) {
            work.run();
        }
    }

    /** The log's lock, asked for again until {@link #lockMillis} have passed. */
    private FileLock lock(FileChannel channel) throws IOException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(lockMillis);
        while (true) {
            try {
                FileLock lock = channel.tryLock();
                if (lock != null) {
                    return lock;
                }
            } catch (OverlappingFileLockException inThisProcess) {
                // another OpenLog of this process's writes
            }
            if (System.nanoTime() - deadline >= 0) {
                throw new IOException("the log's lock was not given in " + lockMillis + " ms");
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("interrupted while waiting for the log's lock");
            }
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
