package com.projectt48.T10.functions;

import com.projectt48.T10.enums.Length;

import java.security.SecureRandom;

public class IdUtil {

    private static final String ALPHANUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZazertyuiopqsdfghjklmwxcvbn0123456789";
    private static final String NUMERIC = "0123456789";
    private static final String HEXADECIMAL = "0123456789abcdef";

    // Readable characters (excludes O, 0, I, l, 1 — visually similar)
    private static final String READABLE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";

    // Single reusable SecureRandom for security-sensitive generation (avoids predictability issues)
    private static final SecureRandom secureRnd = new SecureRandom();

    /**
     * Original generator: classic alphanumeric with a dash every 5 characters.
     */
    public static String generate(Length length) {
        int nb = 5;
        StringBuilder salt = new StringBuilder();
        while (salt.length() < length.getValue()) {
            if (salt.length() == nb && length.getValue() > nb + 1) {
                salt.append("-");
                nb = nb + 5;
            } else {
                salt.append(ALPHANUMERIC.charAt(secureRnd.nextInt(ALPHANUMERIC.length())));
            }
        }
        return salt.toString();
    }

    /**
     * Generates a digits-only ID (e.g. OTP codes, short validation tokens).
     */
    public static String generateNumeric(Length length) {
        StringBuilder salt = new StringBuilder();
        while (salt.length() < length.getValue()) {
            salt.append(NUMERIC.charAt(secureRnd.nextInt(NUMERIC.length())));
        }
        return salt.toString();
    }

    /**
     * Generates a hexadecimal ID (0-9, a-f). Useful for system identifiers or simulating hash
     * fragments.
     */
    public static String generateHex(Length length) {
        StringBuilder salt = new StringBuilder();
        while (salt.length() < length.getValue()) {
            salt.append(HEXADECIMAL.charAt(secureRnd.nextInt(HEXADECIMAL.length())));
        }
        return salt.toString();
    }

    /**
     * Generates a cryptographically secure token with no visually confusable characters. Ideal
     * for userRescueKey: users won't confuse 'O' and '0'.
     */
    public static String generateSecureRescueKey(Length length) {
        StringBuilder salt = new StringBuilder();
        while (salt.length() < length.getValue()) {
            salt.append(READABLE_CHARS.charAt(secureRnd.nextInt(READABLE_CHARS.length())));
        }
        return salt.toString();
    }
}