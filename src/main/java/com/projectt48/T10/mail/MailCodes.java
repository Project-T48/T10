package com.projectt48.T10.mail;

import com.projectt48.T10.enums.MailCodeState;
import com.projectt48.T10.enums.MailType;
import com.projectt48.T10.functions.PeriodicTask;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * The codes sent by mail: 8 digits, 10 minutes, one use, 5 tries — bound to the realm, to what they were
 * asked for, to whom, and to the session that asked. Only a digest is kept, in memory: a restart asks
 * for another code. Asking again cancels the one before.
 */
public final class MailCodes {

    public static final int DIGITS = 8;
    public static final int MINUTES = 10;
    static final int TRIES = 5;

    /** What a code is for: one asked for one of these opens none of the others. */
    public enum Purpose { REGISTRATION, CONFIRM_ADDRESS, FORGOTTEN_PASSWORD, ADMIN_ADDRESS }

    /** Where a code stands — what a recovery may do without one depends on it. */
    enum Standing {
        /** Being sent. */
        UNDER_WAY,
        /** Taken by the server. */
        SENT,
        /** The server could not be reached, or refused. */
        OUTAGE,
        /** None sent: a limit is reached — which is not an outage. */
        LIMITED,
        /** None sent: the account's address was never confirmed. */
        NOT_CONFIRMED,
        /** None sent: no account behind the address. */
        NO_ACCOUNT
    }

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Map<String, Code> CODES = new ConcurrentHashMap<>();

    static {
        PeriodicTask.every("t10-mail-codes-cleaner", MINUTES, MINUTES, TimeUnit.MINUTES,
                () -> CODES.values().removeIf(code -> code.isStale(System.currentTimeMillis())));
    }

    private MailCodes() {
        // utility class
    }

    /** One code asked for; every method locks it, so that two tries at once count two. */
    static final class Code {
        private final String subject;
        private final byte[] salt = new byte[16];
        private final long askedAt = System.currentTimeMillis();
        private byte[] digest;
        private int triesLeft = TRIES;
        private volatile Standing standing;

        private Code(String subject, Standing standing) {
            this.subject = subject;
            this.standing = standing;
            RANDOM.nextBytes(this.salt);
        }

        boolean isFor(String expectedSubject) {
            return subject.equals(expectedSubject);
        }

        Standing standing() {
            return standing;
        }

        void standing(Standing now) {
            this.standing = now;
        }

        private synchronized void holds(String clear) {
            this.digest = digest(clear);
        }

        /** Whether this is the code, for this subject. A wrong one counts; {@code spend} uses it up. */
        synchronized boolean matches(String expectedSubject, @Nullable String typed, boolean spend) {
            String clean = typed == null ? "" : typed.replaceAll("[\\s-]", "");
            if (clean.isEmpty() || digest == null || triesLeft <= 0
                    || System.currentTimeMillis() - askedAt > TimeUnit.MINUTES.toMillis(MINUTES)
                    || !subject.equals(expectedSubject)) {
                return false;
            }
            if (!MessageDigest.isEqual(digest, digest(clean))) {
                triesLeft--;
                return false;
            }
            if (spend) {
                digest = null;
            }
            return true;
        }

        /** Kept well past the code: a recovery reads where it stood. */
        private boolean isStale(long now) {
            return now - askedAt > TimeUnit.HOURS.toMillis(1);
        }

        private byte[] digest(String clear) {
            try {
                MessageDigest sha = MessageDigest.getInstance("SHA-256");
                sha.update(salt);
                return sha.digest(clear.getBytes(StandardCharsets.UTF_8));
            } catch (NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
    }

    private static String attribute(String realmId, Purpose purpose) {
        return "T10_MAIL_CODE_" + purpose + "_" + realmId;
    }

    /** The code this session last asked for this, if any. */
    static Optional<Code> of(HttpSession session, String realmId, Purpose purpose) {
        return session != null && session.getAttribute(attribute(realmId, purpose)) instanceof String handle
                ? Optional.ofNullable(CODES.get(handle)) : Optional.empty();
    }

    /** Starts over: whatever this session held for this is cancelled. */
    static Code open(HttpSession session, String realmId, Purpose purpose, String subject, Standing standing) {
        forget(session, realmId, purpose);
        String handle = UUID.randomUUID().toString();
        Code code = new Code(subject, standing);
        CODES.put(handle, code);
        session.setAttribute(attribute(realmId, purpose), handle);
        return code;
    }

    static void forget(HttpSession session, String realmId, Purpose purpose) {
        if (session.getAttribute(attribute(realmId, purpose)) instanceof String handle) {
            CODES.remove(handle);
            session.removeAttribute(attribute(realmId, purpose));
        }
    }

    /**
     * Sends a code and waits for the server's answer.
     *
     * @param subject whom or what the code is for: the account, or the address of one that does not exist yet
     * @param name whom the message greets, null for nobody yet
     */
    static MailCodeState send(MailService mail, HttpSession session, String realmId, Purpose purpose, String subject,
                              String address, @Nullable String name, Locale language, @Nullable String clientIp) {
        if (!mail.isAvailable(realmId)) {
            return MailCodeState.NOT_AVAILABLE;
        }
        if (!MailQuota.take(realmId, address, clientIp, purpose == Purpose.CONFIRM_ADDRESS)) {
            LogAPI.warnFor("T10", "MailCodes", "[T10] Code not sent on " + realmId + " (" + purpose + "): too many asked for "
                    + "within the hour.");
            // The code sent before still stands — if it was for the same one.
            if (of(session, realmId, purpose).filter(code -> code.isFor(subject)).isEmpty()) {
                open(session, realmId, purpose, subject, Standing.LIMITED);
            }
            return MailCodeState.LIMITED;
        }
        Code code = open(session, realmId, purpose, subject, Standing.UNDER_WAY);
        return deliver(mail, code, realmId, purpose, address, name, language)
                ? MailCodeState.SENT : MailCodeState.OUTAGE;
    }

    /** Draws the code, sends it, and records where it stands. */
    static boolean deliver(MailService mail, Code code, String realmId, Purpose purpose, String address,
                           @Nullable String name, Locale language) {
        String clear = String.format(Locale.ROOT, "%0" + DIGITS + "d", RANDOM.nextInt(100_000_000));
        code.holds(clear);
        boolean accepted = false;
        try {
            accepted = mail.send(realmId, purpose == Purpose.FORGOTTEN_PASSWORD ? MailType.FORGOTTEN_PASSWORD
                    : MailType.CONFIRM_ADDRESS, address, language, MailData.code(name, clear, MINUTES)).isAccepted();
        } finally {
            code.standing(accepted ? Standing.SENT : Standing.OUTAGE);
        }
        return accepted;
    }
}
