package com.projectt48.T10.functions;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.records.AccountDbConfig;

import java.util.Optional;

import static com.projectt48.T10.enums.CommonDir.dbConf;

/**
 * Persisted, admin-editable override of which database T10 connects to (type — H2_LOCAL,
 * H2_REMOTE or POSTGRESQL_REMOTE — host/port/user/password for the remote types, or a custom
 * file directory for H2_LOCAL — see AccountDbConfig) — read by AppLifecycleObserver at startup,
 * BEFORE any AccountDbManager/AppContext exists (this IS the bootstrap; there's nowhere else to
 * store it, same reasoning as AccountDbManager#generatePasswordBase's local H2 credentials
 * file). Takes priority over whatever the host's own startup code (PrefInitialiseCommon#dbConfig)
 * supplied, when present.
 * <p>
 * Stored as XML (see utilSave#writeObjectFormatXML), same mechanism as RealmConfigOverrideStore
 * — a local file, not a DB table, for the same reason: this data must survive the application
 * being pointed at a different database (it IS the pointer itself).
 * <p>
 * <b>The password is sealed on disk</b> (SecretCipher#seal): encrypted with T10's key, which lives in
 * its own file. It used to be written in clear, readable by anything that read this file — a backup
 * included. A file written that way is sealed the next time it is loaded.
 * <p>
 * <b>Only a target the panel may save</b> (DbTargetRules): a host name or an IP address, and driver
 * parameters from a fixed list. Refused when saved, and refused again when loaded — a file edited by
 * hand, or saved by an earlier version, stops the start with the reason rather than running on it.
 * <p>
 * Applied on the NEXT restart only — never hot-swaps a running AppContext's already-built,
 * immutable dbManager (see AppContext field javadoc). An admin should verify connectivity first
 * (see DbConnectivityTester) before saving here: a bad target here breaks startup entirely, and
 * there is deliberately no live rollback — fix it the same way it was set, by saving a corrected
 * config and restarting again.
 */
public final class DbTargetConfigStore {

    private static final String STORE_NAME = "dbTargetConfig";

    private DbTargetConfigStore() {
        // utility class
    }

    /**
     * Saves the target for the next start, its password sealed.
     *
     * @throws IllegalArgumentException if DbTargetRules refuses the target — nothing is written
     */
    public static void saveTempo(AccountDbConfig config) {
        DbTargetRules.requireAllowed(config);
        utilSave.writeObjectFormatXML(CommonDir.dbTargetConf, STORE_NAME, sealed(config));
    }

    private static void loadAndRemove() {
        AccountDbConfig config = (AccountDbConfig) utilSave.readObjectFromModelXML(
                CommonDir.dbTargetConf, STORE_NAME, AccountDbConfig.class);
        if (config != null) {
            utilSave.deleteXML(CommonDir.dbTargetConf, STORE_NAME);
            utilSave.writeObjectFormatXML(dbConf, CommonDir.dataBaseConfName.getValue(), sealed(config));
        }
    }

    /**
     * The target in force, its password in clear for the connection — empty when none was saved.
     *
     * @throws IllegalStateException if the stored target breaks DbTargetRules, or its password does not
     *                               decrypt
     */
    public static Optional<AccountDbConfig> load() {
        // on verifie si une conf est en attent
        loadAndRemove();
        AccountDbConfig stored = (AccountDbConfig) utilSave.readObjectFromModelXML(
                dbConf, CommonDir.dataBaseConfName.getValue(), AccountDbConfig.class);
        if (stored == null) {
            return Optional.empty();
        }
        if (stored.password() != null && !SecretCipher.isSealed(stored.password())) {
            // Written in clear by an earlier version: sealed now, in place.
            utilSave.writeObjectFormatXML(dbConf, CommonDir.dataBaseConfName.getValue(), sealed(stored));
        }
        AccountDbConfig config = stored.withPassword(SecretCipher.unseal(stored.password()));
        try {
            DbTargetRules.requireAllowed(config);
        } catch (IllegalArgumentException refused) {
            throw new IllegalStateException(refused.getMessage() + " Cible de base enregistrée depuis le panel, refusée "
                    + "au démarrage : corrigez-la, ou supprimez le fichier " + CommonDir.dataBaseConfName.getValue()
                    + ".xml pour revenir à la base de l'application.", refused);
        }
        return Optional.of(config);
    }

    /**
     * Reverts to whatever the host's own startup code supplies (PrefInitialiseCommon#dbConfig,
     * or the H2 default) — takes effect on the next restart, same as save().
     * <p>
     * Both files: the target waiting for the next start, and the one a previous start already applied
     * (see load). Deleting only the first did nothing once the target had been used — which is exactly
     * when an administrator reaches for this button.
     */
    public static void clear() {
        utilSave.deleteXML(CommonDir.dbTargetConf, STORE_NAME);
        utilSave.deleteXML(dbConf, CommonDir.dataBaseConfName.getValue());
    }

    private static AccountDbConfig sealed(AccountDbConfig config) {
        return config.withPassword(SecretCipher.seal(config.password()));
    }
}
