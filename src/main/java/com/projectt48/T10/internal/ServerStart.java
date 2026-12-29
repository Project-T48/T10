package com.projectt48.T10.internal;

import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionActivationListener;
import jakarta.servlet.http.HttpSessionEvent;

import java.io.Serializable;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;

/**
 * This start of the application, told from every other: an open page learns from it that the server it
 * finds again is not the one it left, and a session kept by the container that it was opened before a stop.
 */
public final class ServerStart {

    /** Longest stop after which what was open may be given back; past it, one signs in again. */
    public static final Duration SHORT_STOP = Duration.ofMinutes(2);

    /** Drawn at each start; it names nothing and opens nothing. */
    private static final String ID = draw();
    private static final long AT = System.currentTimeMillis();

    private static final String ATTRIBUTE = "T10_SERVER_START";

    private ServerStart() {
        // utility class
    }

    /** What tells this start from another — public, sent to any page that asks. */
    public static String id() {
        return ID;
    }

    /** Remembers in this session that it was signed in to during this start. */
    public static void mark(HttpSession session) {
        if (!(session.getAttribute(ATTRIBUTE) instanceof Mark mark) || !mark.start.equals(ID)) {
            session.setAttribute(ATTRIBUTE, new Mark(ID));
        }
    }

    /**
     * How long the application was stopped since this session was last served, when it comes from an
     * earlier start — null for a session of this one, or one nothing was ever signed in to.
     */
    public static @Nullable Duration stoppedFor(HttpSession session) {
        if (!(session.getAttribute(ATTRIBUTE) instanceof Mark mark) || mark.start.equals(ID)) {
            return null;
        }
        // Told by the container as it puts the session away; one that says nothing leaves the last request,
        // which is earlier: the stop then seems longer than it was, never shorter.
        long stoppedAt = mark.stoppedAt > 0 ? mark.stoppedAt : session.getLastAccessedTime();
        return Duration.ofMillis(Math.max(0, AT - stoppedAt));
    }

    private static String draw() {
        byte[] drawn = new byte[16];
        new SecureRandom().nextBytes(drawn);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(drawn);
    }

    /** The start a session was signed in to during, and when the container put the session away. */
    static final class Mark implements HttpSessionActivationListener, Serializable {

        private static final long serialVersionUID = 1L;

        private final String start;
        private volatile long stoppedAt;

        Mark(String start) {
            this.start = start;
        }

        Mark(String start, long stoppedAt) {
            this.start = start;
            this.stoppedAt = stoppedAt;
        }

        @Override
        public void sessionWillPassivate(HttpSessionEvent event) {
            stoppedAt = System.currentTimeMillis();
        }
    }
}
