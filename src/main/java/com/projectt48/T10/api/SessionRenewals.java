package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.SessionRenewalDataBase.Row;
import com.projectt48.T10.exceptions.TooManyAttemptsException;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.internal.ConnectionChannel;
import com.projectt48.T10.records.RenewalPolicy;
import com.projectt48.T10.records.UserId;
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
 * lock, a connection cut from Mon compte → Connexions) revokes its lineages. Whether a realm renews
 * at all, asks the second factor, and for how long: its {@link #policy}, declared by its class
 * (RestSupport#sessionRenewal) and changed on T10's screen.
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
     * Opens {@code session} on this realm for the account of a renewal token. A token recognised is
     * spent at once, whatever comes next — a second factor refused, a block, the account gone: only
     * the session this call opens is given the next one.
     *
     * @return as a login: Success, or ArrivalRequired when anything is owed; AwaitingOtp when the realm
     * asks the code of an account that has a second factor (Auth#verifyOtp goes on, as at a login);
     * InvalidCredentials for a token unknown, spent, out of its lifetime, or whose account is gone;
     * Blocked, Locked, LoginDisabled, SystemDisabled as a login says them
     */
    public static AuthResult renew(String realmId, String token, @Nullable String clientIp, HttpSession session) {
        return ApiSupport.logRefusal(realmId, "renewal token", renewWith(realmId, token, clientIp, session), null,
                session);
    }

    private static AuthResult renewWith(String realmId, String token, @Nullable String clientIp, HttpSession session) {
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
        if (!service().spend(row)) {
            // Spent by another call presenting the same token, at the same moment: a copy as well.
            revokeLineage(row, "a renewal token presented twice at once");
            return new AuthResult.InvalidCredentials();
        }
        String idUser = row.idUser();
        // Spent from here on: one session per lineage — the one it held, if still open, gives way.
        ConnectionRegistry.closeHolding(idUser, realmId, row.publicId(), CLOSED_BY_RENEWAL);
        if (!service().isLive(row, System.currentTimeMillis())
                || !AppContext.get().getUserService().realmIds(idUser).contains(realmId)) {
            service().revoke(row.publicId());
            return new AuthResult.InvalidCredentials();
        }
        Optional<AuthResult.Blocked> blocked = Auth.blockedResult(realmId, idUser);
        if (blocked.isPresent()) {
            // Spent all the same: once the block ends, the account logs in again by password.
            service().revoke(row.publicId());
            return blocked.get();
        }
        session.setAttribute(SessionRenewalService.SESSION_ATTRIBUTE, row.publicId());
        boolean passwordExpired = AppContext.get().getUserService().isPasswordExpired(realmId, idUser);
        if (service().policy(realmId).requireOtp() && AppContext.get().getUserService().isUseOtp(realmId, idUser)) {
            // The code, as at a login: Auth#verifyOtp opens the realm, and the session its next token.
            ApiSupport.securityContext(realmId, session).setAwaiting2Fa(new UserId(idUser), session);
            ApiSupport.markPasswordExpired(session, realmId, passwordExpired);
            LogAPI.infoFor("T10", "SessionRenewals", "[T10] Renewal of identity " + idUser + " on " + realmId
                    + " (lineage " + row.publicId() + "): second factor asked.");
            return new AuthResult.AwaitingOtp(idUser);
        }
        LogAPI.infoFor("T10", "SessionRenewals", "[T10] Session of identity " + idUser + " on " + realmId
                + " renewed by token (lineage " + row.publicId() + ").");
        return Auth.openRealm(realmId, idUser, passwordExpired, null, session);
    }

    /**
     * A renewal waiting for its second factor was refused for good (too many codes): its lineage —
     * spent already — is revoked, nothing renews from it any more.
     */
    static void secondFactorRefused(String realmId, HttpSession session) {
        String lineage = lineageOf(session);
        if (lineage != null) {
            service().revoke(lineage);
            session.removeAttribute(SessionRenewalService.SESSION_ATTRIBUTE);
            LogAPI.warnFor("T10", "SessionRenewals", "[T10] Renewal lineage " + lineage + " on " + realmId
                    + " revoked: too many second-factor codes refused.");
        }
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
            LogAPI.infoFor("T10", "SessionRenewals", "[T10] Renewal lineage " + lineage + " on " + realmId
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

    // ===== Policy, the realm's screen =====

    /** Whether and how this realm renews sessions by token. */
    public static RenewalPolicy policy(String realmId) {
        return service().policy(realmId);
    }

    /**
     * Sets this realm's policy — at once, lineages already given included; switched off, every
     * lineage of the realm is revoked. What is set here prevails over RestSupport#sessionRenewal,
     * restarts included.
     *
     * @throws IllegalArgumentException for a technical realm, which no client logs into
     */
    public static void setPolicy(String realmId, RenewalPolicy policy) {
        if (AppContext.get().getConfig(realmId).isTechnicalRealm()) {
            throw new IllegalArgumentException("[T10] The technical realm [" + realmId
                    + "] renews no session: login is impossible there.");
        }
        int[] revoked = {0};
        ConfigHistory.changeRealm(realmId, () -> revoked[0] = service().setPolicy(realmId, policy));
        LogAPI.infoFor("T10", "SessionRenewals", "[T10] Renewal policy of realm [" + realmId + "]: " + policy
                + (revoked[0] > 0 ? " — " + revoked[0] + " lineage(s) revoked." : "."));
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
        LogAPI.warnFor("T10", "SessionRenewals", "[T10] Renewal lineage " + row.publicId() + " of identity " + row.idUser()
                + " on " + row.idRealm() + " revoked: " + why + ".");
    }

    private static SessionRenewalService service() {
        return AppContext.get().getSessionRenewalService();
    }
}
