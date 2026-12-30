package com.projectt48.T10.db;

import com.projectt48.T10.internal.SecretState;
import com.projectt48.T10.exceptions.SecretUnavailableException;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.records.AccountBlob;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.internal.UserCredentials;
import com.projectt48.T10.records.UserSearchResult;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;
import com.projectt48.globalEncryptCore.model.hashOutput;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.globalModel.api.GlobalModel;
import com.projectt48.globalModel.enums.ExportFormat;
import com.projectt48.globalModel.models.ParameterExport;
import com.projectt48.globalModel.models.ParameterImport;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.*;

public class UserDataBase {

    // Sentinel passed as idUser when the email itself is unknown (see UserService#authenticate), so
    // exactly one PBKDF2 pass (real or dummy) always runs regardless of which lookup failed
    public static final String UNKNOWN_EMAIL_SENTINEL_ID_USER = "T10-unknown-email-sentinel";

    private final DbManager dbManager;
    // The vault: the hashes and encryption keys this table's rows name by opaque id
    private final DbManager vault;

    public UserDataBase(DbManager dbManager, DbManager vault) {
        this.dbManager = dbManager;
        this.vault = vault;
    }

    public Optional<String> findIdUserByEmail(String email) {
        String sql = "SELECT idUser FROM confUser WHERE email = ?";
        return querySingle(dbManager, sql, rs -> rs.getString("idUser"), normalizeEmail(email));
    }

    public void createGlobalUser(String idUser, String email) {
        String sql = "INSERT INTO confUser (idUser, email) VALUES (?, ?)";
        executeUpdate(dbManager, sql, "Error creating the global identity: " + idUser,
                idUser, normalizeEmail(email));
    }

    /** Gives idUser's global identity another address — free, as the unique constraint makes sure. */
    public void updateGlobalEmail(String idUser, String email) {
        String sql = "UPDATE confUser SET email = ? WHERE idUser = ?";
        executeUpdate(dbManager, sql, "Error changing the address of the global identity: " + idUser,
                normalizeEmail(email), idUser);
    }

    /** Deletes idUser's global identity. */
    public void deleteGlobalUser(String idUser) {
        String sql = "DELETE FROM confUser WHERE idUser = ?";
        executeUpdate(dbManager, sql, "Error deleting the global identity for idUser: " + idUser, idUser);
    }

    /**
     * Email is the unique global identity (see class-level callers): normalized so
     * "Jane@Example.com" and "jane@example.com" resolve to the same account instead of the
     * case-sensitive uk_user_email constraint silently allowing two.
     */
    private static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    // ==== confUserRealm methods ====

    public boolean isTableEmpty(String realmId) {
        String sql = "SELECT COUNT(*) AS count FROM confUserRealm WHERE realmId = ?";
        return querySingle(dbManager, sql, rs -> rs.getInt("count") == 0, realmId).orElse(true);
    }

