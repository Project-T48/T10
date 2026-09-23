package com.projectt48.T10.functions;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.records.AccountDbConfig;

import java.util.Optional;

import static com.projectt48.T10.enums.CommonDir.dbConf;

/**
 * Persisted, admin-editable override of which database T10 connects to (type — H2_LOCAL, H2_REMOTE
 * or POSTGRESQL_REMOTE — host/port/user/password for the remote types, or a custom file directory
 * for H2_LOCAL — see AccountDbConfig) — read by AppLifecycleObserver at startup, BEFORE any
 * AccountDbManager/AppContext exists (this IS the bootstrap; there's nowhere else to store it, same
 * reasoning as AccountDbManager#generatePasswordBase's local H2 credentials file).
 */
public final class DbTargetConfigStore {

    private static final String STORE_NAME = "dbTargetConfig";

    private DbTargetConfigStore() {
        // utility class
    }

    /**
     * Saves the target for the next start, its password sealed.
     *
     * @throws IllegalArgumentException if DbTargetRules refuses the target
     */
    public static void saveTempo(AccountDbConfig config) {
        DbTargetRules.requireAllowed(config);
        LocalFiles.writeObjectFormatXML(CommonDir.dbTargetConf, STORE_NAME, sealed(config));
    }

    private static void loadAndRemove() {
        AccountDbConfig config = (AccountDbConfig) LocalFiles.readObjectFromModelXML(
                CommonDir.dbTargetConf, STORE_NAME, AccountDbConfig.class);
        if (config != null) {
            LocalFiles.deleteXML(CommonDir.dbTargetConf, STORE_NAME);
            LocalFiles.writeObjectFormatXML(dbConf, CommonDir.dataBaseConfName.getValue(), sealed(config));
        }
    }

    /**
     * The target in force, its password in clear for the connection — empty when none was saved.
     *
     * @throws IllegalStateException if the stored target breaks DbTargetRules, or its password does
     * not decrypt
     */
    public static Optional<AccountDbConfig> load() {
        // A configuration saved for the next start is applied first.
        loadAndRemove();
        AccountDbConfig stored = (AccountDbConfig) LocalFiles.readObjectFromModelXML(
                dbConf, CommonDir.dataBaseConfName.getValue(), AccountDbConfig.class);
        if (stored == null) {
            return Optional.empty();
        }
        if (stored.password() != null && !SecretCipher.isSealed(stored.password())) {
            // Written in clear by an earlier version: sealed now, in place.
            LocalFiles.writeObjectFormatXML(dbConf, CommonDir.dataBaseConfName.getValue(), sealed(stored));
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
     * Reverts to whatever the host's own startup code supplies (PrefInitialiseCommon#dbConfig, or
     * the H2 default) — takes effect on the next restart, same as save().
     */
    public static void clear() {
        LocalFiles.deleteXML(CommonDir.dbTargetConf, STORE_NAME);
        LocalFiles.deleteXML(dbConf, CommonDir.dataBaseConfName.getValue());
    }

    private static AccountDbConfig sealed(AccountDbConfig config) {
        return config.withPassword(SecretCipher.seal(config.password()));
    }
}
