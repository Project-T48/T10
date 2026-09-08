package com.projectt48.T10.api;

import com.projectt48.T10.Service.ApiTokenService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.records.ApiTokenInfo;
import com.projectt48.T10.records.ApiTokenIssued;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.logFacility.LogAPI;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

// =====================================================================

/**
 * Opaque API tokens: a credential a machine can carry, where a password plus a second factor
 * cannot go.
 * <p>
 * A token reads {@code t10_<publicId>_<secret>}. It carries no information and is not signed —
 * there is nothing to decode and nothing to verify inside it. Its only property is that it is
 * unguessable, and its validity is established by finding it in the register, never by inspecting
 * it.
 *
 * <h2>What it can do</h2>
 * A token holds a subset of its owner's roles, chosen at creation and re-checked against the
 * account's CURRENT roles on every use. It can therefore only ever do less than the person who
 * issued it, and taking a role away from someone disarms the tokens they already handed out —
 * without anyone having to remember they exist.
 *
 * <h2>What it does not replace</h2>
 * A token is a possession factor on its own, which is why it fits a machine client that cannot
 * complete an OTP challenge. It is not a way around 2FA for a person: a human signing in still
 * goes through {@link Auth#login} and their second factor.
 */
public final class Tokens {
    private Tokens() {
        // groupe statique, non instanciable
    }


    /**
     * The lifetime T10's own creation screen offers by default. Not enforced — {@link #issue}
     * accepts any term, including none — but it is the value a screen should preselect, so the
     * safe choice is the one taken by default rather than the one that has to be remembered.
     */
    public static final long DEFAULT_LIFETIME_DAYS = ApiTokenService.DEFAULT_LIFETIME_DAYS;


    /**
     * Creates a token. <b>The readable value is in the result and exists nowhere else</b> — only
     * its hash is stored, so it can never be shown again. Hand it to its owner now or revoke it.
     *
     * @param roles     the roles the token may use; anything the account does not currently hold is
     *                  dropped rather than refused, so asking for more than you have grants nothing
     * @param lifetime  how long it stays valid, or null for a token with no term
     */
    public static ApiTokenIssued issue(String realmId, String idUser, String label,
                                       Set<Role> roles, Duration lifetime) {
        if (KillSwitch.isEngaged()) {
            // A switch that only blocked login would still let an installation hand out durable
            // credentials that outlive whatever it was engaged for.
            LogAPI.warn("Tokens", "[T10] Émission de jeton refusée sur " + realmId
                    + " : installation désactivée par l'exploitant (-D" + KillSwitch.PROPERTY + ").");
            throw new IllegalStateException("[T10] Installation désactivée : aucun jeton ne peut être émis.");
        }
        long expiresAt = (lifetime == null) ? -1 : System.currentTimeMillis() + lifetime.toMillis();
        return AppContext.get().getApiTokenService().issue(realmId, idUser, label, roles, expiresAt);
    }


    /**
     * Checks a presented token and returns what it stands for — empty if it is not valid, for any
     * reason.
     * <p>
     * One undifferentiated empty on purpose: distinguishing "unknown" from "revoked" from "expired"
     * would let a caller probe which publicIds exist. The log records the distinction; the answer
     * does not.
     * <p>
     * The roles on the result are already intersected with the account's current roles — authorise
     * against those, never against what the token was created with.
     */
    public static Optional<ApiTokenInfo> verify(String presentedToken) {
        if (KillSwitch.isEngaged()) {
            return Optional.empty();
        }
        return AppContext.get().getApiTokenService().verify(presentedToken);
    }


    /**
     * Every token ever issued for this account on this realm, newest first — revoked and expired
     * ones included, because "this one was revoked last month" is part of what an owner needs to
     * see. Never contains a usable secret.
     */
    public static List<ApiTokenInfo> list(String realmId, String idUser) {
        return AppContext.get().getApiTokenService().list(realmId, idUser);
    }


    /**
     * Revokes one token, immediately and permanently.
     *
     * @return false if that token does not belong to this account on this realm — the ownership
     *         check is enforced here so no caller can revoke someone else's by publicId
     */
    public static boolean revoke(String realmId, String idUser, String publicId) {
        return AppContext.get().getApiTokenService().revoke(realmId, idUser, publicId);
    }


    /**
     * Revokes every live token of this account on this realm at once, returning how many were cut.
     * For "this account is compromised", where going one by one is what someone under pressure
     * gets wrong.
     */
    public static int revokeAll(String realmId, String idUser) {
        return AppContext.get().getApiTokenService().revokeAll(realmId, idUser);
    }
}
