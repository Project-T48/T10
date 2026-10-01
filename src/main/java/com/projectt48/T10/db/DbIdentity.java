package com.projectt48.T10.db;

import jakarta.annotation.Nullable;

import java.util.Objects;

/**
 * Where a database is and who reaches it — what T10 compares between its three databases before
 * opening one, so that no two share a place or a login (DbSeparation).
 *
 * @param server the machine and port, or what stands for it (a supplied pool's URL, a local file's
 * directory)
 * @param database the database on that server
 * @param schema the schema in that database, null when the target does not choose one
 * @param user the login
 * @param password the login's password, null when T10 does not know it (a supplied pool)
 */
public record DbIdentity(String server, String database, @Nullable String schema, String user,
                         @Nullable String password) {

    public DbIdentity {
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(database, "database");
        Objects.requireNonNull(user, "user");
    }

    /** The masked form: a password never reaches a log or an error message. */
    @Override
    public String toString() {
        return user + "@" + server + "/" + database + (schema != null ? "." + schema : "");
    }
}
