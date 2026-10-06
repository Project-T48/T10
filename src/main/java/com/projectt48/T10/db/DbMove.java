package com.projectt48.T10.db;

import jakarta.annotation.Nullable;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * A change of structure validated from the DevCenter, applied at the next start
 * (docs/PLAN-STRUCTURE-BASES.md): for each database moved, its new place and what it holds there.
 * A database the move does not name stays where it is, with what it holds.
 *
 * @param installationId the installation the databases belong to after the move — what a database
 * kept, or filled from the archive, has to belong to (StructureMoves#plan)
 * @param validatedOn the installation of the databases in service when it was validated: the same
 * one, unless the three are replaced together by another installation's
 * @param createdAt when it was validated (epoch milliseconds)
 */
public record DbMove(@Nullable StoreMove accounts, @Nullable StoreMove vault, @Nullable StoreMove configuration,
                     String installationId, String validatedOn, long createdAt) {

    /** What a moved database holds in its new place. */
    public enum Content {
        /**
         * What is already there: the same database of this installation, at a new address, or its
         * faithful copy (same installation, same seal).
         */
        KEEP,
        /** The archive's export of this database, restored into an empty one. */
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
        if (!installationId.equals(validatedOn) && (accounts == null || vault == null || configuration == null)) {
            throw new IllegalArgumentException("[T10] A database the move leaves in place belongs to the installation "
                    + "it was validated on: another installation takes the three places together, or none.");
        }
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

    /** The databases the move puts elsewhere. */
    public Set<DbStore> moved() {
        Set<DbStore> moved = new LinkedHashSet<>();
        for (DbStore store : T10Databases.STORES) {
            if (get(store) != null) {
                moved.add(store);
            }
        }
        return moved;
    }

    /** The databases whose content comes from the archive, in this order. */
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

    /** The structure once the move is applied to {@code current}. */
    public DbStructure applyTo(DbStructure current) {
        DbStructure next = current;
        for (DbStore store : moved()) {
            next = next.with(store, get(store).place());
        }
        return next;
    }
}
