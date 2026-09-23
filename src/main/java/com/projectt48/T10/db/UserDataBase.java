package com.projectt48.T10.db;

import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.T10.records.RecordUserConnect;
import com.projectt48.T10.records.UserSearchResult;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;
import com.projectt48.globalEncryptCore.model.hashOutput;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.projectt48.T10.db.JdbcSupport.*;

public class UserDataBase {

    // Sentinel passed as idUser when the email itself is unknown (see User#authenticate), so
    // exactly one PBKDF2 pass (real or dummy) always runs regardless of which lookup failed
    public static final String UNKNOWN_EMAIL_SENTINEL_ID_USER = "T10-unknown-email-sentinel";

    private final AccountDbManager dbManager;

    public UserDataBase(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    public Optional<String> findIdUserByEmail(String email) {
        String sql = "SELECT idUser FROM confUser WHERE email = ?";
        return querySingle(dbManager, sql, rs -> rs.getString("idUser"), normalizeEmail(email));
    }

    public void createGlobalUser(String idUser, String email) {
        String sql = "INSERT INTO confUser (idUser, email) VALUES (?, ?)";
        executeUpdate(dbManager, sql, "Erreur lors de la création de l'identité globale pour l'email : " + email,
                idUser, normalizeEmail(email));
    }

    /** Deletes idUser's global identity. */
    public void deleteGlobalUser(String idUser) {
        String sql = "DELETE FROM confUser WHERE idUser = ?";
        executeUpdate(dbManager, sql, "Erreur lors de la suppression de l'identité globale pour l'idUser : " + idUser, idUser);
    }

    /**
     * Email is the unique global identity (see class-level callers): normalized so
     * "Jane@Example.com" and "jane@example.com" resolve to the same account instead of the
     * case-sensitive uk_user_email constraint silently allowing two.
     */
    private static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase();
    }

    // ==== confUserRealm methods ====

    public boolean isTableEmpty(String realmId) {
        String sql = "SELECT COUNT(*) AS count FROM confUserRealm WHERE realmId = ?";
        return querySingle(dbManager, sql, rs -> rs.getInt("count") == 0, realmId).orElse(true);
    }

    /** Verifies the password for an idUser already resolved (via username or email) on a realm. */
    public Optional<RecordUserConnect> findByIdUserRealmAndPassword(String realmId, String idUser, String rawPassword) {
        String sql = "SELECT username, password, twoFactorSecret FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        AtomicBoolean rowFound = new AtomicBoolean(false);
        Optional<RecordUserConnect> result = querySingle(dbManager, sql, rs -> {
            rowFound.set(true);
            String storedIdHash = rs.getString("password");
            if (!PasswordHasher.verify(dbManager, rawPassword, storedIdHash)) {
                return null;
            }
            return new RecordUserConnect(
                    idUser,
                    rs.getString("username"),
                    rawPassword,
                    GlobalEncryptCipher.decrypt(dbManager, rs.getString("twoFactorSecret"))
            );
        }, realmId, idUser);

        // Exactly one hash pass always runs: real (inside the mapper) if a row was found
        if (!rowFound.get()) {
            PasswordHasher.verifyDummy(rawPassword);
        }

        return result;
    }

    public Optional<String> findTwoFactorByIdUser(String realmId, String idUser) {
        String sql = "SELECT twoFactorSecret FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        return querySingle(dbManager, sql, rs -> rs.getString("twoFactorSecret"), realmId, idUser)
                .map(secret -> GlobalEncryptCipher.decrypt(dbManager, secret));
    }
    public List<String> findAllRealmByIdUser(String idUser) {
        String sql = "SELECT realmId FROM confUserRealm WHERE  idUser = ?";
        return queryList(dbManager, sql, rs -> rs.getString("realmId"),idUser);
    }

