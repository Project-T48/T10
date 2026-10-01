package com.projectt48.T10.db;

import com.projectt48.T10.records.DbConfig;
import org.junit.jupiter.api.BeforeAll;

/**
 * T10's three databases for the DB-backed tests, as in production: one local H2 file each, so that
 * a query reaching into another database's table fails here as it would on three machines.
 */
public abstract class DatabaseTestBase {

    protected static volatile T10Databases databases;
    /** The comptes database — what most of these tests write to. */
    protected static volatile DbManager dbManager;
    /** The coffre: hashes and encryption keys. */
    protected static volatile DbManager vault;

    @BeforeAll
    static void openDatabase() {
        // @BeforeAll fires once per class
        synchronized (DatabaseTestBase.class) {
            if (databases != null) {
                return;
            }
            assertIsolatedDataDir();
            T10Databases opened = T10Databases.of(DbConfig.h2Local());
            Runtime.getRuntime().addShutdownHook(new Thread(opened::close, "t10-test-db-close"));
            dbManager = opened.comptes();
            vault = opened.coffre();
            databases = opened;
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
