package com.projectt48.T10.testing;

import com.projectt48.T10.functions.T10Instance;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * The instance every test runs as — what a host's default realm gives at its start
 * (AppConfig#withDefaultRealm(String)), given before any test class reads or writes T10's folder.
 * Registered for every test class (src/test/resources/META-INF/services).
 */
public final class T10TestInstance implements BeforeAllCallback {

    /** The instance of the tests: T10's folder is target/t10-test-data-N/test. */
    public static final String ID = "test";

    /** Gives it: at most once per JVM, the same each time. */
    public static void give() {
        T10Instance.give(ID);
    }

    /**
     * The URL of an in-memory H2 database whose connections work in {@code <instance>_<name>} — what a
     * pool the application gives has to do (docs/PLAN-STRUCTURE-BASES.md, decision 47).
     */
    public static String h2MemoryUrl(String database, String schemaName) {
        String schema = ID + "_" + schemaName;
        return "jdbc:h2:mem:" + database + ";DB_CLOSE_DELAY=-1;INIT=CREATE SCHEMA IF NOT EXISTS " + schema
                + "\\;SET SCHEMA " + schema;
    }

    @Override
    public void beforeAll(ExtensionContext context) {
        give();
    }
}