    /**
     * Verifies the password for an idUser already resolved (via username or email) on a realm. The
     * credentials carry no second factor (null): whether a code is asked is isUseOtp's, which reads
     * a lost one as asked. The password is checked once the row is read, its connection given back.
     */
    public Optional<UserCredentials> findByIdUserRealmAndPassword(String realmId, String idUser, String rawPassword) {
        String sql = "SELECT username, password FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        Optional<String[]> row = querySingle(dbManager, sql,
                rs -> new String[] {rs.getString("username"), rs.getString("password")}, realmId, idUser);
        if (row.isEmpty()) {
            // Exactly one hash pass always runs: this one when no row was found
            PasswordHasher.verifyDummy(rawPassword);
            return Optional.empty();
        }
        if (!PasswordHasher.verify(vault, rawPassword, row.get()[1])) {
            return Optional.empty();
        }
        return Optional.of(new UserCredentials(idUser, row.get()[0], rawPassword, null));
    }

    /**
     * The second factor's secret — empty when there is none, and when the vault lost it.
     *
     * @throws SecretUnavailableException when the vault cannot open it for now: no code may be judged
     */
    public Optional<String> findTwoFactorByIdUser(String realmId, String idUser) {
        return readTwoFactor(realmId, idUser)
                .filter(read -> {
                    if (read.state() == SecretState.UNAVAILABLE) {
                        throw GlobalEncryptCipher.unavailable("The second factor of this account");
                    }
                    return read.state() == SecretState.PRESENT;
                })
                .map(GlobalEncryptCipher.Read::value);
    }

    private Optional<GlobalEncryptCipher.Read> readTwoFactor(String realmId, String idUser) {
        String sql = "SELECT twoFactorSecret FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        return querySingle(dbManager, sql, rs -> rs.getString("twoFactorSecret"), realmId, idUser)
                .map(secret -> GlobalEncryptCipher.read(vault, secret));
    }
    public List<String> findAllRealmByIdUser(String idUser) {
        String sql = "SELECT realmId FROM confUserRealm WHERE  idUser = ?";
        return queryList(dbManager, sql, rs -> rs.getString("realmId"),idUser);
    }

    /**
     * Whether a code is asked of idUser here. A second factor the vault lost still is — no code
     * then matches, and the way out is the one for a lost authenticator (a rescue key): a loss never
     * switches the protection off.
     */
    public boolean isUseOtp(String realmId, String idUser) {
        return readTwoFactor(realmId, idUser)
                .map(read -> read.state() == SecretState.LOST || read.state() == SecretState.UNAVAILABLE
                        || (read.value() != null && !read.value().isBlank()))
                .orElse(false);
    }

    /**
     * Whether idUser (resolved via email) already has a link to this realm — prevents double
     * registration on the same realm with the same email.
     */
    public boolean isRegisteredOnRealm(String realmId, String idUser) {
        String sql = "SELECT COUNT(*) AS count FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        return querySingle(dbManager, sql, rs -> rs.getInt("count") > 0, realmId, idUser).orElse(false);
    }

    public Optional<String> findEmailByIdUser(String idUser) {
        String sql = "SELECT email FROM confUser WHERE idUser = ?";
        return querySingle(dbManager, sql, rs -> rs.getString("email"), idUser);
    }

    /** Who goes by exactly this name on this realm, or null. */
    public UserId findIdUserByUsername(String realmId, String username) {
        String sql = "SELECT idUser FROM confUserRealm WHERE realmId = ? AND username = ?";
        return querySingle(dbManager, sql, rs -> new UserId(rs.getString("idUser")), realmId, username)
                .orElse(null);
    }

    /** Who goes by this name on this realm, whatever its capitals — several, for accounts made before 0.0.192. */
    public List<String> findIdUsersByUsername(String realmId, String username) {
        return queryList(dbManager, "SELECT idUser FROM confUserRealm WHERE realmId = ? AND LOWER(username) = LOWER(?)",
                rs -> rs.getString("idUser"), realmId, username);
    }

    /** The names of this realm borne by several accounts but for their capitals, in small letters. */
    public List<String> findNamesAlike(String realmId) {
        return queryList(dbManager, "SELECT LOWER(username) AS name FROM confUserRealm WHERE realmId = ?"
                + " GROUP BY LOWER(username) HAVING COUNT(*) > 1", rs -> rs.getString("name"), realmId);
    }

    public Optional<String> findUsernameByIdUser(String realmId, String idUser) {
        String sql = "SELECT username FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        return querySingle(dbManager, sql, rs -> rs.getString("username"), realmId, idUser);
    }

    /** Falls back to PasswordHasher's default if the password's idHash isn't found in the vault. */
    public enumLevel findLevelByIdUser(String realmId, String idUser) {
        return findPasswordHashOutput(realmId, idUser).map(hashOutput::level).orElse(PasswordHasher.DEFAULT_LEVEL);
    }

    /** Resolved via the hash vault, same as findLevelByIdUser. */
    public enumTypeHash findTypeHashByIdUser(String realmId, String idUser) {
        return findPasswordHashOutput(realmId, idUser).map(hashOutput::typeHash).orElse(PasswordHasher.DEFAULT_TYPE_HASH);
    }

    private Optional<hashOutput> findPasswordHashOutput(String realmId, String idUser) {
        return findPasswordIdHash(realmId, idUser)
                .flatMap(idHash -> new HashVaultDataBase(vault).load(idHash));
    }

    private Optional<String> findPasswordIdHash(String realmId, String idUser) {
        String sql = "SELECT password FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        return querySingle(dbManager, sql, rs -> rs.getString("password"), realmId, idUser);
    }

    /**
     * What the vault keeps of an account: its password's hash, and its second factor encrypted.
     *
     * @param secretLevel level the secret was encrypted with, {@code null} when there is none
     */
    public record Prepared(String passwordIdHash, @Nullable String encryptedSecret, @Nullable String secretLevel,
                           @Nullable String secretAlgo) {
    }

    /** Puts a password and a second factor in the vault, for {@link #linkUserToRealmPrepared}. */
    public Prepared prepare(String password, enumLevel passwordLevel, enumTypeHash passwordTypeHash,
                            @Nullable String twoFactorSecret, enumLevel secretLevel, enumAlgoSymmetric secretAlgo) {
        String passwordIdHash = PasswordHasher.hash(vault, password, passwordLevel, passwordTypeHash);
        String encryptedSecret = GlobalEncryptCipher.encrypt(vault, twoFactorSecret, secretLevel, secretAlgo);
        return encryptedSecret == null ? new Prepared(passwordIdHash, null, null, null)
                : new Prepared(passwordIdHash, encryptedSecret, secretLevel.name(), secretAlgo.name());
    }

    /**
     * Registers a new realm link for an idUser (freshly created, or an existing identity the caller
     * was entitled to link — see UserService#registerNewAccount and #createAccountFromRequest).
     */
    public void linkUserToRealm(String realmId, UserCredentials user,
                                 enumLevel passwordLevel, enumTypeHash passwordTypeHash,
                                 enumLevel secretLevel, enumAlgoSymmetric secretAlgo) {
        linkUserToRealmPrepared(realmId, user.idUser(), user.username(),
                prepare(user.password(), passwordLevel, passwordTypeHash, user.twoFactorSecret(), secretLevel, secretAlgo));
    }

    /**
     * The same, from what was hashed and encrypted earlier — before the transaction this is part of, or when
     * an account request was filed (see AccountVerifiedService/PendingAccount).
     */
    public void linkUserToRealmPrepared(String realmId, String idUser, String username, Prepared secrets) {
        String sql = "INSERT INTO confUserRealm (realmId, idUser, username, password, twoFactorSecret, twoFactorSecretLevel, twoFactorSecretAlgo, blobAccount) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        executeUpdate(dbManager, sql, "Error saving the realm link for idUser: " + idUser,
                realmId, idUser, username, secrets.passwordIdHash(), secrets.encryptedSecret(),
                secrets.encryptedSecret() != null ? secrets.secretLevel() : null,
                secrets.encryptedSecret() != null ? secrets.secretAlgo() : null, seal(newAccountBlob()));
    }

    /** password is stored as an idHash — see PasswordHasher/HashVaultDataBase. */
    public void updatePasswordUser(String realmId, String idUser, String password, enumLevel level, enumTypeHash typeHash) {
        Optional<String> previousIdHash = findPasswordIdHash(realmId, idUser);
        String newIdHash = PasswordHasher.hash(vault, password, level, typeHash);
        String sql = "UPDATE confUserRealm SET password = ?, blobAccount = ? WHERE realmId = ? AND idUser = ?";
        java.util.concurrent.locks.ReentrantLock lock = blobLock(realmId, idUser);
        lock.lock();
        int updated;
        try {
            updated = executeUpdate(dbManager, sql, "Error updating the password", newIdHash,
                    seal(findAccountBlob(realmId, idUser).withPasswordChangedAt(System.currentTimeMillis())), realmId, idUser);
        } finally {
            lock.unlock();
        }

        HashVaultDataBase hashVault = new HashVaultDataBase(vault);
        if (updated == 0) {
            // No such link: the hash just stored belongs to nothing.
            hashVault.delete(newIdHash);
        } else {
            previousIdHash.ifPresent(hashVault::delete);
        }
    }

    /**
     * What is remembered about this account beyond its columns — empty when nothing yet, and when
     * its document no longer reads (the master key changed).
     */
    public AccountBlob findAccountBlob(String realmId, String idUser) {
        String sql = "SELECT blobAccount FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        return querySingle(dbManager, sql, rs -> rs.getString("blobAccount"), realmId, idUser)
                .map(sealed -> readBlob(realmId, idUser, sealed))
                .orElse(AccountBlob.EMPTY);
    }

    /** Replaces what is remembered about this account. */
    public void storeAccountBlob(String realmId, String idUser, AccountBlob blob) {
        String sql = "UPDATE confUserRealm SET blobAccount = ? WHERE realmId = ? AND idUser = ?";
        executeUpdate(dbManager, sql, "Error saving the account document", seal(blob), realmId, idUser);
    }

    /** One change at a time to the documents, or two of them at once would lose one. */
    private static final java.util.concurrent.locks.ReentrantLock[] BLOB_LOCKS =
            java.util.stream.Stream.generate(java.util.concurrent.locks.ReentrantLock::new).limit(64)
                    .toArray(java.util.concurrent.locks.ReentrantLock[]::new);

    private static java.util.concurrent.locks.ReentrantLock blobLock(String realmId, String idUser) {
        return BLOB_LOCKS[Math.floorMod((realmId + ":" + idUser).hashCode(), BLOB_LOCKS.length)];
    }

    /** Changes what is remembered about this account, from what it is now. */
    public void updateAccountBlob(String realmId, String idUser, java.util.function.UnaryOperator<AccountBlob> change) {
        java.util.concurrent.locks.ReentrantLock lock = blobLock(realmId, idUser);
        lock.lock();
        try {
            storeAccountBlob(realmId, idUser, change.apply(findAccountBlob(realmId, idUser)));
        } finally {
            lock.unlock();
        }
    }

    private static AccountBlob readBlob(String realmId, String idUser, String sealed) {
        try {
            AccountBlob blob = GlobalModel.importData(
                    ParameterImport.builder(SecretCipher.unseal(sealed), AccountBlob.class).build());
            return blob == null ? AccountBlob.EMPTY : blob;
        } catch (RuntimeException unreadable) {
            LogAPI.warnFor("T10", "UserDataBase", "[T10] Document of the account " + idUser + " unreadable on " + realmId
                    + " (" + unreadable.getMessage() + "): kept as empty.");
            return AccountBlob.EMPTY;
        }
    }

    /** What is remembered of an account being created: its password and its second factor are of now. */
    private static AccountBlob newAccountBlob() {
        long now = System.currentTimeMillis();
        return AccountBlob.EMPTY.withPasswordChangedAt(now).withSecondFactorSetAt(now);
    }

    private static String seal(AccountBlob blob) {
        return SecretCipher.seal(GlobalModel.exportModel(ParameterExport.builder(blob)
                .format(ExportFormat.JSON)
                .includeXmlDeclaration(true)
                .build()));
    }

    public void updateUsername(String realmId, String idUser, String username) {
        String sql = "UPDATE confUserRealm SET username = ? WHERE realmId = ? AND idUser = ?";
        executeUpdate(dbManager, sql, "Error updating the user name", username, realmId, idUser);
    }

    /**
     * level/algo (see GlobalEncryptCipher) are stored alongside the ciphertext for SQL-queryable
     * auditing.
     */
    public void updateTwoFactorSecret(String realmId, String idUser, String secret, enumLevel level, enumAlgoSymmetric algo) {
        String selectSecretSql = "SELECT twoFactorSecret FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        Optional<String> previousSecret = querySingle(dbManager, selectSecretSql, rs -> rs.getString("twoFactorSecret"), realmId, idUser);

        String sql = "UPDATE confUserRealm SET twoFactorSecret = ?, twoFactorSecretLevel = ?, twoFactorSecretAlgo = ? WHERE realmId = ? AND idUser = ?";
        String encryptedSecret = GlobalEncryptCipher.encrypt(vault, secret, level, algo);
        executeUpdate(dbManager, sql, "Error updating the 2FA secret",
                encryptedSecret, encryptedSecret != null ? level.name() : null, encryptedSecret != null ? algo.name() : null,
                realmId, idUser);
        updateAccountBlob(realmId, idUser, blob -> blob.withSecondFactorSetAt(System.currentTimeMillis()));

        previousSecret.ifPresent(rawSecret -> GlobalEncryptCipher.deleteVaultEntry(vault, rawSecret));
    }

    private record LinkSecrets(@Nullable String twoFactorSecret, @Nullable String passwordIdHash) {
    }

    /**
     * Deletes idUser's link to this realm (username/password/2FA) — NOT the global confUser
     * identity (idUser may still be linked to other realms; a caller wanting the identity gone too
     * must check findAllRealmByIdUser() is empty first and delete it separately).
     */
    public void deleteRealmLink(String realmId, String idUser) {
        String selectSql = "SELECT twoFactorSecret, password FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        Optional<LinkSecrets> secrets = querySingle(dbManager, selectSql,
                rs -> new LinkSecrets(rs.getString("twoFactorSecret"), rs.getString("password")), realmId, idUser);

        // The row first, then what it named in the vault: a failure between the two leaves orphans
        // there, which VaultOrphanSweep removes
        String deleteSql = "DELETE FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        executeUpdate(dbManager, deleteSql, "Error deleting the realm link for idUser: " + idUser,
                realmId, idUser);

        secrets.map(LinkSecrets::twoFactorSecret)
                .ifPresent(rawSecret -> GlobalEncryptCipher.deleteVaultEntry(vault, rawSecret));
        secrets.map(LinkSecrets::passwordIdHash).ifPresent(new HashVaultDataBase(vault)::delete);
    }

    /**
     * Admin user-management search (see UserService#searchUsers, view/part/UserManagement) —
     * matches a partial email, idUser, or username.
     *
     * @param excludeIdUser optionally omitted from the results (e.g. the acting admin, so they
     * don't see/block/demote themselves from their own user list)
     */
    public List<UserSearchResult> searchUsers(@Nullable String excludeIdUser, String realmId, String query, int limit) {
        return searchUsers(excludeIdUser, realmId, query, false, limit);
    }

    /** The same, {@code blockedOnly} keeping those blocked now, on this realm or on all of them. */
    public List<UserSearchResult> searchUsers(@Nullable String excludeIdUser, String realmId, String query,
                                              boolean blockedOnly, int limit) {
        StringBuilder sql = new StringBuilder(
                "SELECT cu.idUser, cu.email, cur.username FROM confUser cu "
                        + "JOIN confUserRealm cur ON cur.idUser = cu.idUser AND cur.realmId = ? "
                        + "WHERE (LOWER(cu.email) LIKE ? ESCAPE '!' OR LOWER(cu.idUser) LIKE ? ESCAPE '!'"
                        + " OR LOWER(cur.username) LIKE ? ESCAPE '!') ");
        // What was typed, as it reads: % and _ are characters like others there.
        String pattern = "%" + (query == null ? "" : query.trim().toLowerCase(Locale.ROOT)
                .replace("!", "!!").replace("%", "!%").replace("_", "!_")) + "%";
        List<Object> params = new ArrayList<>(List.of(realmId, pattern, pattern, pattern));

        if (excludeIdUser != null && !excludeIdUser.isBlank()) {
            sql.append("AND cu.idUser <> ? ");
            params.add(excludeIdUser);
        }
        if (blockedOnly) {
            sql.append("AND EXISTS (SELECT 1 FROM userBlock b WHERE b.idUser = cu.idUser"
                    + " AND (b.idRealm IS NULL OR b.idRealm = ?) AND (b.timestampEnd = -1 OR b.timestampEnd > ?)) ");
            params.add(realmId);
            params.add(System.currentTimeMillis());
        }
        sql.append("ORDER BY cu.email LIMIT ?");
        params.add(limit);

        return queryList(dbManager, sql.toString(),
                rs -> new UserSearchResult(rs.getString("idUser"), rs.getString("email"), rs.getString("username")),
                params.toArray());
    }

    /** Those of this realm a code is asked of — a second factor the vault lost included. */
    public List<String> findIdUsersWithSecondFactor(String realmId) {
        String sql = "SELECT idUser FROM confUserRealm WHERE realmId = ? AND twoFactorSecret IS NOT NULL"
                + " AND twoFactorSecret <> ''";
        return queryList(dbManager, sql, rs -> rs.getString("idUser"), realmId);
    }

    /** Every identity holding an account on this realm. */
    public List<String> findIdUsersOfRealm(String realmId) {
        String sql = "SELECT idUser FROM confUserRealm WHERE realmId = ?";
        return queryList(dbManager, sql, rs -> rs.getString("idUser"), realmId);
    }

    /** Total user count for this realm — for the admin dashboard. */
    public int countUsers(String realmId) {
        String sql = "SELECT COUNT(*) AS count FROM confUserRealm WHERE realmId = ?";
        return querySingle(dbManager, sql, rs -> rs.getInt("count"), realmId).orElse(0);
    }
}
