package com.projectt48.T10.security;

import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.internal.Length;
import com.projectt48.T10.functions.PeriodicTask;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.internal.ConnectionChannel;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * The steps clients without a browser hand over to one (T10-rest): a code to type in a browser, the
 * session the step is done for, and what the client finds when it asks — RAM only, ten minutes at
 * most. One hand-off per session: a session that needs another step keeps its code, so the browser
 * that has it goes on with the next one.
 */
public final class HandOffRegistry {

    /** How long a code is good for, from the step it was last given for. */
    public static final long LIFETIME_SECONDS = 600;
    /** The client's first pace between two asks (RFC 8628 interval). */
    public static final int POLL_INTERVAL_SECONDS = 5;
    /** What a client asking too fast adds to its pace (RFC 8628 slow_down). */
    private static final int SLOW_DOWN_SECONDS = 5;

    /** Session attribute: the hand-off this session waits on. */
    private static final String ATTR_HAND_OFF = "T10_HAND_OFF";

    /** Where a hand-off stands. */
    public enum Status {
        /** The browser has not done the step yet. */
        WAITING,
        /** Done: what the session is now says what comes next. */
        DONE,
        /** The browser tried and was refused for good: {@link HandOff#failure()} says why. */
        FAILED
    }

    /** What the client hears when it asks. */
    public enum PollAnswer { PENDING, SLOW_DOWN, DONE, FAILED, EXPIRED }

    /** One step handed over. */
    public static final class HandOff {
        private final String pollId;
        private final String code;
        private final String realmId;
        private final HttpSession target;
        private final long openedAt;
        private volatile HandOffStep step;
        private volatile Status status = Status.WAITING;
        private volatile @Nullable AuthResult failure;
        private volatile long expiresAt;
        private volatile long lastAsked;
        private volatile int interval = POLL_INTERVAL_SECONDS;

        private HandOff(String pollId, String code, String realmId, HttpSession target, HandOffStep step, long now) {
            this.pollId = pollId;
            this.code = code;
            this.realmId = realmId;
            this.target = target;
            this.openedAt = now;
            this.step = step;
            this.expiresAt = now + TimeUnit.SECONDS.toMillis(LIFETIME_SECONDS);
        }

        /** What the client asks with — never shown in a browser. */
        public String pollId() {
            return pollId;
        }

        /** What the person types in the browser. */
        public String code() {
            return code;
        }

        public String realmId() {
            return realmId;
        }

        /** The session the step is done for: the client's, not the browser's. */
        public HttpSession target() {
            return target;
        }

        /** When its login began, epoch milliseconds. */
        public long openedAt() {
            return openedAt;
        }

        /** The program its login is for, as it described itself, or null. */
        public @Nullable String client() {
            try {
                return target.getAttribute(ConnectionChannel.ATTRIBUTE) instanceof ConnectionChannel channel
                        ? channel.client() : null;
            } catch (IllegalStateException invalidated) {
                return null;
            }
        }

        public HandOffStep step() {
            return step;
        }

        public Status status() {
            return status;
        }

        /** Why the browser was refused, for a FAILED hand-off. */
        public @Nullable AuthResult failure() {
            return failure;
        }

        public long expiresAt() {
            return expiresAt;
        }

        /** The pace the client is asked to keep between two asks, in seconds. */
        public int interval() {
            return interval;
        }

        boolean expired(long now) {
            return now >= expiresAt;
        }
    }

    private static final Map<String, HandOff> BY_POLL_ID = new ConcurrentHashMap<>();
    private static final Map<String, HandOff> BY_CODE = new ConcurrentHashMap<>();

    static {
        PeriodicTask.every("hand-off-sweep", 60, 60, TimeUnit.SECONDS,
                () -> sweep(System.currentTimeMillis()));
    }

    private HandOffRegistry() {
        // utility class
    }

