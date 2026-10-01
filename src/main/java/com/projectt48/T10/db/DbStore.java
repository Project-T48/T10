package com.projectt48.T10.db;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One database a {@link DbManager} opens: its name, the Flyway migrations that build it, and the
 * tables they create.
 *
 * @param name names the database's own things — its local H2 file, the credentials generated for
 * it, its connection pool, its Flyway history table ({@code t10_history_<name>})
 * @param migrations the Flyway location of its migrations
 * @param tables its tables, those a row of another one may point at first — the order an export
 * writes them in and an import replays them in
 */
public record DbStore(String name, String migrations, List<String> tables) {

    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]*");

    public DbStore {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(migrations, "migrations");
        tables = List.copyOf(tables);
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("[T10] Nom de base invalide : [" + name
                    + "]. Il nomme un fichier, une table et un pool : lettres minuscules, chiffres et _.");
        }
        if (tables.isEmpty()) {
            throw new IllegalArgumentException("[T10] Base [" + name + "] sans table.");
        }
    }

    /** The table Flyway keeps this database's history in. */
    public String historyTable() {
        return "t10_history_" + name;
    }

    /**
     * A table its migrations create: found without the history, it belongs to data this database
     * must not be opened over.
     */
    public String markerTable() {
        return tables.getFirst();
    }
}
