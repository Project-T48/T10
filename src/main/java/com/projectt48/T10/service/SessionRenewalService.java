package com.projectt48.T10.service;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.HashVaultDataBase;
import com.projectt48.T10.db.RealmSettingDataBase;
import com.projectt48.T10.db.SessionRenewalDataBase;
import com.projectt48.T10.db.SessionRenewalDataBase.Row;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.records.RenewalLifetime;
import com.projectt48.globalEncryptCore.enumClass.enumAlphabetToken;
import com.projectt48.globalEncryptCore.model.parameterToken;
import com.projectt48.globalEncryptVector.api.globalEncrypt;
import jakarta.annotation.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * The renewal lineages of REST sessions: a token that opens a new session for the account of a login
 * of origin — never a password — spent at each use, with how long each realm lets them last.
 */
public class SessionRenewalService {

    /** What every renewal token starts with — never a session token's "t10s_", an API token's "t10_". */
    public static final String TOKEN_PREFIX = "t10r_";
    /** Session attribute: the publicId of the lineage the session holds. */
    public static final String SESSION_ATTRIBUTE = "T10_RENEWAL_LINEAGE";

    private static final char PART_SEPARATOR = '_';
    private static final String SETTING = "restRenewal";
    /** The same shapes as an API token's (ApiTokenService): a row identifier, then a durable secret. */
    private static final parameterToken PUBLIC_ID_SHAPE = new parameterToken(16, enumAlphabetToken.READABLE);
    private static final parameterToken SECRET_SHAPE = new parameterToken(32, enumAlphabetToken.ALPHANUMERIC);

    /** What a presented token turns out to be. */
    public enum Verdict {
        /** The lineage's current secret: it may be spent. */
        CURRENT,
        /** The secret it replaced: a copy is going round — the lineage must go. */
        REUSED,
        /** Nothing this installation gave, or a lineage gone. */
        UNKNOWN
    }

    /** A presented token, checked. */
    public record Check(Verdict verdict, @Nullable Row row) {
    }

    /** A token given: the raw token, once, and its lineage. */
    public record Issued(String token, String publicId, long renewableUntil) {
    }

    private final SessionRenewalDataBase repository;
    private final RealmSettingDataBase settings;
    private final DbManager vault;
    private final Map<String, RenewalLifetime> lifetimes = new ConcurrentHashMap<>();

    public SessionRenewalService(DbManager accounts, DbManager vault, DbManager configuration) {
        this.repository = new SessionRenewalDataBase(accounts, vault);
        this.settings = new RealmSettingDataBase(configuration);
        this.vault = vault;
    }

    // ===== Lifetime, per realm =====

    /** How long this realm lets lineages last: what its screen chose, or {@link RenewalLifetime#DEFAULT}. */
    public RenewalLifetime lifetime(String realmId) {
        return lifetimes.computeIfAbsent(realmId,
                realm -> settings.load(realm, SETTING, RenewalLifetime.class).orElse(RenewalLifetime.DEFAULT));
    }

    /** T10's screen: how long this realm lets lineages last, from now on — lineages already given included. */
    public void setLifetime(String realmId, RenewalLifetime lifetime) {
        settings.save(realmId, SETTING, lifetime);
        lifetimes.put(realmId, lifetime);
    }

    /** Forgets what this realm's screen chose (a configId applied): the default applies again. */
    public void forget(String realmId) {
        settings.remove(realmId, SETTING);
        lifetimes.remove(realmId);
    }

    /** The configuration database was replaced: what was read from it is read again. */
    public void forgetCache() {
        lifetimes.clear();
    }

    // ===== Lineages =====

    /**
     * Gives a token to the account of a session just opened: the next of {@code lineage}, or the first
     * of a new lineage dated from now when there is none.
     *
     * @param lineage the lineage the session holds (a renewal opened it), or null
     * @param client what the client says of itself, for Connexions
     * @return empty when the realm renews nothing, or {@code lineage} is gone meanwhile (revoked)
     */
    public Optional<Issued> issue(String realmId, String idUser, @Nullable String lineage, @Nullable String client) {
        RenewalLifetime lifetime = lifetime(realmId);
        if (!lifetime.enabled()) {
            return Optional.empty();
        }
        long now = System.currentTimeMillis();
        String secret = globalEncrypt.generateToken(SECRET_SHAPE);
        String secretHash = PasswordHasher.hash(vault, secret, PasswordHasher.DEFAULT_LEVEL,
                PasswordHasher.DEFAULT_TYPE_HASH);
        Row row;
        if (lineage == null) {
            row = new Row(globalEncrypt.generateToken(PUBLIC_ID_SHAPE), secretHash, null, idUser, realmId,
                    client, now, now, now);
            repository.insert(row);
        } else {
            Optional<Row> found = repository.find(lineage)
                    .filter(stored -> stored.idUser().equals(idUser) && stored.idRealm().equals(realmId));
            if (found.isEmpty() || !repository.renew(lineage, secretHash, now)) {
                // Gone meanwhile: the hash just made names nothing.
                new HashVaultDataBase(vault).delete(secretHash);
                return Optional.empty();
            }
            row = found.get();
        }
        String token = TOKEN_PREFIX + row.publicId() + PART_SEPARATOR + secret;
        return Optional.of(new Issued(token, row.publicId(), renewableUntil(row.originAt(), now, lifetime)));
    }

