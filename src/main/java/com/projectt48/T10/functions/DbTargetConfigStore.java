package com.projectt48.T10.functions;

import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.records.DbConfig;

import java.util.Optional;

import static com.projectt48.T10.enums.CommonDir.dbConf;

/**
 * Persisted, admin-editable override of where one of T10's databases is (type — H2_LOCAL,
 * H2_REMOTE or POSTGRESQL_REMOTE — host, port, database, schema, user, password: see DbConfig) —
 * one per database, read by AppLifecycleObserver the first time that database is opened, BEFORE any
 * connection exists (this IS the bootstrap: there is nowhere else to store it, same reasoning as
 * DbManager's local H2 credentials file).
 * <p>
 * A target is saved for the next start, and applied then: the database in use keeps its target
 * until the restart.
 */
public final class DbTargetConfigStore {

    private DbTargetConfigStore() {
        // utility class
    }

    /** The file of this database's target: "target-comptes", "target-coffre"… */
    private static String fileOf(DbStore store) {
        return "target-" + store.name();
    }

    /**
     * Saves the target for the next start, its password sealed.
     *
     * @throws IllegalArgumentException if DbTargetRules refuses the target
     */
    public static void saveTempo(DbStore store, DbConfig config) {
        DbTargetRules.requireAllowed(config);
        LocalFiles.writeObjectFormatXML(CommonDir.dbTargetConf, fileOf(store), sealed(config));
    }

    /** A target saved for the next start becomes the one in force. */
    private static void applySaved(DbStore store) {
        DbConfig config = (DbConfig) LocalFiles.readObjectFromModelXML(
                CommonDir.dbTargetConf, fileOf(store), DbConfig.class);
        if (config != null) {
            LocalFiles.deleteXML(CommonDir.dbTargetConf, fileOf(store));
            LocalFiles.writeObjectFormatXML(dbConf, fileOf(store), sealed(config));
        }
    }

    /**
     * This database's target in force, its password in clear for the connection — empty when none
     * was saved.
     *
     * @throws IllegalStateException if the stored target breaks DbTargetRules, or its password does
     * not decrypt
     */
    public static Optional<DbConfig> load(DbStore store) {
        // A configuration saved for the next start is applied first.
        applySaved(store);
        DbConfig stored = (DbConfig) LocalFiles.readObjectFromModelXML(dbConf, fileOf(store), DbConfig.class);
        if (stored == null) {
            return Optional.empty();
        }
        if (stored.password() != null && !SecretCipher.isSealed(stored.password())) {
            // Written in clear by hand: sealed now, in place.
            LocalFiles.writeObjectFormatXML(dbConf, fileOf(store), sealed(stored));
        }
        DbConfig config = stored.withPassword(SecretCipher.unseal(stored.password()));
        try {
            DbTargetRules.requireAllowed(config);
        } catch (IllegalArgumentException refused) {
            throw new IllegalStateException(refused.getMessage() + " Cible de la base « " + store.name()
                    + " » enregistrée depuis le panel, refusée au démarrage : corrigez-la, ou supprimez le fichier "
                    + fileOf(store) + ".xml pour revenir à la cible de l'application.", refused);
        }
        return Optional.of(config);
    }

    /**
     * The target this database will open at the next start, as saved from the panel — the one
     * waiting for it, else the one in force — its password in clear; empty when none was saved.
     * Reads only: unlike {@link #load}, applies nothing.
     */
    public static Optional<DbConfig> next(DbStore store) {
        DbConfig saved = (DbConfig) LocalFiles.readObjectFromModelXML(CommonDir.dbTargetConf, fileOf(store), DbConfig.class);
        if (saved == null) {
            saved = (DbConfig) LocalFiles.readObjectFromModelXML(dbConf, fileOf(store), DbConfig.class);
        }
        return Optional.ofNullable(saved).map(config -> config.withPassword(SecretCipher.unseal(config.password())));
    }

    /**
     * Reverts this database to whatever the host's own startup code supplies (RealmRegister
     * #databases, or T10's local H2 default) — takes effect on the next restart, as a save does.
     */
    public static void clear(DbStore store) {
        LocalFiles.deleteXML(CommonDir.dbTargetConf, fileOf(store));
        LocalFiles.deleteXML(dbConf, fileOf(store));
    }

    private static DbConfig sealed(DbConfig config) {
        return config.withPassword(SecretCipher.seal(config.password()));
    }
}
