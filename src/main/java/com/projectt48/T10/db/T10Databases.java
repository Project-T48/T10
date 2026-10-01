package com.projectt48.T10.db;

import com.projectt48.T10.records.DbConfig;
import com.projectt48.T10.records.SharedConfig;

import java.io.File;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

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

    /** The file of the single local H2 database T10 ran on before its three. */
    private static final String LEGACY_H2_FILE = "dbConfiguration.mv.db";

    public T10Databases {
        Objects.requireNonNull(comptes, "comptes");
        Objects.requireNonNull(coffre, "coffre");
        Objects.requireNonNull(configuration, "configuration");
    }

    /**
     * The three, each opened the first time it is used, all on {@code target} until each has its
     * own: one local H2 file each by default, otherwise one target where each keeps its own history.
     */
    public static T10Databases decidedAtFirstUse(Supplier<SharedConfig> target) {
        refuseLegacyLocalDatabase();
        return new T10Databases(DbManager.decidedAtFirstUse(COMPTES, target),
                DbManager.decidedAtFirstUse(COFFRE, target),
                DbManager.decidedAtFirstUse(CONFIGURATION, target));
    }

    /** The three described by one configuration — tests, and callers who know their target. */
    public static T10Databases of(DbConfig config) {
        refuseLegacyLocalDatabase();
        return new T10Databases(new DbManager(COMPTES, config), new DbManager(COFFRE, config),
                new DbManager(CONFIGURATION, config));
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
        File legacy = new File(getPath(dbConf, null), LEGACY_H2_FILE);
        if (legacy.exists()) {
            throw new IllegalStateException("[T10] Ancienne base unique trouvée : " + legacy.getAbsolutePath()
                    + ". T10 range désormais ses données dans trois bases (comptes, coffre, configuration) et ne "
                    + "reprend pas l'ancienne. Supprimez le dossier de données de T10 pour repartir d'une "
                    + "installation neuve.");
        }
    }
}
