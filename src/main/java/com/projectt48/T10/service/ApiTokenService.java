package com.projectt48.T10.service;

import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.ApiTokenDataBase;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.records.ApiTokenInfo;
import com.projectt48.T10.records.ApiTokenIssued;
import com.projectt48.globalEncryptCore.enumClass.enumAlphabetToken;
import com.projectt48.globalEncryptCore.model.parameterToken;
import com.projectt48.globalEncryptVector.api.globalEncrypt;
import com.projectt48.logFacility.LogAPI;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Issues, verifies and revokes opaque API tokens. */
public class ApiTokenService {

    /** Marks the string as a T10 credential wherever it surfaces. */
    public static final String TOKEN_PREFIX = "t10_";

    private static final char PART_SEPARATOR = '_';

    /**
     * 16 READABLE characters (~93 bits) is plenty for a row identifier: publicId is not a secret,
     * it only has to be unguessable enough that nobody can enumerate tokens by asking for them.
     */
    private static final parameterToken PUBLIC_ID_SHAPE =
            new parameterToken(16, enumAlphabetToken.READABLE);

    /**
     * 32 ALPHANUMERIC characters, ~190 bits — comfortably past
     * {@link parameterToken#BEARER_SECRET_MIN_BITS}, which is the threshold below which a value
     * should not serve as a durable bearer secret.
     */
    private static final parameterToken SECRET_SHAPE =
            new parameterToken(32, enumAlphabetToken.ALPHANUMERIC);

    /** Offered by the creation screen, not enforced here: a token may be issued with no term. */
    public static final long DEFAULT_LIFETIME_DAYS = 90;

    private final ApiTokenDataBase repository;
    // The coffre, where the hash of each token secret lives
    private final AccountDbManager vault;
    private final RoleService roleService;

    public ApiTokenService(AccountDbManager dbManager, AccountDbManager vault, RoleService roleService) {
        this.vault = vault;
        this.roleService = roleService;
        this.repository = new ApiTokenDataBase(dbManager, vault);
    }

