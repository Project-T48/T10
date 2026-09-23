package com.projectt48.T10.db;

import com.projectt48.T10.records.AccountDbConfig;
import org.junit.jupiter.api.BeforeAll;

/** Shared H2 instance for the DB-backed tests. */
public abstract class DatabaseTestBase {

    protected static volatile AccountDbManager dbManager;

    @BeforeAll
    static void openDatabase() {
        // @BeforeAll fires once per class
        synchronized (DatabaseTestBase.class) {
            if (dbManager != null) {
                return;
            }
            assertIsolatedDataDir();
            AccountDbManager manager = new AccountDbManager(AccountDbConfig.h2Local());
            Runtime.getRuntime().addShutdownHook(new Thread(manager::close, "t10-test-db-close"));
            dbManager = manager;
        }
    }

    /** Refuses to run against a real T10 installation. */
    private static void assertIsolatedDataDir() {
        String dataDir = System.getenv("T10_DATA_DIR");
        if (dataDir == null || dataDir.isBlank()) {
            throw new IllegalStateException(
                    "T10_DATA_DIR n'est pas défini : les tests écriraient dans l'installation T10 réelle "
                            + "(%ProgramData%\\T10 ou /var/lib/t10). Lancez-les via Maven — surefire le "
                            + "positionne sur target/t10-test-data (voir pom.xml).");
        }
    }
}
