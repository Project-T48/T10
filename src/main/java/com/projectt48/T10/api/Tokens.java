package com.projectt48.T10.api;

import com.projectt48.T10.service.ApiTokenService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.IdentityProofRefusedException;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.ApiTokenCheck;
import com.projectt48.T10.records.ApiTokenInfo;
import com.projectt48.T10.records.ApiTokenIssued;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.logFacility.LogAPI;

import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

// =====================================================================

/**
 * Opaque API tokens: a credential a machine can carry, where a password plus a second factor cannot
 * go.
 */
public final class Tokens {
    private Tokens() {
    }

    public static final long DEFAULT_LIFETIME_DAYS = ApiTokenService.DEFAULT_LIFETIME_DAYS;

    public static ApiTokenIssued issue(String realmId, String idUser, String label,
                                       Set<Role> roles, Duration lifetime) {
        if (KillSwitch.isEngaged()) {
            // A switch that only blocked login would still let an installation hand out durable
            // credentials that outlive whatever it was engaged for.
            LogAPI.warn("Tokens", "[T10] Token issuance refused on " + realmId
                    + ": installation disabled by its operator (-D" + KillSwitch.PROPERTY + ").");
            throw new IllegalStateException("[T10] Installation disabled: no token can be issued.");
        }
        long expiresAt = (lifetime == null) ? -1 : System.currentTimeMillis() + lifetime.toMillis();
        return AppContext.get().getApiTokenService().issue(realmId, idUser, label, roles, expiresAt);
    }

    public static Optional<ApiTokenInfo> verify(String presentedToken) {
        ApiTokenCheck check = check(presentedToken);
        return check.status() == ApiTokenCheck.Status.VALID ? Optional.of(check.info()) : Optional.empty();
    }

    public static ApiTokenCheck check(String presentedToken) {
        if (KillSwitch.isEngaged()) {
            return ApiTokenCheck.invalid();
        }
        Optional<ApiTokenInfo> verified = AppContext.get().getApiTokenService().verify(presentedToken);
        if (verified.isEmpty()) {
            return ApiTokenCheck.invalid();
        }
        // Only once the secret is right: a token guessed from its public part learns nothing,
        // not even that its account is blocked.
        ApiTokenInfo info = verified.get();
        Optional<AccountBlock> block = AppContext.get().getUserBlockService()
                .getActiveBlock(info.idUser(), info.realmId());
        if (block.isPresent()) {
            LogAPI.warn("Tokens", "[T10] API token refused — publicId [" + info.publicId()
                    + "]: account blocked on realm [" + info.realmId() + "].");
            return ApiTokenCheck.blocked(info, block.get().timestampEnd());
        }
        return ApiTokenCheck.valid(info);
    }

    public static List<ApiTokenInfo> list(String realmId, String idUser) {
        return AppContext.get().getApiTokenService().list(realmId, idUser);
    }

    /**
     * Issues a token for the account this session holds — one rescue key.
     *
     * @throws IdentityProofRefusedException the rescue key is wrong or already used
     * @throws IllegalArgumentException the session is not logged into this realm, or a role was
     * asked for that the account does not hold
     */
    public static ApiTokenIssued issue(String realmId, String label, Set<Role> roles, Duration lifetime,
                                       String rescueKey, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Token issuance");
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Token issuance");
        return issue(realmId, idUser, label, roles, lifetime);
    }

    /**
     * VaadinSession overload of {@link #issue(String, String, Set, Duration, String, HttpSession)}.
     */
    public static ApiTokenIssued issue(String realmId, String label, Set<Role> roles, Duration lifetime,
                                       String rescueKey, VaadinSession session) {
        return issue(realmId, label, roles, lifetime, rescueKey, VaadinSessionBridge.toHttpSession(session));
    }

    public static boolean revoke(String realmId, String idUser, String publicId) {
        return AppContext.get().getApiTokenService().revoke(realmId, idUser, publicId);
    }

    /** Revokes one token of the account this session holds — one rescue key. */
    public static boolean revoke(String realmId, String publicId, String rescueKey, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Token revocation");
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Token revocation");
        return revoke(realmId, idUser, publicId);
    }

    /** VaadinSession overload of {@link #revoke(String, String, String, HttpSession)}. */
    public static boolean revoke(String realmId, String publicId, String rescueKey, VaadinSession session) {
        return revoke(realmId, publicId, rescueKey, VaadinSessionBridge.toHttpSession(session));
    }

    /** Revokes every token of the account this session holds — one rescue key, once. */
    public static int revokeAll(String realmId, String rescueKey, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Revocation of all tokens");
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Revocation of all tokens");
        return revokeAll(realmId, idUser);
    }

    /** VaadinSession overload of {@link #revokeAll(String, String, HttpSession)}. */
    public static int revokeAll(String realmId, String rescueKey, VaadinSession session) {
        return revokeAll(realmId, rescueKey, VaadinSessionBridge.toHttpSession(session));
    }

    public static int revokeAll(String realmId, String idUser) {
        return AppContext.get().getApiTokenService().revokeAll(realmId, idUser);
    }
}