    public boolean isUseOtp(String realmId, String idUser) {
        return findTwoFactorByIdUser(realmId, idUser)
                .map(secret -> !secret.isBlank())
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
    /** Finds idUser by realm-scoped username. */
    public RecordIdUser findIdUserByUsername(String realmId, String username) {
        String sql = "SELECT idUser FROM confUserRealm WHERE realmId = ? AND username = ?";
        return querySingle(dbManager, sql, rs -> new RecordIdUser(rs.getString("idUser")), realmId, username)
                .orElse(null);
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
                .flatMap(idHash -> new HashVaultDataBase(dbManager).load(idHash));
    }

    private Optional<String> findPasswordIdHash(String realmId, String idUser) {
        String sql = "SELECT password FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        return querySingle(dbManager, sql, rs -> rs.getString("password"), realmId, idUser);
    }

    public enumLevel findTwoFactorSecretLevelByIdUser(String realmId, String idUser) {
        String sql = "SELECT twoFactorSecretLevel FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        String data = querySingle(dbManager, sql, rs -> rs.getString("twoFactorSecretLevel"), realmId, idUser)
                .orElse(GlobalEncryptCipher.DEFAULT_LEVEL.name());
        return enumLevel.valueOf(data);
    }

    public enumAlgoSymmetric findTwoFactorSecretAlgoByIdUser(String realmId, String idUser) {
        String sql = "SELECT twoFactorSecretAlgo FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        String data = querySingle(dbManager, sql, rs -> rs.getString("twoFactorSecretAlgo"), realmId, idUser)
                .orElse(GlobalEncryptCipher.DEFAULT_ALGO.name());
        return enumAlgoSymmetric.valueOf(data);
    }
    /**
     * Registers a new realm link for an idUser (freshly created, or an existing identity the caller
     * was entitled to link — see Service.User#registerNewAccount and #createAccountFromRequest).
     */
    public void linkUserToRealm(String realmId, RecordUserConnect user,
                                 enumLevel passwordLevel, enumTypeHash passwordTypeHash,
                                 enumLevel secretLevel, enumAlgoSymmetric secretAlgo) {
        String sql = "INSERT INTO confUserRealm (realmId, idUser, username, password, twoFactorSecret, twoFactorSecretLevel, twoFactorSecretAlgo) VALUES (?, ?, ?, ?, ?, ?, ?)";
        String passwordIdHash = PasswordHasher.hash(dbManager, user.password(), passwordLevel, passwordTypeHash);
        String encryptedSecret = GlobalEncryptCipher.encrypt(dbManager, user.twoFactorSecret(), secretLevel, secretAlgo);
        executeUpdate(dbManager, sql, "Erreur lors de l'enregistrement de la liaison realm pour l'idUser : " + user.idUser(),
                realmId, user.idUser(), user.username(), passwordIdHash,
                encryptedSecret, encryptedSecret != null ? secretLevel.name() : null, encryptedSecret != null ? secretAlgo.name() : null);
    }

    /**
     * The same row as {@link #linkUserToRealm}, from material hashed and encrypted earlier — what a
     * validated account request is made of (see AccountVerifiedService/PendingAccount).
     *
     * @param secretLevel level/algo the secret was encrypted with, {@code null} when there is none
     */
    public void linkUserToRealmPrepared(String realmId, String idUser, String username, String passwordIdHash,
                                        @Nullable String encryptedSecret, @Nullable String secretLevel,
                                        @Nullable String secretAlgo) {
        String sql = "INSERT INTO confUserRealm (realmId, idUser, username, password, twoFactorSecret, twoFactorSecretLevel, twoFactorSecretAlgo) VALUES (?, ?, ?, ?, ?, ?, ?)";
        executeUpdate(dbManager, sql, "Erreur lors de l'enregistrement de la liaison realm pour l'idUser : " + idUser,
                realmId, idUser, username, passwordIdHash,
                encryptedSecret, encryptedSecret != null ? secretLevel : null, encryptedSecret != null ? secretAlgo : null);
    }

    /** password is stored as an idHash — see PasswordHasher/HashVaultDataBase. */
    public void updatePasswordUser(String realmId, String idUser, String password, enumLevel level, enumTypeHash typeHash) {
        Optional<String> previousIdHash = findPasswordIdHash(realmId, idUser);
        String newIdHash = PasswordHasher.hash(dbManager, password, level, typeHash);
        String sql = "UPDATE confUserRealm SET password = ? WHERE realmId = ? AND idUser = ?";
        int updated = executeUpdate(dbManager, sql, "Erreur lors de la mise à jour du mot de passe",
                newIdHash, realmId, idUser);

        HashVaultDataBase vault = new HashVaultDataBase(dbManager);
        if (updated == 0) {
            // No such link: the hash just stored belongs to nothing.
            vault.delete(newIdHash);
        } else {
            previousIdHash.ifPresent(vault::delete);
        }
    }

    public void updateUsername(String realmId, String idUser, String username) {
        String sql = "UPDATE confUserRealm SET username = ? WHERE realmId = ? AND idUser = ?";
        executeUpdate(dbManager, sql, "Erreur lors de la mise à jour du nom d'utilisateur", username, realmId, idUser);
    }

    /**
     * level/algo (see GlobalEncryptCipher) are stored alongside the ciphertext for SQL-queryable
     * auditing.
     */
    public void updateTwoFactorSecret(String realmId, String idUser, String secret, enumLevel level, enumAlgoSymmetric algo) {
        String selectSecretSql = "SELECT twoFactorSecret FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        Optional<String> previousSecret = querySingle(dbManager, selectSecretSql, rs -> rs.getString("twoFactorSecret"), realmId, idUser);

        String sql = "UPDATE confUserRealm SET twoFactorSecret = ?, twoFactorSecretLevel = ?, twoFactorSecretAlgo = ? WHERE realmId = ? AND idUser = ?";
        String encryptedSecret = GlobalEncryptCipher.encrypt(dbManager, secret, level, algo);
        executeUpdate(dbManager, sql, "Erreur lors de la mise à jour du secret 2FA",
                encryptedSecret, encryptedSecret != null ? level.name() : null, encryptedSecret != null ? algo.name() : null,
                realmId, idUser);

        previousSecret.ifPresent(rawSecret -> GlobalEncryptCipher.deleteVaultEntry(dbManager, rawSecret));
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
        secrets.map(LinkSecrets::twoFactorSecret)
                .ifPresent(rawSecret -> GlobalEncryptCipher.deleteVaultEntry(dbManager, rawSecret));

        String deleteSql = "DELETE FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        executeUpdate(dbManager, deleteSql, "Erreur lors de la suppression de la liaison realm pour l'idUser : " + idUser,
                realmId, idUser);

        secrets.map(LinkSecrets::passwordIdHash).ifPresent(new HashVaultDataBase(dbManager)::delete);
    }

