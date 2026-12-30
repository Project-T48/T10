package com.projectt48.T10.service;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.ApiTokenDataBase;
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
    // The vault, where the hash of each token secret lives
    private final DbManager vault;
    private final RoleService roleService;

    public ApiTokenService(DbManager dbManager, DbManager vault, RoleService roleService) {
        this.vault = vault;
        this.roleService = roleService;
        this.repository = new ApiTokenDataBase(dbManager, vault);
    }

    /**
     * Creates a token for this account on this realm.
     *
     * @param permissions the subset of the owner's permissions the token may use — null for every
     * permission the account holds there now
     * @param expiresAt epoch millis, or -1 for a token with no term
     * @throws IllegalArgumentException if permissions names one the account does not hold on this realm
     */
    public ApiTokenIssued issue(String realmId, String idUser, String label, Set<String> permissions, long expiresAt) {
        if (idUser == null || idUser.isBlank()) {
            throw new IllegalArgumentException("[T10] An API token requires an idUser.");
        }
        Set<String> granted = requireHeld(realmId, idUser, permissions);

        String publicId = globalEncrypt.generateToken(PUBLIC_ID_SHAPE);
        String secret = globalEncrypt.generateToken(SECRET_SHAPE);
        String secretHash = PasswordHasher.hashToken(vault, secret);

        ApiTokenInfo info = new ApiTokenInfo(publicId, idUser, realmId, label, granted,
                System.currentTimeMillis(), -1, expiresAt, -1);
        repository.insert(info, secretHash);

        LogAPI.infoFor("T10", "ApiTokenService", "[T10] API token issued for idUser [" + idUser + "] on realm ["
                + realmId + "] — publicId [" + publicId + "], permissions " + granted
                + (expiresAt == -1 ? ", no expiry." : "."));

        return new ApiTokenIssued(TOKEN_PREFIX + publicId + PART_SEPARATOR + secret, info);
    }

    /**
     * The permissions a token of this account would carry — all it holds when none is named.
     *
     * @throws IllegalArgumentException if permissions names one the account does not hold on this realm
     */
    public Set<String> requireHeld(String realmId, String idUser, Set<String> permissions) {
        Set<String> held = roleService.getPermissions(realmId, idUser);
        Set<String> granted = new LinkedHashSet<>((permissions == null) ? held : permissions);
        Set<String> notHeld = new LinkedHashSet<>(granted);
        notHeld.removeAll(held);
        if (!notHeld.isEmpty()) {
            // Refused, not quietly narrowed: an account must not be able to declare a right it does
            // not have, even one that would have been dropped from the token.
            LogAPI.warnFor("T10", "ApiTokenService", "[T10] Token issuance refused for idUser [" + idUser
                    + "] on realm [" + realmId + "]: permissions requested but not held: " + notHeld + ".");
            throw new IllegalArgumentException("[T10] API token refused: the account does not hold the permissions "
                    + notHeld + " on realm " + realmId + ".");
        }
        return granted;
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

        // The token and its secret's hash, read together once.
        Optional<ApiTokenDataBase.Stored> stored = repository.findWithSecretHash(publicId);
        if (stored.isEmpty()) {
            // As much work as for a wrong secret: the time taken does not say which tokens exist.
            PasswordHasher.verifyDummyToken(vault, secret);
            return Optional.empty();
        }
        if (!PasswordHasher.verify(vault, secret, stored.get().secretHash())) {
            return Optional.empty();
        }

        ApiTokenInfo info = stored.get().info();
        if (!info.isUsableAt(System.currentTimeMillis())) {
            return Optional.empty();
        }
        repository.touchLastUsed(publicId, System.currentTimeMillis());

        Set<String> effective = new LinkedHashSet<>(info.permissions());
        // What the account actually holds today, narrowed to what the token asked for.
        effective.retainAll(roleService.getPermissions(info.realmId(), info.idUser()));
        return Optional.of(new ApiTokenInfo(info.publicId(), info.idUser(), info.realmId(), info.label(),
                effective, info.createdAt(), info.lastUsedAt(), info.expiresAt(), info.revokedAt()));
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
        LogAPI.infoFor("T10", "ApiTokenService", "[T10] API token revoked — publicId [" + publicId
                + "], idUser [" + idUser + "], realm [" + realmId + "].");
        return true;
    }

    /** Revokes every live token of this account on this realm, returning how many were cut. */
    public int revokeAll(String realmId, String idUser) {
        int revoked = repository.revokeAllForUser(idUser, realmId, System.currentTimeMillis());
        if (revoked > 0) {
            LogAPI.warnFor("T10", "ApiTokenService", "[T10] " + revoked + " API token(s) revoked at once for idUser ["
                    + idUser + "] on realm [" + realmId + "].");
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