    /** What a presented token is — exactly one hash pass when nothing is found, as for an API token. */
    public Check check(@Nullable String presentedToken) {
        String publicId = part(presentedToken, true);
        String secret = part(presentedToken, false);
        if (publicId == null || secret == null) {
            return new Check(Verdict.UNKNOWN, null);
        }
        Optional<Row> row = repository.find(publicId);
        if (row.isEmpty()) {
            PasswordHasher.verifyDummy(secret);
            return new Check(Verdict.UNKNOWN, null);
        }
        Row found = row.get();
        if (found.secretHash() != null && PasswordHasher.verify(vault, secret, found.secretHash())) {
            return new Check(Verdict.CURRENT, found);
        }
        if (found.previousSecretHash() != null && PasswordHasher.verify(vault, secret, found.previousSecretHash())) {
            return new Check(Verdict.REUSED, found);
        }
        return new Check(Verdict.UNKNOWN, null);
    }

    /**
     * Spends the current secret of a lineage {@link #check} found: of two calls presenting the same
     * token, one alone spends it.
     */
    public boolean spend(Row row) {
        return row.secretHash() != null && repository.spend(row.publicId(), row.secretHash());
    }

    /** Whether this lineage may still renew on its realm at {@code now}. */
    public boolean isLive(Row row, long now) {
        RenewalLifetime lifetime = lifetime(row.idRealm());
        return lifetime.enabled() && now < renewableUntil(row.originAt(), row.lastUsedAt(), lifetime);
    }

    /** Until when this lineage may renew, on what its realm allows now. */
    public long renewableUntil(Row row) {
        return renewableUntil(row.originAt(), row.lastUsedAt(), lifetime(row.idRealm()));
    }

    private static long renewableUntil(long originAt, long lastUsedAt, RenewalLifetime lifetime) {
        return Math.min(originAt + TimeUnit.DAYS.toMillis(lifetime.days()),
                lastUsedAt + TimeUnit.HOURS.toMillis(lifetime.idleHours()));
    }

    /** Notes that the session this lineage holds served. */
    public void touch(String publicId, long now) {
        repository.touch(publicId, now);
    }

    public Optional<Row> find(String publicId) {
        return repository.find(publicId);
    }

    /** The lineages of this account on this realm that may still renew — the others deleted on the way. */
    public List<Row> live(String idUser, String realmId) {
        long now = System.currentTimeMillis();
        return repository.list(idUser, realmId).stream().filter(row -> {
            if (isLive(row, now)) {
                return true;
            }
            repository.delete(row.publicId());
            return false;
        }).toList();
    }

    /** Revokes one lineage: its tokens renew nothing any more. */
    public boolean revoke(String publicId) {
        return repository.delete(publicId);
    }

    /**
     * Revokes every lineage of this account on this realm but {@code keep}'s.
     *
     * @return how many went
     */
    public int revokeAll(String idUser, String realmId, @Nullable String keep) {
        return repository.deleteAll(idUser, realmId, keep);
    }

    /** For an erasure: this account's lineages on one realm. */
    public void deleteAll(String idUser, String realmId) {
        repository.deleteAll(idUser, realmId, null);
    }

    /** For an erasure: this account's lineages on every realm. */
    public void deleteAll(String idUser) {
        repository.deleteAll(idUser);
    }

    /** Whether this is shaped as a renewal token. */
    public static boolean isRenewalToken(@Nullable String token) {
        return token != null && token.trim().startsWith(TOKEN_PREFIX);
    }

    /** The publicId ({@code first}) or the secret of a presented token, or null if it is not shaped as one. */
    private static @Nullable String part(@Nullable String presentedToken, boolean first) {
        if (!isRenewalToken(presentedToken)) {
            return null;
        }
        String body = presentedToken.trim().substring(TOKEN_PREFIX.length());
        int separator = body.indexOf(PART_SEPARATOR);
        if (separator <= 0 || separator == body.length() - 1) {
            return null;
        }
        return first ? body.substring(0, separator) : body.substring(separator + 1);
    }
}
