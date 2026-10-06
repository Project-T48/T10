package com.projectt48.T10.db;

import com.projectt48.T10.records.DbConfig;
import jakarta.annotation.Nullable;

import java.util.Objects;

/**
 * Where one of T10's databases is, in the structure T10 keeps (DbStructure): a target T10 builds its
 * own pool from, or the pool the application hands over at each start — who decided it, and which
 * database of the installation sits there (InstallationIdentity).
 *
 * @param config the target, for an {@link Kind#INTERNAL} place only
 * @param seal what the database there carries in confInstallation, null until it has been opened
 */
public record DbPlace(Kind kind, @Nullable DbConfig config, Origin origin, @Nullable String seal) {

    /** Whose pool the database is reached through. */
    public enum Kind {
        /** T10 builds and owns the pool, from {@link #config}. */
        INTERNAL,
        /** The application hands its own pool over at each start (DbTarget#of). */
        SUPPLIED
    }

    /** Who decided the place. */
    public enum Origin {
        /** Nobody: T10's local H2 file, the first start having been given nothing. */
        DEFAULT,
        /** The application's initialisation code, at the first start — its only say. */
        HOST,
        /** The DevCenter's structure screen, at a move. */
        SCREEN
    }

    public DbPlace {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(origin, "origin");
        if (kind == Kind.INTERNAL && config == null) {
            throw new IllegalArgumentException("[T10] A database T10 reaches itself needs its target.");
        }
        if (kind == Kind.SUPPLIED && config != null) {
            throw new IllegalArgumentException("[T10] A database the application supplies has no target of T10's.");
        }
    }

    /** A target T10 opens itself. */
    public static DbPlace internal(DbConfig config, Origin origin) {
        return new DbPlace(Kind.INTERNAL, Objects.requireNonNull(config, "config"), origin, null);
    }

    /** The application's own pool, handed over at each start. */
    public static DbPlace supplied() {
        return new DbPlace(Kind.SUPPLIED, null, Origin.HOST, null);
    }

    public boolean isSupplied() {
        return kind == Kind.SUPPLIED;
    }

    public DbPlace withSeal(@Nullable String newSeal) {
        return new DbPlace(kind, config, origin, newSeal);
    }

    public DbPlace withConfig(DbConfig newConfig) {
        return new DbPlace(kind, newConfig, origin, seal);
    }

    /** Whether the two reach the same database the same way — their seal aside. */
    public boolean sameTarget(DbPlace other) {
        return other != null && kind == other.kind && Objects.equals(config, other.config);
    }

    /** The masked form: a password never reaches a log or an error message. */
    @Override
    public String toString() {
        if (kind == Kind.SUPPLIED) {
            return "supplied by the application";
        }
        return config.type() + (config.host() != null ? " " + config.host() + ":" + config.port() : "")
                + (config.database() != null ? "/" + config.database() : "")
                + (config.schema() != null ? "." + config.schema() : "")
                + (config.user() != null ? " as " + config.user() : "");
    }
}
