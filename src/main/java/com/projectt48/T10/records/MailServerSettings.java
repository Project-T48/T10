package com.projectt48.T10.records;

import com.projectt48.T10.enums.MailEncryption;
import com.projectt48.T10.functions.MailAddress;
import jakarta.annotation.Nullable;

import java.io.Serializable;
import java.util.Locale;

/**
 * An outgoing mail server (SMTP) and whom it sends as.
 *
 * @param username null for a server that asks for none
 * @param password null for none — or, on a screen, for the one recorded, which is never shown;
 * absent from {@link #toString()}
 * @param senderAddress the address the messages come from
 * @param senderName the name shown beside it, null for the realm's
 */
public record MailServerSettings(String host, int port, MailEncryption encryption, @Nullable String username,
                                 @Nullable String password, String senderAddress,
                                 @Nullable String senderName) implements Serializable {

    private static final int MAX_LENGTH = 255;
    private static final int MAX_PASSWORD = 512;

    /**
     * The same, its spaces trimmed, once everything needed is there. A missing password is left to
     * whoever knows whether one is recorded.
     *
     * @throws IllegalArgumentException naming what is wrong, never the password
     */
    public MailServerSettings checked() {
        String cleanHost = text(host, "server address");
        if (cleanHost == null || !cleanHost.matches("[A-Za-z0-9.:_-]+")) {
            throw new IllegalArgumentException("[T10] Mail server address missing or unreadable.");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("[T10] Mail server port refused: " + port + ".");
        }
        if (encryption == null) {
            throw new IllegalArgumentException("[T10] Mail server encryption missing.");
        }
        if (encryption == MailEncryption.NONE && !isLocal(cleanHost)) {
            throw new IllegalArgumentException("[T10] Sending mail in clear is accepted to the local machine only: "
                    + "choose STARTTLS or TLS for " + cleanHost + ".");
        }
        if (!MailAddress.isValid(senderAddress == null ? null : senderAddress.strip())) {
            throw new IllegalArgumentException("[T10] Mail sender address missing or refused.");
        }
        if (password != null && password.length() > MAX_PASSWORD) {
            throw new IllegalArgumentException("[T10] Mail server password too long.");
        }
        String cleanUser = text(username, "user name");
        return new MailServerSettings(cleanHost.toLowerCase(Locale.ROOT), port, encryption, cleanUser,
                cleanUser == null || password == null || password.isEmpty() ? null : password,
                senderAddress.strip(), text(senderName, "sender name"));
    }

    private static @Nullable String text(@Nullable String value, String what) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String clean = value.strip();
        if (clean.length() > MAX_LENGTH || clean.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("[T10] Mail " + what + " refused: too long, or a line break in it.");
        }
        return clean;
    }

    /** Written as this machine, not resolved: a name that resolves here today may not tomorrow. */
    private static boolean isLocal(String host) {
        return host.equalsIgnoreCase("localhost") || host.matches("127(\\.\\d{1,3}){3}") || host.equals("::1");
    }

    public MailServerSettings withPassword(@Nullable String other) {
        return new MailServerSettings(host, port, encryption, username, other, senderAddress, senderName);
    }

    @Override
    public String toString() {
        return "MailServerSettings[" + host + ":" + port + ", " + encryption + ", user=" + username + ", from="
                + senderAddress + "]";
    }
}
