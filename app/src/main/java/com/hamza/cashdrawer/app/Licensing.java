package com.hamza.cashdrawer.app;

import com.hamza.license.client.LicenseCheck;
import com.hamza.license.client.LicenseInfo;
import com.hamza.license.client.LicenseStatus;
import com.hamza.license.client.LicenseVerifier;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Properties;

/**
 * Whether this copy may open a drawer: a licence issued by License Manager for this computer, or the trial's days.
 *
 * <p>The licence is verified offline with the product's public key, which the build carries in
 * {@code license.properties}. A build with no key there is a developer's: it asks for no licence at all, and the
 * installer's script refuses to pack one.
 */
public final class Licensing {

    public static final int TRIAL_DAYS = 14;
    private static final long FRESH_MILLIS = 6 * 60 * 60 * 1000L;

    public enum Kind {
        /** A build with no public key: nothing is asked. */
        OPEN_BUILD,
        /** A valid licence. */
        LICENSED,
        /** No valid licence, and the trial has days left. */
        TRIAL,
        /** No valid licence, and the trial is over. */
        ENDED
    }

    /**
     * @param daysLeft the trial's days left, or a dated licence's; -1 for a permanent licence or an open build
     * @param status   what the licence file was found to be; {@code MISSING} for none
     * @param license  the licence whenever its signature is good, valid or not; else null
     */
    public record State(Kind kind, long daysLeft, LicenseStatus status, LicenseInfo license) {
        public boolean allowsOpening() {
            return kind != Kind.ENDED;
        }
    }

    private final String product;
    private final String publicKey;
    private final Path folder;
    private State cached;
    private long cachedAt;

    public Licensing(String product, String publicKey, Path folder) {
        this.product = Objects.requireNonNull(product, "product").strip();
        this.publicKey = publicKey == null ? "" : publicKey.strip();
        this.folder = Objects.requireNonNull(folder, "folder");
    }

    /** This build's product and key, over this computer's folder. */
    public static Licensing ofThisBuild() {
        Properties build = new Properties();
        try (InputStream in = Licensing.class.getResourceAsStream("license.properties")) {
            if (in != null) {
                build.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            }
        } catch (IOException ignored) {
            // no key read: an open build
        }
        return new Licensing(build.getProperty("product", "CASH_DRAWER"), build.getProperty("publicKey", ""),
                AppPaths.directory());
    }

    public boolean hasKey() {
        return !publicKey.isEmpty();
    }

    public Path licenseFile() {
        return folder.resolve("license.dat");
    }

    /** The state now, read again when it is hours old: a dated licence ends while the program runs. */
    public synchronized State current() {
        long now = System.currentTimeMillis();
        if (cached == null || now - cachedAt > FRESH_MILLIS) {
            cached = read();
            cachedAt = now;
        }
        return cached;
    }

    private State read() {
        if (!hasKey()) {
            return new State(Kind.OPEN_BUILD, -1, LicenseStatus.MISSING, null);
        }
        LicenseCheck check = verifier().verifyFile(licenseFile());
        return decide(check.getStatus(), check.getLicense(), trialStart(), LocalDate.now());
    }

    /** What a licence's check and the trial's first day come to on {@code today}. */
    static State decide(LicenseStatus status, LicenseInfo license, LocalDate trialStart, LocalDate today) {
        if (status == LicenseStatus.VALID && license != null) {
            Long left = license.daysRemaining(today);
            return new State(Kind.LICENSED, left == null ? -1 : left, status, license);
        }
        // A first day after today is a clock turned back: the trial is over.
        long used = ChronoUnit.DAYS.between(trialStart, today);
        long left = used < 0 ? 0 : Math.max(0, TRIAL_DAYS - used);
        return new State(left > 0 ? Kind.TRIAL : Kind.ENDED, left, status, license);
    }

    /**
     * Takes {@code chosen} as this computer's licence if it is a valid one, and answers what it was found to be. A file
     * that is not valid replaces nothing.
     */
    public synchronized LicenseCheck activate(Path chosen) throws IOException {
        if (!hasKey()) {
            throw new IllegalStateException("This build carries no public key");
        }
        LicenseCheck check = verifier().verifyFile(chosen);
        if (check.isValid()) {
            Files.createDirectories(folder);
            Files.copy(chosen, licenseFile(), StandardCopyOption.REPLACE_EXISTING);
            cached = null;
        }
        return check;
    }

    private LicenseVerifier verifier() {
        return LicenseVerifier.forProduct(product, publicKey).withLastSeenFile(folder.resolve("last-seen.dat"));
    }

    /** The trial's first day: the day this was first asked on this computer, written then. */
    private LocalDate trialStart() {
        Path file = folder.resolve("trial.dat");
        try {
            if (Files.isRegularFile(file)) {
                return LocalDate.parse(Files.readString(file, StandardCharsets.UTF_8).strip());
            }
        } catch (IOException | DateTimeParseException e) {
            // A file somebody damaged starts no new trial.
            return LocalDate.MIN.plusYears(1);
        }
        LocalDate today = LocalDate.now();
        try {
            Files.createDirectories(folder);
            Files.writeString(file, today.toString(), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // a folder that cannot be written gives a trial that starts again each run; nothing better is left
        }
        return today;
    }
}
