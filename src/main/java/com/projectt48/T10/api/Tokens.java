package com.projectt48.T10.api;

import com.projectt48.T10.Service.ApiTokenService;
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

    public static final long DEFAULT_LIFETIME_DAYS = ApiTokenService.DEFAULT_LIFETIME_DAYS;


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


    public static Optional<ApiTokenInfo> verify(String presentedToken) {
        ApiTokenCheck check = check(presentedToken);
        return check.status() == ApiTokenCheck.Status.VALID ? Optional.of(check.info()) : Optional.empty();
    }


    public static ApiTokenCheck check(String presentedToken) {
        if (KillSwitch.isEngaged()) {
            return ApiTokenCheck.invalid();
        }
        ApiTokenService service = AppContext.get().getApiTokenService();
        Optional<ApiTokenInfo> owner = service.findUsable(presentedToken);
        if (owner.isPresent()) {
            Optional<AccountBlock> block = AppContext.get().getUserBlockService()
                    .getActiveBlock(owner.get().idUser(), owner.get().realmId());
            if (block.isPresent()) {
                service.spendVerificationTime(presentedToken);
                LogAPI.warn("Tokens", "[T10] Jeton d'API refusé — publicId [" + owner.get().publicId()
                        + "] : compte bloqué sur le realm [" + owner.get().realmId() + "].");
                return ApiTokenCheck.blocked(owner.get(), block.get().timestampEnd());
            }
        }
        return service.verify(presentedToken).map(ApiTokenCheck::valid).orElseGet(ApiTokenCheck::invalid);
    }

    public static List<ApiTokenInfo> list(String realmId, String idUser) {
        return AppContext.get().getApiTokenService().list(realmId, idUser);
    }

    /**
     * Issues a token for the account this session holds — <b>one rescue key</b>.
     * <p>
     * This is the call a screen makes. A token is a durable credential: it outlives the session that
     * minted it, it carries the account's roles, and nothing about it expires with the browser. A
     * session left open must not be able to walk away with one, which is exactly what it could do
     * while {@link #issue(String, String, String, Set, Duration)} — no session, no key — was what
     * the screen called.
     *
     * @throws IdentityProofRefusedException the rescue key is wrong or already used
     * @throws IllegalArgumentException      the session is not logged into this realm, or a role was
     *                                       asked for that the account does not hold
     */
    public static ApiTokenIssued issue(String realmId, String label, Set<Role> roles, Duration lifetime,
                                       String rescueKey, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Émission de jeton");
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Émission de jeton");
        return issue(realmId, idUser, label, roles, lifetime);
    }

    /** VaadinSession overload of {@link #issue(String, String, Set, Duration, String, HttpSession)}. */
    public static ApiTokenIssued issue(String realmId, String label, Set<Role> roles, Duration lifetime,
                                       String rescueKey, VaadinSession session) {
        return issue(realmId, label, roles, lifetime, rescueKey, VaadinSessionBridge.toHttpSession(session));
    }

    public static boolean revoke(String realmId, String idUser, String publicId) {
        return AppContext.get().getApiTokenService().revoke(realmId, idUser, publicId);
    }

    /**
     * Revokes one token of the account this session holds — <b>one rescue key</b>.
     * <p>
     * Taking an access away is a decision too: the integrations somebody runs on their own tokens
     * stop working, and they stop without warning. It is not the dangerous direction, which is why
     * it asks for the same thing as the rest rather than for more.
     */
    public static boolean revoke(String realmId, String publicId, String rescueKey, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Révocation de jeton");
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Révocation de jeton");
        return revoke(realmId, idUser, publicId);
    }

    /** VaadinSession overload of {@link #revoke(String, String, String, HttpSession)}. */
    public static boolean revoke(String realmId, String publicId, String rescueKey, VaadinSession session) {
        return revoke(realmId, publicId, rescueKey, VaadinSessionBridge.toHttpSession(session));
    }

    /** Revokes every token of the account this session holds — <b>one rescue key</b>, once. */
    public static int revokeAll(String realmId, String rescueKey, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Révocation de tous les jetons");
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Révocation de tous les jetons");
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