    /**
     * Admin user-management search (see Service/User#searchUsers, view/part/UserManagement) —
     * matches a partial email, idUser, or username.
     *
     * @param excludeIdUser optionally omitted from the results (e.g. the acting admin, so they
     * don't see/block/demote themselves from their own user list)
     */
    public List<UserSearchResult> searchUsers(@Nullable String excludeIdUser, String realmId, String query, int limit) {
        StringBuilder sql = new StringBuilder(
                "SELECT cu.idUser, cu.email, cur.username FROM confUser cu "
                        + "JOIN confUserRealm cur ON cur.idUser = cu.idUser AND cur.realmId = ? "
                        + "WHERE (cu.email LIKE ? OR cu.idUser LIKE ? OR cur.username LIKE ?) ");
        String pattern = "%" + (query == null ? "" : query) + "%";
        List<Object> params = new ArrayList<>(List.of(realmId, pattern, pattern, pattern));

        if (excludeIdUser != null && !excludeIdUser.isBlank()) {
            sql.append("AND cu.idUser <> ? ");
            params.add(excludeIdUser);
        }
        sql.append("ORDER BY cu.email LIMIT ?");
        params.add(limit);

        return queryList(dbManager, sql.toString(),
                rs -> new UserSearchResult(rs.getString("idUser"), rs.getString("email"), rs.getString("username")),
                params.toArray());
    }

    /** Total user count for this realm — for the admin dashboard. */
    public int countUsers(String realmId) {
        String sql = "SELECT COUNT(*) AS count FROM confUserRealm WHERE realmId = ?";
        return querySingle(dbManager, sql, rs -> rs.getInt("count"), realmId).orElse(0);
    }
}
