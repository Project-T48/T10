package com.projectt48.T10.db;

import jakarta.annotation.Nullable;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * A change of structure validated from the DevCenter, applied at the next start
 * (docs/PLAN-STRUCTURE-BASES.md): for each database moved, its new place and what it holds there.
 * A database the move does not name stays where it is, with what it holds.
 *
 * @param installationId the instance the databases kept belong to — this one, or another instance whose
 * three databases the move keeps, and makes this one's at the start (StructureMoves#plan)
 * @param validatedOn the instance it was validated on: this one
 * @param importSet the set the three databases are imported from (decision 33) — null when nothing
 * is imported
 * @param takesOther whether the move takes another instance's databases — replaced by an import, or
 * the three kept (decisions 36 and 42)
 * @param createdAt when it was validated (epoch milliseconds)
 */
public record DbMove(@Nullable StoreMove accounts, @Nullable StoreMove vault, @Nullable StoreMove configuration,
                     String installationId, String validatedOn, @Nullable String importSet, boolean takesOther,
                     long createdAt) {

    /** What a moved database holds in its new place. */
    public enum Content {
        /**
         * What is already there: the same database of this installation, at a new address, or its
         * faithful copy (same installation, same seal).
         */
        KEEP,
        /** Its export from the set imported, replacing whatever the target held. */
        IMPORT,
        /** Nothing: an empty database, confirmed as such. */
        EMPTY
    }

    /** One database moved: where, and with what. */
    public record StoreMove(DbPlace place, Content content) {
        public StoreMove {
            Objects.requireNonNull(place, "place");
            Objects.requireNonNull(content, "content");
            if (place.isSupplied()) {
                throw new IllegalArgumentException("[T10] A move puts a database where T10 reaches it itself: "
                        + "the application's pool is not a place the screen can choose.");
            }
        }
    }

    public DbMove {
        Objects.requireNonNull(installationId, "installationId");
        Objects.requireNonNull(validatedOn, "validatedOn");
        if (accounts == null && vault == null && configuration == null) {
            throw new IllegalArgumentException("[T10] A move moves at least one database.");
        }
        if (!installationId.equals(validatedOn) && !(keeps(accounts) && keeps(vault) && keeps(configuration))) {
            throw new IllegalArgumentException("[T10] Another instance's databases are kept the three together, "
                    + "or not at all: none left in place, none started empty.");
        }
        if (!installationId.equals(validatedOn) && !takesOther) {
            throw new IllegalArgumentException("[T10] Keeping another instance's databases is taking them: chosen, "
                    + "or not done.");
        }
        int imported = 0;
        for (StoreMove move : new StoreMove[]{accounts, vault, configuration}) {
            if (move != null && move.content() == Content.IMPORT) {
                imported++;
            }
        }
        if (imported != 0 && imported != 3) {
            throw new IllegalArgumentException("[T10] An import takes the three databases from one set, or none: "
                    + imported + " imported.");
        }
        if ((imported == 3) != (importSet != null)) {
            throw new IllegalArgumentException("[T10] A move that imports names the set it imports, and only then.");
        }
        if (takesOther && imported == 0 && installationId.equals(validatedOn)) {
            throw new IllegalArgumentException("[T10] A move takes another instance's databases by importing over "
                    + "them, or by keeping the three.");
        }
    }

    private static boolean keeps(@Nullable StoreMove move) {
        return move != null && move.content() == Content.KEEP;
    }

    /** What happens to this database — null when it stays where it is. */
    public @Nullable StoreMove get(DbStore store) {
        if (store.equals(T10Databases.ACCOUNTS)) {
            return accounts;
        }
        if (store.equals(T10Databases.VAULT)) {
            return vault;
        }
        if (store.equals(T10Databases.CONFIGURATION)) {
            return configuration;
        }
        throw new IllegalArgumentException("[T10] Unknown database: " + store.name());
    }

    /** The databases the move names: put elsewhere, or filled where they are. */
    public Set<DbStore> moved() {
        Set<DbStore> moved = new LinkedHashSet<>();
        for (DbStore store : T10Databases.STORES) {
            if (get(store) != null) {
                moved.add(store);
            }
        }
        return moved;
    }

    /** The databases imported from the set — the three, or none. */
    public Set<DbStore> imports() {
        return withContent(Content.IMPORT);
    }

    /** The databases moved with this content. */
    public Set<DbStore> withContent(Content content) {
        Set<DbStore> stores = new LinkedHashSet<>();
        for (DbStore store : T10Databases.STORES) {
            StoreMove move = get(store);
            if (move != null && move.content() == content) {
                stores.add(store);
            }
        }
        return stores;
    }

    /** The same move, each database's move changed by {@code change} — its passwords sealed, for one. */
    public DbMove withStoreMoves(UnaryOperator<StoreMove> change) {
        UnaryOperator<StoreMove> each = move -> move == null ? null : change.apply(move);
        return new DbMove(each.apply(accounts), each.apply(vault), each.apply(configuration), installationId,
                validatedOn, importSet, takesOther, createdAt);
    }

    /** The structure once the move is applied to {@code current}. */
    public DbStructure applyTo(DbStructure current) {
        DbStructure next = current;
        for (DbStore store : moved()) {
            next = next.with(store, get(store).place());
        }
        return next;
    }
}
