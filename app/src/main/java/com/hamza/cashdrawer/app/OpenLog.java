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
 * {@code openings.pending.csv} beside it, and goes into the log at the next write once Excel has let go. The program's
 * own "opening log" shows a copy (see {@link #copyForReading(Path)}), so Excel never holds the real file in the first
 * place.
 *
 * <p>A line waits for the log's lock two seconds at most, and then waits in that file anyway. One that no file takes
 * is held by the process and written at the next chance. The waiting file is not protected as the log is: the process
 * remembers the lines it left there and writes again any that went from it - into the log, or into that file while the
 * log cannot be written. {@link #backlog()} says what is not in the log yet, for the tray's icon.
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
    /** How long a line waits for the log's lock, while another process writes, before it waits in the file without. */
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
    /** For a test: run while the waiting file's lines are in the log and the file is not emptied yet. */
    private Runnable beforeEmptying = () -> {
    };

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
        writeOrLeave("The opening could not be logged now");
    }

    /** Puts the lines still waiting into the log, if it can be written now. */
    public synchronized void flush() {
        writeOrLeave("The waiting openings were not logged");
    }

    /** What is not in the log yet, as of this process's last write; never waits for one. */
    Backlog backlog() {
        return backlog;
    }

    /** For a test: what another process does while this one moves the waiting lines. */
    void beforeEmptying(Runnable step) {
        beforeEmptying = step;
    }

    /**
     * Writes what is not in the log yet, holding its lock. When that fails, this process's lines wait in the file
     * anyway: a process that ends - a command another program ran - would take what it holds with it.
     */
    private void writeOrLeave(String failure) {
        try {
            locked(this::write);
        } catch (IOException e) {
            System.err.println(failure + ": " + e.getMessage());
            try {
                leave(queued.isEmpty() ? List.of() : Objects.requireNonNullElse(missing(waiting()), List.of()), null);
            } catch (IOException unwritable) {
                System.err.println("Nor could they wait beside it: " + unwritable.getMessage() + System.lineSeparator()
                        + String.join(System.lineSeparator(), held));
            }
        } finally {
            noteBacklog();
        }
    }

    private void noteBacklog() {
        int waiting = backlog.waiting();
        int unwritten = held.size();
        try {
            List<String> inFile = waiting();
            waiting = inFile.size();
            List<String> missing = missing(inFile);
            // While the log cannot be read, a line gone from the file may be in it or not: it counts as not.
            unwritten += (missing == null ? unmatched(inFile, List.of()) : missing).size();
        } catch (IOException unreadable) {
            // The file's lines as last seen.
        }
        backlog = new Backlog(waiting, unwritten, restored);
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
     * holds. The file's are moved only if it can be emptied after, so that none is written twice. What cannot be
     * appended waits in the file. Holds the log's lock, and the waiting file's from reading it to emptying it: a line
     * another process leaves there meanwhile, not given the log's lock, is never emptied with the lines read.
     */
    private void write() throws IOException {
        Path pending = pendingFile();
        try (FileChannel emptying = forEmptying(pending);
             FileLock ignored = emptying == null ? null : lock(emptying, false, "the waiting file's")) {
            List<String> waiting = emptying == null ? waiting() : read(emptying);
            List<String> missing = missing(waiting);
            // While the log cannot be read, which of this process's lines reached it is not known: all stay in mind.
            boolean known = missing != null;
            if (!known) {
                missing = List.of();
            }
            List<String> all = new ArrayList<>(emptying == null ? List.of() : waiting);
            all.addAll(missing);
            all.addAll(held);
            if (!all.isEmpty()) {
                try {
                    append(all);
                } catch (IOException busy) {
                    // Most often Excel, which keeps a file it opened from being written. The waiting lines are already
                    // waiting; this process's join them.
                    leave(missing, emptying);
                    return;
                }
                restored += missing.size();
                held.clear();
            }
            if (known && (waiting.isEmpty() || emptying != null)) {
                queued.clear();
            }
            if (emptying != null && !waiting.isEmpty()) {
                beforeEmptying.run();
                // Emptied, not deleted: in an installed copy the cashier may not make files in the folder, so a deleted
                // one could not be made again for the next lines that have to wait.
                emptying.truncate(0);
            }
        }
    }

    /**
     * The waiting file, opened to be read and emptied; {@code null} if there is none, or while another program keeps it
     * from being written.
     */
    private static FileChannel forEmptying(Path pending) {
        if (!Files.isRegularFile(pending)) {
            return null;
        }
        try {
            return FileChannel.open(pending, StandardOpenOption.READ, StandardOpenOption.WRITE);
        } catch (IOException kept) {
            return null;
        }
    }

    /**
     * Puts this process's lines that went from the waiting file, and those it holds, at the end of that file, and keeps
     * them in mind until they are seen in the log. Through {@code locked}, the file already open under its lock, or
     * else under its lock.
     */
    private void leave(List<String> missing, FileChannel locked) throws IOException {
        if (missing.isEmpty() && held.isEmpty()) {
            return;
        }
        if (queued.isEmpty()) {
            queuedFrom = Files.isRegularFile(file) ? Files.size(file) : 0;
        }
        StringBuilder text = new StringBuilder();
        missing.forEach(line -> text.append(line).append(System.lineSeparator()));
        held.forEach(line -> text.append(line).append(System.lineSeparator()));
        ByteBuffer bytes = StandardCharsets.UTF_8.encode(text.toString());
        if (locked != null) {
            addTo(locked, bytes);
        } else {
            Path pending = pendingFile();
            try (FileChannel channel = FileChannel.open(pending, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 FileLock ignored = lock(channel, false, "the waiting file's")) {
                addTo(channel, bytes);
            }
        }
        restored += missing.size();
        queued.addAll(held);
        held.clear();
    }

    private static void addTo(FileChannel channel, ByteBuffer bytes) throws IOException {
        long at = channel.size();
        while (bytes.hasRemaining()) {
            at += channel.write(bytes, at);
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

    /** The waiting file's lines, read under its lock, shared with other readers. */
    private List<String> waiting() throws IOException {
        Path pending = pendingFile();
        if (!Files.isRegularFile(pending)) {
            return List.of();
        }
        try (FileChannel channel = FileChannel.open(pending, StandardOpenOption.READ);
             FileLock ignored = lock(channel, true, "the waiting file's")) {
            return read(channel);
        }
    }

    /** The lines of a waiting file, read as the log is: a byte that is not UTF-8 stops no line after it from being logged. */
    private static List<String> read(FileChannel channel) throws IOException {
        ByteBuffer bytes = ByteBuffer.allocate(Math.toIntExact(channel.size()));
        while (bytes.hasRemaining() && channel.read(bytes, bytes.position()) >= 0) {
            // read on
        }
        return new String(bytes.array(), 0, bytes.position(), StandardCharsets.UTF_8).lines()
                .filter(line -> !line.isBlank()).toList();
    }

    /** The lines not in the log yet: the waiting file's, this process's that went from it, and those it holds. */
    private List<String> notInLog() throws IOException {
        List<String> waiting = waiting();
        List<String> lines = new ArrayList<>(waiting);
        lines.addAll(Objects.requireNonNullElse(missing(waiting), List.of()));
        lines.addAll(held);
        return lines;
    }

    /**
     * This process's lines it left waiting that are neither in the waiting file now nor in the log since, where another
     * process may have moved them; {@code null} while the log cannot be read, as which reached it is not known then.
     */
    private List<String> missing(List<String> waiting) {
        if (queued.isEmpty()) {
            return List.of();
        }
        try {
            return unmatched(waiting, linesSince(queuedFrom));
        } catch (IOException unreadable) {
            return null;
        }
    }

    /** This process's lines it left waiting that are not among {@code waiting} and {@code logged}, repeats counted. */
    private List<String> unmatched(List<String> waiting, List<String> logged) {
        Map<String, Integer> found = new HashMap<>();
        waiting.forEach(line -> found.merge(line, 1, Integer::sum));
        logged.forEach(line -> found.merge(line, 1, Integer::sum));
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
             FileLock ignored = lock(channel, false, "the log's")) {
            work.run();
        }
    }

    /** A lock on {@code channel}'s file, {@code whose} it is, asked for again until {@link #lockMillis} have passed. */
    private FileLock lock(FileChannel channel, boolean shared, String whose) throws IOException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(lockMillis);
        while (true) {
            try {
                FileLock lock = channel.tryLock(0, Long.MAX_VALUE, shared);
                if (lock != null) {
                    return lock;
                }
            } catch (OverlappingFileLockException inThisProcess) {
                // another OpenLog of this process's writes
            }
            if (System.nanoTime() - deadline >= 0) {
                throw new IOException(whose + " lock was not given in " + lockMillis + " ms");
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("interrupted while waiting for " + whose + " lock");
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
