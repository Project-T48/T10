package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * The SQL engine a database runs on — the one thing an export has to agree with, whatever the place
 * (local file, server) the engine is reached at. An export names the engines it suits in its header
 * ({@code -- T10 moteurs : h2-postgres}), and a save is refused when the database it is for will not
 * run on one of them (ExportHeader).
 */
public enum DbEngine {
    H2("h2"),
    POSTGRES("postgres");

    private final String token;

    DbEngine(String token) {
        this.token = token;
    }

    /** How the engine is written in a header. */
    public String token() {
        return token;
    }

    /** The engine a database type runs on. */
    public static DbEngine of(DatabaseType type) {
        return type == DatabaseType.POSTGRESQL_REMOTE ? POSTGRES : H2;
    }

    /** These engines as a header writes them, and the transfer screen shows them: "h2-postgres". */
    public static String names(Set<DbEngine> engines) {
        if (engines.isEmpty()) {
            throw new IllegalArgumentException("An export suits at least one engine.");
        }
        StringBuilder names = new StringBuilder();
        for (DbEngine engine : EnumSet.copyOf(engines)) {
            if (names.length() > 0) {
                names.append('-');
            }
            names.append(engine.token);
        }
        return names.toString();
    }

    /**
     * The engines named as a header writes them ("h2-postgres").
     *
     * @throws IllegalStateException if one is an engine this T10 does not know
     */
    public static Set<DbEngine> parse(String names) {
        Set<DbEngine> engines = EnumSet.noneOf(DbEngine.class);
        for (String name : names.split("-")) {
            DbEngine engine = named(name);
            if (engine == null) {
                throw new IllegalStateException("[T10] File refused: its header names an engine this T10 does not "
                        + "know (« " + name + " »), it comes from a newer version.");
            }
            engines.add(engine);
        }
        return engines;
    }

    private static DbEngine named(String name) {
        for (DbEngine engine : values()) {
            if (engine.token.equals(name.toLowerCase(Locale.ROOT))) {
                return engine;
            }
        }
        return null;
    }
}
