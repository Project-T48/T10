package com.projectt48.T10.functions;

import com.projectt48.T10.enums.CommonDir;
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

    public static void saveTempo(AccountDbConfig config) {
        utilSave.writeObjectFormatXML(CommonDir.dbTargetConf, STORE_NAME, config);
    }

    private static void loadAndRemove() {
        AccountDbConfig config = (AccountDbConfig) utilSave.readObjectFromModelXML(
                CommonDir.dbTargetConf, STORE_NAME, AccountDbConfig.class);
        if (config != null) {
            utilSave.deleteXML(CommonDir.dbTargetConf, STORE_NAME);
            utilSave.writeObjectFormatXML(dbConf, CommonDir.dataBaseConfName.getValue(), config);
        }
    }

    public static Optional<AccountDbConfig> load() {
        // on verifie si une conf est en attent
        loadAndRemove();
        AccountDbConfig config = (AccountDbConfig) utilSave.readObjectFromModelXML(
                dbConf, CommonDir.dataBaseConfName.getValue(), AccountDbConfig.class);
        return Optional.ofNullable(config);
    }

    /**
     * Reverts to whatever the host's own startup code supplies (PrefInitialiseCommon#dbConfig,
     * or the H2 default) — takes effect on the next restart, same as save().
     */
    public static void clear() {
        utilSave.deleteXML(CommonDir.dbTargetConf, STORE_NAME);
    }
}