    /**
     * Hands this step of this session over: the session's code when it already has one still good,
     * given again for this step and ten more minutes; a new one otherwise.
     */
    public static HandOff open(String realmId, HttpSession target, HandOffStep step) {
        long now = System.currentTimeMillis();
        synchronized (target) {
            if (target.getAttribute(ATTR_HAND_OFF) instanceof String pollId) {
                HandOff existing = BY_POLL_ID.get(pollId);
                if (existing != null && !existing.expired(now) && existing.realmId.equals(realmId)) {
                    existing.step = step;
                    existing.status = Status.WAITING;
                    existing.failure = null;
                    existing.expiresAt = now + TimeUnit.SECONDS.toMillis(LIFETIME_SECONDS);
                    return existing;
                }
            }
            HandOff created = new HandOff(RandomText.generateSecureRescueKey(Length.idLong),
                    RandomText.generateSecureRescueKey(Length.idMedium), realmId, target, step, now);
            BY_POLL_ID.put(created.pollId, created);
            BY_CODE.put(created.code, created);
            target.setAttribute(ATTR_HAND_OFF, created.pollId);
            LogAPI.infoFor("T10", "HandOffRegistry", "[T10] Step " + step + " of a REST client of " + realmId
                    + " handed over to a browser.");
            return created;
        }
    }

    /** The hand-off a typed code designates — spaces and dashes ignored — while it is good. */
    public static Optional<HandOff> byCode(@Nullable String typed) {
        if (typed == null) {
            return Optional.empty();
        }
        String code = typed.replaceAll("[\\s-]", "");
        HandOff found = BY_CODE.get(code);
        return (found == null || found.expired(System.currentTimeMillis())) ? Optional.empty() : Optional.of(found);
    }

    /** The hand-off a client asks about, while it is good. */
    public static Optional<HandOff> byPollId(@Nullable String pollId) {
        HandOff found = pollId == null ? null : BY_POLL_ID.get(pollId);
        return (found == null || found.expired(System.currentTimeMillis())) ? Optional.empty() : Optional.of(found);
    }

    /**
     * The client asks where its hand-off stands — too soon after its last ask, it is told to slow
     * down, and its pace grows.
     */
    public static PollAnswer poll(@Nullable String pollId, long now) {
        HandOff handOff = pollId == null ? null : BY_POLL_ID.get(pollId);
        if (handOff == null || handOff.expired(now)) {
            if (handOff != null) {
                close(handOff);
            }
            return PollAnswer.EXPIRED;
        }
        synchronized (handOff) {
            // Half a second of leeway: a client keeping the pace to the second is not too fast.
            boolean tooSoon = handOff.lastAsked != 0 && now - handOff.lastAsked < TimeUnit.SECONDS.toMillis(handOff.interval) - 500;
            handOff.lastAsked = now;
            if (tooSoon) {
                handOff.interval += SLOW_DOWN_SECONDS;
                return PollAnswer.SLOW_DOWN;
            }
        }
        return switch (handOff.status) {
            case WAITING -> PollAnswer.PENDING;
            case DONE -> PollAnswer.DONE;
            case FAILED -> PollAnswer.FAILED;
        };
    }

    /** The browser did the step: the client finds it at its next ask. */
    public static void done(HandOff handOff) {
        handOff.status = Status.DONE;
    }

    /** The browser was refused for good — blocked, login closed, a link required. */
    public static void failed(HandOff handOff, AuthResult why) {
        handOff.failure = why;
        handOff.status = Status.FAILED;
    }

    /** Gone: the client has what it waited for, or will never have it. */
    public static void close(HandOff handOff) {
        BY_POLL_ID.remove(handOff.pollId);
        BY_CODE.remove(handOff.code);
        try {
            synchronized (handOff.target) {
                if (handOff.pollId.equals(handOff.target.getAttribute(ATTR_HAND_OFF))) {
                    handOff.target.removeAttribute(ATTR_HAND_OFF);
                }
            }
        } catch (IllegalStateException invalidated) {
            // The session went first: nothing left to unmark.
        }
    }

    /** The hand-off this session waits on, if any is still good. */
    public static Optional<HandOff> of(@Nullable HttpSession target) {
        if (target == null) {
            return Optional.empty();
        }
        try {
            return (target.getAttribute(ATTR_HAND_OFF) instanceof String pollId) ? byPollId(pollId) : Optional.empty();
        } catch (IllegalStateException invalidated) {
            return Optional.empty();
        }
    }

    /** Drops every hand-off past its time, and those whose session has gone. */
    static void sweep(long now) {
        for (HandOff handOff : List.copyOf(BY_POLL_ID.values())) {
            boolean gone;
            try {
                handOff.target.getCreationTime();
                gone = false;
            } catch (IllegalStateException invalidated) {
                gone = true;
            }
            if (gone || handOff.expired(now)) {
                close(handOff);
            }
        }
    }
}
