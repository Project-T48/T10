package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.SessionRenewalDataBase.Row;
import com.projectt48.T10.exceptions.TooManyAttemptsException;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.ConnectionChannel;
import com.projectt48.T10.records.RenewalLifetime;
import com.projectt48.T10.records.RenewalToken;
import com.projectt48.T10.security.ConnectionRegistry;
import com.projectt48.T10.security.IpRateLimiter;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.T10.service.SessionRenewalService;
import com.projectt48.T10.service.SessionRenewalService.Check;
import com.projectt48.T10.functions.ConfigHistory;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Renewing a session without a browser — by token, never by password. A client without a browser
 * whose session ended (its realm's idle timeout, a restart of the server) would otherwise have to
 * keep the password to log in again by itself: here it keeps a renewal token instead.
 *
 * <p>Each login that opens such a session starts a lineage; each renewal spends the token presented
 * and the session it opens is given the next one. A token presented a second time is a copy going
 * round: the lineage is revoked and the session it holds closed. A renewal goes through every check
 * of a login but the password — the account blocked or gone, the installation or the realm's login
 * switched off — and ends as every login ends (Auth#openRealm): held at its arrival when anything is
 * owed, never usable then. A cut of the account's connections (a password changed, an emergency
 * lock, a connection cut from Mon compte → Connexions) revokes its lineages; the realm's screen
 * chooses how long they last ({@link #lifetime}).
 */
public final class SessionRenewals {

    /** What the session a renewal replaces is told, if it is still open. */
    public static final String CLOSED_BY_RENEWAL = "T10ConnectionRenewed";

    private SessionRenewals() {
        // utility class
    }

    /**
     * A renewal token for the session just opened to this realm — the next of the lineage that
     * opened it, or the first of a new one.
     *
     * @return empty when the session is not usable, the realm renews nothing, or the lineage was
     * revoked meanwhile
     */
    public static Optional<RenewalToken> issue(String realmId, HttpSession session) {
        if (session == null || !Auth.isAuthenticated(realmId, session)) {
            return Optional.empty();
        }
        String idUser = ApiSupport.securityContext(realmId, session).getUserId();
        String lineage = lineageOf(session);
        Object channel = session.getAttribute(ConnectionChannel.ATTRIBUTE);
        String client = channel instanceof ConnectionChannel described ? described.client() : null;
        Optional<SessionRenewalService.Issued> issued =service().issue(realmId, idUser, lineage, client);
        issued.ifPresentOrElse(given -> {
            session.setAttribute(SessionRenewalService.SESSION_ATTRIBUTE, given.publicId());
            // Just noted as used by the issuance itself.
            session.setAttribute(ATTR_TOUCHED_AT, System.currentTimeMillis());
        }, () -> session.removeAttribute(SessionRenewalService.SESSION_ATTRIBUTE));
        return issued.map(given -> new RenewalToken(given.token(), given.renewableUntil()));
    }

    /**
     * Opens {@code session} on this realm for the account of a renewal token — spent here, whatever
     * comes of the session.
     *
     * @return as a login: Success, or ArrivalRequired when anything is owed; InvalidCredentials for a
     * token unknown, spent, out of its lifetime, or whose account is gone; Blocked, Locked,
     * LoginDisabled, SystemDisabled as a login says them
     */
    public static AuthResult renew(String realmId, String token, @Nullable String clientIp, HttpSession session) {
        if (KillSwitch.isEngaged()) {
            return ApiSupport.refuseBecauseDisabled(realmId, "renew");
        }
        try {
            IpRateLimiter.assertNotRateLimited("renew:" + realmId, clientIp, false);
        } catch (TooManyAttemptsException e) {
            return new AuthResult.Locked(e.getRetryAfterSeconds());
        }
        if (!AppContext.get().getConfig(realmId).isLoginAllowed()) {
            return new AuthResult.LoginDisabled();
        }
        Check check = service().check(token);
        Row row = check.row();
        if (row == null || !row.idRealm().equals(realmId)) {
            return new AuthResult.InvalidCredentials();
        }
        if (check.verdict() == SessionRenewalService.Verdict.REUSED) {
            revokeLineage(row, "a renewal token presented a second time — a copy is going round");
            return new AuthResult.InvalidCredentials();
        }
        if (!service().isLive(row, System.currentTimeMillis())) {
            service().revoke(row.publicId());
            return new AuthResult.InvalidCredentials();
        }
        String idUser = row.idUser();
        if (!AppContext.get().getUserService().realmIds(idUser).contains(realmId)) {
            service().revoke(row.publicId());
            return new AuthResult.InvalidCredentials();
        }
        Optional<AuthResult.Blocked> blocked = Auth.blockedResult(realmId, idUser);
        if (blocked.isPresent()) {
            // Kept: a block ends, and the lineage may go on then if it is still in its lifetime.
            return blocked.get();
        }
        if (!service().spend(row)) {
            // Spent by another call presenting the same token, at the same moment: a copy as well.
            revokeLineage(row, "a renewal token presented twice at once");
            return new AuthResult.InvalidCredentials();
        }
        // One session per lineage: the one it held, if still open, gives way to this one.
        ConnectionRegistry.closeHolding(idUser, realmId, row.publicId(), CLOSED_BY_RENEWAL);
        session.setAttribute(SessionRenewalService.SESSION_ATTRIBUTE, row.publicId());
        boolean passwordExpired = AppContext.get().getUserService().isPasswordExpired(realmId, idUser);
        LogAPI.info("SessionRenewals", "[T10] Session of identity " + idUser + " on " + realmId
                + " renewed by token (lineage " + row.publicId() + ").");
        return Auth.openRealm(realmId, idUser, passwordExpired, null, session);
    }

    /**
     * The client of this session logs out: the lineage it holds is revoked with it — a session that
     * ends of itself (idle, restart) keeps it, that is what it is for.
     */
    public static void revoke(String realmId, HttpSession session) {
        String lineage = lineageOf(session);
        if (lineage != null) {
            service().revoke(lineage);
            session.removeAttribute(SessionRenewalService.SESSION_ATTRIBUTE);
            LogAPI.info("SessionRenewals", "[T10] Renewal lineage " + lineage + " on " + realmId
                    + " revoked by its client's logout.");
        }
    }

    /** At most one note an hour of a lineage whose session serves: its idle lifetime counts from it. */
    private static final long TOUCH_EVERY_MS = TimeUnit.HOURS.toMillis(1);
    private static final String ATTR_TOUCHED_AT = "T10_RENEWAL_TOUCHED_AT";

    /**
     * The session served a call: its lineage, if it holds one, is noted as used — at most once an
     * hour, so its idle lifetime counts from the session's activity, not only from its renewals.
     */
    public static void touch(HttpSession session, long now) {
        String lineage = lineageOf(session);
        if (lineage == null) {
            return;
        }
        Object touched = session.getAttribute(ATTR_TOUCHED_AT);
        if (touched instanceof Long at && now - at < TOUCH_EVERY_MS) {
            return;
        }
        session.setAttribute(ATTR_TOUCHED_AT, now);
        service().touch(lineage, now);
    }

    /** Whether this is shaped as a renewal token ("t10r_"). */
    public static boolean isRenewalToken(@Nullable String token) {
        return SessionRenewalService.isRenewalToken(token);
    }

    // ===== Lifetime, the realm's screen =====

    /** How long this realm lets lineages last. */
    public static RenewalLifetime lifetime(String realmId) {
        return service().lifetime(realmId);
    }

    /**
     * Chooses how long this realm lets lineages last — at once, lineages already given included;
     * {@code days} 0 stops every renewal on this realm.
     *
     * @throws IllegalArgumentException out of range (RenewalLifetime)
     */
    public static void setLifetime(String realmId, int days, int idleHours) {
        RenewalLifetime lifetime = new RenewalLifetime(days, idleHours);
        ConfigHistory.changeRealm(realmId, () -> service().setLifetime(realmId, lifetime));
        LogAPI.info("SessionRenewals", "[T10] Renewal lifetime of realm [" + realmId + "]: " + days
                + " day(s), " + idleHours + " hour(s) unused.");
    }

    // ===== Within T10 =====

    /** The lineage this session holds, or null. */
    static @Nullable String lineageOf(HttpSession session) {
        try {
            return session != null && session.getAttribute(SessionRenewalService.SESSION_ATTRIBUTE) instanceof String id
                    ? id : null;
        } catch (IllegalStateException invalidated) {
            return null;
        }
    }

    private static void revokeLineage(Row row, String why) {
        service().revoke(row.publicId());
        ConnectionRegistry.closeHolding(row.idUser(), row.idRealm(), row.publicId(), Connections.CLOSED_BY_HOLDER);
        LogAPI.warn("SessionRenewals", "[T10] Renewal lineage " + row.publicId() + " of identity " + row.idUser()
                + " on " + row.idRealm() + " revoked: " + why + ".");
    }

    private static SessionRenewalService service() {
        return AppContext.get().getSessionRenewalService();
    }
}
