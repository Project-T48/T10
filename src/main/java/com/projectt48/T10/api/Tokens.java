package com.projectt48.T10.api;

import com.projectt48.T10.service.ApiTokenService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.exceptions.IdentityProofRefusedException;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.ApiTokenCheck;
import com.projectt48.T10.records.ApiTokenInfo;
import com.projectt48.T10.records.ApiTokenIssued;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.logFacility.LogAPI;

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

    public static ApiTokenIssued issueWithoutProof(String realmId, String idUser, String label,
                                       Set<String> permissions, Duration lifetime) {
        requireNotDisabled(realmId);
        long expiresAt = (lifetime == null) ? -1 : System.currentTimeMillis() + lifetime.toMillis();
        return AppContext.get().getApiTokenService().issue(realmId, idUser, label, permissions, expiresAt);
    }

    private static void requireNotDisabled(String realmId) {
        if (KillSwitch.isEngaged()) {
            // A switch that only blocked login would still let an installation hand out durable
            // credentials that outlive whatever it was engaged for.
            LogAPI.warnFor("T10", "Tokens", "[T10] Token issuance refused on " + realmId
                    + ": installation disabled by its operator (-D" + KillSwitch.PROPERTY + ").");
            throw new IllegalStateException("[T10] Installation disabled: no token can be issued.");
        }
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
            LogAPI.warnFor("T10", "Tokens", "[T10] API token refused — publicId [" + info.publicId()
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
     * @throws IllegalArgumentException the session is not logged into this realm, or a permission was
     * asked for that the account does not hold
     */
    public static ApiTokenIssued issue(String realmId, String label, Set<String> permissions, Duration lifetime,
                                       String rescueKey, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Token issuance");
        // What would refuse the token anyway is looked at before the key is spent on it.
        requireNotDisabled(realmId);
        AppContext.get().getApiTokenService().requireHeld(realmId, idUser, permissions);
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Token issuance");
        return issueWithoutProof(realmId, idUser, label, permissions, lifetime);
    }

    /** For the application's own code: nobody is asked anything — see {@link #revoke} for the holder of the account. */
    public static boolean revokeWithoutProof(String realmId, String idUser, String publicId) {
        return AppContext.get().getApiTokenService().revoke(realmId, idUser, publicId);
    }

    /** Revokes one token of the account this session holds — one rescue key. */
    public static boolean revoke(String realmId, String publicId, String rescueKey, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Token revocation");
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Token revocation");
        return revokeWithoutProof(realmId, idUser, publicId);
    }

    /** Revokes every token of the account this session holds — one rescue key, once. */
    public static int revokeAll(String realmId, String rescueKey, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Revocation of all tokens");
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Revocation of all tokens");
        return revokeAllWithoutProof(realmId, idUser);
    }

    /** For the application's own code: nobody is asked anything — see {@link #revokeAll} for the holder of the account. */
    public static int revokeAllWithoutProof(String realmId, String idUser) {
        return AppContext.get().getApiTokenService().revokeAll(realmId, idUser);
    }
}
