package com.projectt48.T10.functions;

import jakarta.annotation.Nullable;

import java.util.Locale;

/** What T10 accepts as an address to write to: one plain address, and nothing that could be more than one. */
public final class MailAddress {

    private static final int MAX_LENGTH = 254;

    private MailAddress() {
        // utility class
    }

    /** One @, a name before it, a domain after it, and no character that means something to a mail header. */
    public static boolean isValid(@Nullable String address) {
        return address != null && address.length() <= MAX_LENGTH
                && address.matches("[^\\s@<>(),;:\\\\\"\\[\\]\\p{Cntrl}]{1,64}@[\\p{L}\\p{N}]([\\p{L}\\p{N}.-]*[\\p{L}\\p{N}])?")
                && !address.contains("..");
    }

    /**
     * Whether T10 may write to it: valid, and not one it made up for the installation's administrator,
     * which no mail reaches.
     */
    public static boolean isReachable(@Nullable String address) {
        return isValid(address) && !AdminAccountBootstrap.isPlaceholder(address);
    }

    /** The mailbox behind an address, for counting: « name+label@ » is « name@ ». */
    public static String mailbox(String address) {
        String clean = address.strip().toLowerCase(Locale.ROOT);
        int at = clean.lastIndexOf('@');
        int plus = clean.indexOf('+');
        return plus > 0 && plus < at ? clean.substring(0, plus) + clean.substring(at) : clean;
    }
}