    /**
     * Creates a token for this account on this realm.
     *
     * @param roles the subset of the owner's roles the token may use.
     * @param expiresAt epoch millis, or -1 for a token with no term
     * @throws IllegalArgumentException if roles names a role the account does not hold on this
     * realm, itself or through a role that includes it (Role#satisfies)
     */
    public ApiTokenIssued issue(String realmId, String idUser, String label, Set<Role> roles, long expiresAt) {
        if (idUser == null || idUser.isBlank()) {
            throw new IllegalArgumentException("[T10] Un jeton d'API exige un idUser.");
        }
        Set<Role> held = roleService.getRoles(realmId, idUser);
        // Null is written down as the roles held at this moment.
        Set<Role> granted = new LinkedHashSet<>((roles == null) ? held : roles);
        // GUEST is the absence of a role (RoleService#hasRole), nothing a token carries.
        granted.remove(Role.GUEST);
        Set<Role> notHeld = new LinkedHashSet<>(granted);
        notHeld.removeIf(role -> Role.anySatisfies(held, role));
        if (!notHeld.isEmpty()) {
            // Refused, no longer quietly narrowed: an account must not be able to declare a right
            // it does not have, even one that would have been dropped from the token.
            LogAPI.warn("ApiTokenService", "[T10] Émission de jeton refusée pour l'idUser [" + idUser
                    + "] sur le realm [" + realmId + "] : rôles demandés sans être détenus " + notHeld + ".");
            throw new IllegalArgumentException("[T10] Jeton d'API refusé : le compte ne détient pas les rôles "
                    + notHeld + " sur le realm " + realmId + ".");
        }

        String publicId = globalEncrypt.generateToken(PUBLIC_ID_SHAPE);
        String secret = globalEncrypt.generateToken(SECRET_SHAPE);
        String secretHash = PasswordHasher.hash(vault, secret,
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        ApiTokenInfo info = new ApiTokenInfo(publicId, idUser, realmId, label, granted,
                System.currentTimeMillis(), -1, expiresAt, -1);
        repository.insert(info, secretHash);

        LogAPI.info("ApiTokenService", "[T10] Jeton d'API émis pour l'idUser [" + idUser + "] sur le realm ["
                + realmId + "] — publicId [" + publicId + "], rôles " + granted
                + (expiresAt == -1 ? ", sans terme." : "."));

        return new ApiTokenIssued(TOKEN_PREFIX + publicId + PART_SEPARATOR + secret, info);
    }

    /**
     * Verifies a presented token and returns what it stands for, empty if it is not valid for any
     * reason — malformed, unknown, revoked, expired, or wrong secret.
     */
    public Optional<ApiTokenInfo> verify(String presentedToken) {
        String publicId = extractPublicId(presentedToken);
        String secret = extractSecret(presentedToken);
        if (publicId == null || secret == null) {
            return Optional.empty();
        }

        Optional<String> storedHash = repository.findSecretHash(publicId);
        if (storedHash.isEmpty()) {
            // Exactly one hash pass always runs, real or dummy
            PasswordHasher.verifyDummy(secret);
            return Optional.empty();
        }
        if (!PasswordHasher.verify(vault, secret, storedHash.get())) {
            return Optional.empty();
        }

        Optional<ApiTokenInfo> stored = repository.findByPublicId(publicId);
        if (stored.isEmpty() || !stored.get().isUsableAt(System.currentTimeMillis())) {
            return Optional.empty();
        }

        ApiTokenInfo info = stored.get();
        repository.touchLastUsed(publicId, System.currentTimeMillis());

        Set<Role> effective = intersectWithAccountRoles(info.realmId(), info.idUser(), info.roles());
        return Optional.of(new ApiTokenInfo(info.publicId(), info.idUser(), info.realmId(), info.label(),
                effective, info.createdAt(), info.lastUsedAt(), info.expiresAt(), info.revokedAt()));
    }

    /**
     * The token a presented value names, if that token is still usable — its secret NOT checked.
     */
    public Optional<ApiTokenInfo> findUsable(String presentedToken) {
        String publicId = extractPublicId(presentedToken);
        if (publicId == null || extractSecret(presentedToken) == null) {
            return Optional.empty();
        }
        return repository.findByPublicId(publicId)
                .filter(info -> info.isUsableAt(System.currentTimeMillis()));
    }

    /**
     * One hash pass on the presented secret, compared with nothing: what verify() would have spent,
     * for an answer given without it (Tokens#check) that must not come back faster.
     */
    public void spendVerificationTime(String presentedToken) {
        String secret = extractSecret(presentedToken);
        PasswordHasher.verifyDummy(secret != null ? secret : "");
    }

    public List<ApiTokenInfo> list(String realmId, String idUser) {
        return repository.listForUser(idUser, realmId);
    }

    /** Revokes one token. */
    public boolean revoke(String realmId, String idUser, String publicId) {
        Optional<ApiTokenInfo> stored = repository.findByPublicId(publicId);
        if (stored.isEmpty()
                || !stored.get().idUser().equals(idUser)
                || !stored.get().realmId().equals(realmId)) {
            return false;
        }
        repository.revoke(publicId, System.currentTimeMillis());
        LogAPI.info("ApiTokenService", "[T10] Jeton d'API révoqué — publicId [" + publicId
                + "], idUser [" + idUser + "], realm [" + realmId + "].");
        return true;
    }

    /** Revokes every live token of this account on this realm, returning how many were cut. */
    public int revokeAll(String realmId, String idUser) {
        int revoked = repository.revokeAllForUser(idUser, realmId, System.currentTimeMillis());
        if (revoked > 0) {
            LogAPI.warn("ApiTokenService", "[T10] " + revoked + " jeton(s) d'API révoqué(s) d'un coup pour l'idUser ["
                    + idUser + "] sur le realm [" + realmId + "].");
        }
        return revoked;
    }

    /** Erases this account's tokens on one realm. */
    public void deleteAllForUser(String idUser, String realmId) {
        repository.deleteAllForUser(idUser, realmId);
    }

    public void deleteAllForUser(String idUser) {
        repository.deleteAllForUser(idUser);
    }

    /** What the account actually holds today, narrowed to what the token asked for. */
    private Set<Role> intersectWithAccountRoles(String realmId, String idUser, Set<Role> requested) {
        if (requested == null || requested.isEmpty()) {
            return new LinkedHashSet<>();
        }
        Set<Role> held = roleService.getRoles(realmId, idUser);
        Set<Role> effective = new LinkedHashSet<>(requested);
        effective.removeIf(role -> !Role.anySatisfies(held, role));
        return effective;
    }

    /** The publicId inside a presented token, or null if the string is not shaped like one. */
    private static String extractPublicId(String presentedToken) {
        String body = body(presentedToken);
        if (body == null) {
            return null;
        }
        int separator = body.indexOf(PART_SEPARATOR);
        return separator <= 0 ? null : body.substring(0, separator);
    }

    private static String extractSecret(String presentedToken) {
        String body = body(presentedToken);
        if (body == null) {
            return null;
        }
        int separator = body.indexOf(PART_SEPARATOR);
        if (separator < 0 || separator == body.length() - 1) {
            return null;
        }
        return body.substring(separator + 1);
    }

    private static String body(String presentedToken) {
        if (presentedToken == null) {
            return null;
        }
        String trimmed = presentedToken.trim();
        return trimmed.startsWith(TOKEN_PREFIX) ? trimmed.substring(TOKEN_PREFIX.length()) : null;
    }
}
