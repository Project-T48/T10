package com.projectt48.T10.db;

import com.projectt48.T10.records.AccountDbConfig;
import org.junit.jupiter.api.BeforeAll;

/**
 * Shared H2 instance for the DB-backed tests. Real database, real Flyway migrations — the point is
 * to exercise the actual SQL (including the ${idColumnDefinition} placeholder resolution and the
 * V11 hash-vault schema), not a mock that would agree with whatever the code does.
 * <p>
 * The database file lands under target/t10-test-data, via the T10_DATA_DIR environment variable
 * set by surefire (see pom.xml) — i18n#getAppRoot reads it through System.getenv, which test code
 * cannot set itself. Without that surefire config these tests would write into the real
 * %ProgramData%\T10 install; {@link #assertIsolatedDataDir()} fails loudly rather than let that
 * happen silently.
 * <p>
 * ONE MANAGER PER JVM, not per test class, and closed by a shutdown hook rather than @AfterAll.
 * AppContext is a process-wide singleton that captures the AccountDbManager handed to it at first
 * registration (see AppContext#registerRealm) and keeps it for the whole run — so a per-class
 * close would leave AppContext holding a closed manager as soon as the first class finished,
 * breaking every later class that resolves anything through it. Sharing one manager mirrors how
 * the application actually behaves.
 */
public abstract class DatabaseTestBase {

    protected static volatile AccountDbManager dbManager;

    @BeforeAll
    static void openDatabase() {
        // @BeforeAll fires once per class; the null check makes it once per JVM.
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

    /**
     * Refuses to run against a real T10 installation. A test suite that silently hashed, blocked
     * and deleted rows in a production data directory would be far worse than a failing build.
     */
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
