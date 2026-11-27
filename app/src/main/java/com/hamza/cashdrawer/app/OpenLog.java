package com.hamza.cashdrawer.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Every opening of the drawer, one line each, appended to a CSV file a shop's owner opens in Excel: when, why, the
 * Windows user, and whether the drawer took the command.
 */
public final class OpenLog {

    private static final String HEADER = "time,reason,user,result,detail";
    private final Path file;

    public OpenLog(Path file) {
        this.file = Objects.requireNonNull(file, "file");
    }

    public Path file() {
        return file;
    }

    /** Writes one opening. A log that cannot be written never stops a drawer from opening. */
    public synchronized void record(String reason, boolean opened, String detail) {
        String line = String.join(",",
                DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS)),
                cell(reason), cell(System.getProperty("user.name", "")), opened ? "OPENED" : "FAILED", cell(detail));
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            if (!Files.exists(file)) {
                // The mark makes Excel read the file as UTF-8.
                Files.writeString(file, "﻿" + HEADER + System.lineSeparator(), StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            Files.writeString(file, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("The opening was not logged: " + e.getMessage());
        }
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
