package com.projectt48.T10.db;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Keeps T10's databases apart (docs/PLAN-TROIS-BASES.md): each is checked, before it is opened,
 * against those opened before it — refused if it shares their place, their login or their password,
 * whatever the engine, a local H2 included.
 */
public final class DbSeparation {

    private final Map<DbStore, DbIdentity> opened = new LinkedHashMap<>();

    /**
     * Records this database as opened, after checking it against the others.
     *
     * @throws IllegalStateException if it shares a place, a login or a password with one of them
     */
    public synchronized void check(DbStore store, DbIdentity identity) {
        for (Map.Entry<DbStore, DbIdentity> entry : opened.entrySet()) {
            if (entry.getKey().equals(store)) {
                continue;
            }
            String conflict = conflict(identity, entry.getValue());
            if (conflict != null) {
                throw new IllegalStateException("[T10] Databases '" + store.id() + "' and '" + entry.getKey().id()
                        + "' " + conflict + ". Each T10 database has its own place, its own login account "
                        + "and its own password: a leak must not open two. Give them "
                        + "separate targets (RealmSettingsSupport#databases, or the Database configuration screen of the DevCenter).");
            }
        }
        opened.put(store, identity);
    }

    /** What the two share, said for the refusal — null when nothing. */
    public static String conflict(DbIdentity one, DbIdentity other) {
        if (one.server().equals(other.server()) && one.database().equals(other.database())
                && Objects.equals(one.schema(), other.schema())) {
            return "are in the same place (" + one + ")";
        }
        if (one.server().equals(other.server()) && one.user().equals(other.user())) {
            return "use the same login account (" + one.user() + " on " + one.server() + ")";
        }
        if (one.password() != null && one.password().equals(other.password())) {
            return "use the same password";
        }
        return null;
    }
}
