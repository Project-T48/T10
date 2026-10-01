package com.projectt48.T10.db;

import com.projectt48.T10.records.DbConfig;
import com.projectt48.T10.records.DbTarget;

import java.io.File;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import static com.projectt48.T10.enums.CommonDir.dbConf;
import static com.projectt48.T10.functions.I18n.getPath;

/**
 * T10's three databases (docs/PLAN-TROIS-BASES.md): who exists and where ({@code comptes}), what
 * proves it — hashes and encryption keys, named by opaque ids only ({@code coffre}) — and how the
 * installation behaves ({@code configuration}).
 */
public record T10Databases(DbManager comptes, DbManager coffre, DbManager configuration) {

    public static final DbStore COMPTES = new DbStore("comptes", "classpath:db/migration/T10/comptes", List.of(
            "confUser",
            "confUserRealm",
            "confUserSetting",
            "confUserRole",
            "userKey",
            "userWebAuthnCredential",
            "userDeviceToken",
            "userBlock",
            "userApiToken",
            "confAccountBlobVerif",
            "confUserRegistrationStep",
            "userPendingOrder"));
    public static final DbStore COFFRE = new DbStore("coffre", "classpath:db/migration/T10/coffre", List.of(
            "confEncryptKeyVault",
            "confHashValueVault",
            "confHashParameterVault"));
    public static final DbStore CONFIGURATION = new DbStore("configuration",
            "classpath:db/migration/T10/configuration", List.of(
            "confCaptchaConfig",
            "confOidcProvider",
            "confRealmSetting"));

    /** T10's databases, in the order they are shown. */
    public static final List<DbStore> STORES = List.of(COMPTES, COFFRE, CONFIGURATION);

    /**
     * Every column that names an entry of the coffre: what VaultOrphanSweep reads to know which
     * entries are still somebody's. A column added that names one must be added here, or its
     * entries would be swept.
     */
    public static final List<VaultReference> VAULT_REFERENCES = List.of(
            new VaultReference(COMPTES, "confAccountBlobVerif", "passwordHashRef", VaultReference.Kind.HASH),
            new VaultReference(COMPTES, "confAccountBlobVerif", "secretVaultRef", VaultReference.Kind.KEY),
            new VaultReference(COMPTES, "confUserRealm", "password", VaultReference.Kind.HASH),
            new VaultReference(COMPTES, "confUserRealm", "twoFactorSecret", VaultReference.Kind.ENCRYPTED),
            new VaultReference(COMPTES, "userKey", "valueKey", VaultReference.Kind.HASH),
            new VaultReference(COMPTES, "userDeviceToken", "tokenHash", VaultReference.Kind.HASH),
            new VaultReference(COMPTES, "userApiToken", "secretHash", VaultReference.Kind.HASH),
            new VaultReference(CONFIGURATION, "confOidcProvider", "clientSecret", VaultReference.Kind.ENCRYPTED),
            new VaultReference(CONFIGURATION, "confCaptchaConfig", "captchaSecretKey", VaultReference.Kind.ENCRYPTED));

    /**
     * What T10 kept in its database directory before its three databases: the single local H2 file,
     * and the single target saved from the DevCenter.
     */
    private static final List<String> LEGACY_FILES = List.of("dbConfiguration.mv.db", "dbConfiguration.xml");

    public T10Databases {
        Objects.requireNonNull(comptes, "comptes");
        Objects.requireNonNull(coffre, "coffre");
        Objects.requireNonNull(configuration, "configuration");
    }

    /**
     * The three, each opened on its own target ({@code targetOf}) the first time it is used, and kept
     * apart: one sharing a place, a login or a password with another is refused (DbSeparation).
     */
    public static T10Databases decidedAtFirstUse(Function<DbStore, DbTarget> targetOf) {
        refuseLegacyLocalDatabase();
        DbSeparation separation = new DbSeparation();
        return new T10Databases(DbManager.decidedAtFirstUse(COMPTES, () -> targetOf.apply(COMPTES), separation),
                DbManager.decidedAtFirstUse(COFFRE, () -> targetOf.apply(COFFRE), separation),
                DbManager.decidedAtFirstUse(CONFIGURATION, () -> targetOf.apply(CONFIGURATION), separation));
    }

    /**
     * The three described by one configuration — tests, and the local H2 default, where each still
     * gets its own file and login. A server configuration shared by the three is refused, as it would
     * share its login (DbSeparation).
     */
    public static T10Databases of(DbConfig config) {
        refuseLegacyLocalDatabase();
        DbSeparation separation = new DbSeparation();
        return new T10Databases(DbManager.described(COMPTES, config, separation),
                DbManager.described(COFFRE, config, separation),
                DbManager.described(CONFIGURATION, config, separation));
    }

    /** Whether one of the three has been opened — after which its target no longer changes. */
    public boolean anyResolved() {
        return comptes.isResolved() || coffre.isResolved() || configuration.isResolved();
    }

    /** The database of this store. */
    public DbManager get(DbStore store) {
        if (store.equals(COMPTES)) {
            return comptes;
        }
        if (store.equals(COFFRE)) {
            return coffre;
        }
        if (store.equals(CONFIGURATION)) {
            return configuration;
        }
        throw new IllegalArgumentException("[T10] Base inconnue : " + store.name());
    }

    /** Closes the three pools. */
    public void close() {
        comptes.close();
        coffre.close();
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
                throw new IllegalStateException("[T10] Ancienne base unique trouvée : " + legacy.getAbsolutePath()
                        + ". T10 range désormais ses données dans trois bases (comptes, coffre, configuration) et ne "
                        + "reprend pas l'ancienne. Supprimez le dossier de données de T10 pour repartir d'une "
                        + "installation neuve.");
            }
        }
    }
}
