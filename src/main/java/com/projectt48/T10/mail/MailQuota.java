package com.projectt48.T10.mail;

import com.projectt48.T10.functions.MailAddress;
import com.projectt48.T10.functions.PeriodicTask;
import jakarta.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * How many codes may be sent within the hour: per mailbox, per mailbox and IP address, per IP address, per
 * realm — so that nobody's mailbox can be flooded from a T10 page. In memory, and only digests of what is
 * counted.
 *
 * <p>Several addresses together can use up what a mailbox may receive, and keep its holder waiting for the
 * next hour: the price of a mailbox nobody can flood. What the holder asks for once signed in is counted
 * apart, out of a stranger's reach.
 */
final class MailQuota {

    static final int PER_MAILBOX = 15;
    /** For one mailbox from one address: nobody uses up alone what its holder may ask for. */
    static final int PER_MAILBOX_AND_IP = 5;
    static final int PER_IP = 20;
    static final int PER_REALM = 300;
    private static final long WINDOW_MS = TimeUnit.HOURS.toMillis(1);

    private static final Map<String, Deque<Long>> SENT = new HashMap<>();
    private static final byte[] SALT = new SecureRandom().generateSeed(16);

    static {
        PeriodicTask.every("t10-mail-quota-cleaner", 30, 30, TimeUnit.MINUTES, () -> {
            synchronized (SENT) {
                long now = System.currentTimeMillis();
                SENT.values().removeIf(times -> recent(times, now) == 0);
            }
        });
    }

    private MailQuota() {
        // utility class
    }

    private record Limit(String key, int max) {
    }

    /**
     * Counts one more code, all the limits together — false, nothing counted, when one is reached.
     *
     * @param signedIn asked for by the holder of the account this address is of
     */
    static boolean take(String realmId, String address, @Nullable String clientIp, boolean signedIn) {
        long now = System.currentTimeMillis();
        String mailbox = MailAddress.mailbox(address);
        List<Limit> limits = new ArrayList<>();
        limits.add(new Limit(digest(signedIn ? "mailbox-holder" : "mailbox", realmId, mailbox), PER_MAILBOX));
        limits.add(new Limit(digest("realm", realmId, ""), PER_REALM));
        if (clientIp != null && !clientIp.isBlank()) {
            limits.add(new Limit(digest("mailbox-ip", realmId, mailbox + "\n" + clientIp), PER_MAILBOX_AND_IP));
            limits.add(new Limit(digest("ip", realmId, clientIp), PER_IP));
        }
        synchronized (SENT) {
            for (Limit limit : limits) {
                Deque<Long> times = SENT.get(limit.key());
                if (times != null && recent(times, now) >= limit.max()) {
                    return false;
                }
            }
            limits.forEach(limit -> SENT.computeIfAbsent(limit.key(), key -> new ArrayDeque<>()).add(now));
        }
        return true;
    }

    private static int recent(Deque<Long> times, long now) {
        while (!times.isEmpty() && now - times.peekFirst() >= WINDOW_MS) {
            times.removeFirst();
        }
        return times.size();
    }

    /** For the tests, which send more in a minute than anybody in an hour. */
    static void forgetAll() {
        synchronized (SENT) {
            SENT.clear();
        }
    }

    private static String digest(String kind, String realmId, String value) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(SALT);
            return kind + ":" + Base64.getEncoder().encodeToString(
                    sha.digest((realmId + "\n" + value).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
