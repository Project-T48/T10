package com.projectt48.T10.db;

import com.projectt48.T10.records.DbConfig;
import com.projectt48.T10.records.DbTarget;

import java.io.File;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import static com.projectt48.T10.enums.CommonDir.dbConf;
import static com.projectt48.T10.functions.T10Instance.getPath;

/**
 * T10's three databases (docs/PLAN-TROIS-BASES.md): who exists and where ({@code accounts}), what
 * proves it — hashes and encryption keys, named by opaque ids only ({@code vault}) — and how the
 * installation behaves ({@code configuration}).
 */
public record T10Databases(DbManager accounts, DbManager vault, DbManager configuration) {

    public static final DbStore ACCOUNTS = new DbStore("accounts", "classpath:db/migration/T10/accounts", List.of(
            "confUser",
            "confUserRealm",
            "confUserSetting",
            "confUserRole",
            "userKey",
            "userWebAuthnCredential",
            "userDeviceToken",
            "userBlock",
            "userApiToken",
            "userSessionRenewal",
            "confAccountBlobVerif",
            "confUserRegistrationStep",
            "userPendingOrder",
            "userOidcLink",
            "confInstallation"));
    public static final DbStore VAULT = new DbStore("vault", "classpath:db/migration/T10/vault", List.of(
            "confEncryptKeyVault",
            "confHashValueVault",
            "confHashParameterVault",
            "confVaultKey",
            "confInstallation"));
    public static final DbStore CONFIGURATION = new DbStore("configuration",
            "classpath:db/migration/T10/configuration", List.of(
            "confCaptchaConfig",
            "confOidcProvider",
            "confRealmSetting",
            "confRealmIcon",
            "confConfigHistory",
            "confMailServer",
            "confMailRealm",
            "confMailText",
            "confInstallation"));

    /** T10's databases, in the order they are shown. */
    public static final List<DbStore> STORES = List.of(ACCOUNTS, VAULT, CONFIGURATION);

    /**
     * Every column that names an entry of the vault: what VaultOrphanSweep reads to know which
     * entries are still somebody's, and LostSecrets to find the rows naming one it lost.
     */
    public static final List<VaultReference> VAULT_REFERENCES = List.of(
            new VaultReference(ACCOUNTS, "confAccountBlobVerif", "passwordHashRef", VaultReference.Kind.HASH,
                    VaultReference.OnLost.DELETE_ROW, "realmId", "idRequest"),
            new VaultReference(ACCOUNTS, "confAccountBlobVerif", "secretVaultRef", VaultReference.Kind.KEY,
                    VaultReference.OnLost.DELETE_ROW, "realmId", "idRequest"),
            new VaultReference(ACCOUNTS, "confUserRealm", "password", VaultReference.Kind.HASH,
                    VaultReference.OnLost.MARK, "realmId", "idUser"),
            new VaultReference(ACCOUNTS, "confUserRealm", "twoFactorSecret", VaultReference.Kind.ENCRYPTED,
                    VaultReference.OnLost.MARK, "realmId", "idUser"),
            new VaultReference(ACCOUNTS, "userKey", "valueKey", VaultReference.Kind.HASH,
                    VaultReference.OnLost.DELETE_ROW, "idRealm", "idUser"),
            new VaultReference(ACCOUNTS, "userDeviceToken", "tokenHash", VaultReference.Kind.HASH,
                    VaultReference.OnLost.DELETE_ROW, "idRealm", "idUser"),
            new VaultReference(ACCOUNTS, "userApiToken", "secretHash", VaultReference.Kind.HASH,
                    VaultReference.OnLost.DELETE_ROW, "idRealm", "idUser"),
            new VaultReference(ACCOUNTS, "userSessionRenewal", "secretHash", VaultReference.Kind.HASH,
                    VaultReference.OnLost.DELETE_ROW, "idRealm", "idUser"),
            new VaultReference(ACCOUNTS, "userSessionRenewal", "previousSecretHash", VaultReference.Kind.HASH,
                    VaultReference.OnLost.DELETE_ROW, "idRealm", "idUser"),
            new VaultReference(CONFIGURATION, "confOidcProvider", "clientSecret", VaultReference.Kind.ENCRYPTED,
                    VaultReference.OnLost.MARK, "realmId", "providerId"),
            new VaultReference(CONFIGURATION, "confCaptchaConfig", "captchaSecretKey", VaultReference.Kind.ENCRYPTED,
                    VaultReference.OnLost.MARK, "realmId", null),
            new VaultReference(CONFIGURATION, "confMailServer", "smtpPassword", VaultReference.Kind.ENCRYPTED,
                    VaultReference.OnLost.MARK, "realmId", "serverId"));

    /**
     * What T10 kept in its database directory before its three databases: the single local H2 file,
     * and the single target saved from the DevCenter.
     */
    private static final List<String> LEGACY_FILES = List.of("dbConfiguration.mv.db", "dbConfiguration.xml");

    public T10Databases {
        Objects.requireNonNull(accounts, "accounts");
        Objects.requireNonNull(vault, "vault");
        Objects.requireNonNull(configuration, "configuration");
    }

    /**
     * The three, each opened on its own target ({@code targetOf}) the first time it is used, and
     * kept apart: one sharing a place, a login or a password with another is refused
     * (DbSeparation).
     */
    public static T10Databases decidedAtFirstUse(Function<DbStore, DbTarget> targetOf) {
        refuseLegacyLocalDatabase();
        DbSeparation separation = new DbSeparation();
        return new T10Databases(DbManager.decidedAtFirstUse(ACCOUNTS, () -> targetOf.apply(ACCOUNTS), separation),
                DbManager.decidedAtFirstUse(VAULT, () -> targetOf.apply(VAULT), separation),
                DbManager.decidedAtFirstUse(CONFIGURATION, () -> targetOf.apply(CONFIGURATION), separation));
    }

    /**
     * The three described by one configuration — tests, and the local H2 default, where each still
     * gets its own file and login.
     */
    public static T10Databases of(DbConfig config) {
        refuseLegacyLocalDatabase();
        DbSeparation separation = new DbSeparation();
        return new T10Databases(DbManager.described(ACCOUNTS, config, separation),
                DbManager.described(VAULT, config, separation),
                DbManager.described(CONFIGURATION, config, separation));
    }

    /** The database of this store. */
    public DbManager get(DbStore store) {
        if (store.equals(ACCOUNTS)) {
            return accounts;
        }
        if (store.equals(VAULT)) {
            return vault;
        }
        if (store.equals(CONFIGURATION)) {
            return configuration;
        }
        throw new IllegalArgumentException("[T10] Unknown database: " + store.name());
    }

    /** Closes the three pools. */
    public void close() {
        accounts.close();
        vault.close();
        configuration.close();
    }

    /**
     * The single local database of a T10 from before its three is never opened as one of them, and
     * never left beside them unnoticed: there is no migration (the plan's decision), so it is said.
     */
    private static void refuseLegacyLocalDatabase() {
        for (String name : LEGACY_FILES) {
            File legacy = new File(getPath(dbConf, null), name);
            if (legacy.exists()) {
                throw new IllegalStateException("[T10] Legacy single database found: " + legacy.getAbsolutePath()
                        + ". T10 now keeps its data in three databases (accounts, vault, configuration) and does not "
                        + "take over the old one. Delete T10's data folder to start again from a "
                        + "fresh installation.");
            }
        }
    }
}
