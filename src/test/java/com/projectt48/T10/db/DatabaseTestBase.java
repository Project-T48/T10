package com.projectt48.T10.db;

import com.projectt48.T10.records.DbConfig;
import com.projectt48.T10.testing.T10TestInstance;
import org.junit.jupiter.api.BeforeAll;

/**
 * T10's three databases for the DB-backed tests, as in production: one local H2 file each, so that
 * a query reaching into another database's table fails here as it would on three machines.
 */
public abstract class DatabaseTestBase {

    protected static volatile T10Databases databases;
    /** The accounts database — what most of these tests write to. */
    protected static volatile DbManager dbManager;
    /** The vault: hashes and encryption keys. */
    protected static volatile DbManager vault;

    @BeforeAll
    static void openDatabase() {
        T10TestInstance.give();
        // @BeforeAll fires once per class
        synchronized (DatabaseTestBase.class) {
            if (databases != null) {
                return;
            }
            assertIsolatedDataDir();
            T10Databases opened = T10Databases.of(DbConfig.h2Local());
            // As a start does once the databases are open: the three carry the same installation, or the
            // vault sweep refuses to judge anything.
            InstallationIdentity.establish(opened, null, java.util.Map.of());
            Runtime.getRuntime().addShutdownHook(new Thread(opened::close, "t10-test-db-close"));
            dbManager = opened.accounts();
            vault = opened.vault();
            databases = opened;
        }
    }

    /** Refuses to run against a real T10 installation. */
    private static void assertIsolatedDataDir() {
        String dataDir = System.getenv("T10_DATA_DIR");
        if (dataDir == null || dataDir.isBlank()) {
            throw new IllegalStateException(
                    "T10_DATA_DIR is not defined: the tests would write into the real T10 installation "
                            + "(%ProgramData%\\T10 or /var/lib/t10). Run them through Maven — surefire "
                            + "sets it to target/t10-test-data (see pom.xml).");
        }
    }
}
