package com.hamza.cashdrawer.app;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * The secret number asked before the drawer is opened by hand. It is kept as a salted PBKDF2 hash, never as itself: the
 * settings file is readable by the cashier it is meant to stop.
 */
public final class Pin {

    private static final int ITERATIONS = 120_000;
    private static final int SALT_BYTES = 16;
    private static final int HASH_BITS = 256;
    public static final int SHORTEST = 4;

    private Pin() {
    }

    /** What a settings file keeps for {@code pin}: {@code salt:hash}, both Base64. */
    public static String encode(char[] pin) {
        byte[] salt = new byte[SALT_BYTES];
        new SecureRandom().nextBytes(salt);
        return Base64.getEncoder().encodeToString(salt) + ":" + Base64.getEncoder().encodeToString(hash(pin, salt));
    }

    /** Whether {@code pin} is the one {@code encoded} keeps. Never true for an empty or damaged {@code encoded}. */
    public static boolean matches(String encoded, char[] pin) {
        if (encoded == null || pin == null) {
            return false;
        }
        String[] parts = encoded.split(":");
        if (parts.length != 2) {
            return false;
        }
        try {
            byte[] salt = Base64.getDecoder().decode(parts[0]);
            byte[] kept = Base64.getDecoder().decode(parts[1]);
            return MessageDigest.isEqual(kept, hash(pin, salt));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] hash(char[] pin, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(pin, salt, ITERATIONS, HASH_BITS);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        } finally {
            spec.clearPassword();
        }
    }

    /** Wipes a number read from a password field. */
    public static void forget(char[] pin) {
        if (pin != null) {
            Arrays.fill(pin, '\0');
        }
    }
}
