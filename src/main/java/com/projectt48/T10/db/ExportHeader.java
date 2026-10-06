package com.projectt48.T10.db;

import jakarta.annotation.Nullable;

import java.io.IOException;
import java.io.Writer;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What a data export says of itself in its first lines (docs/PLAN-STRUCTURE-BASES.md): the database
 * it is, the engines it suits, and the set it belongs to — the three databases of one installation
 * exported at one instant, which an import takes together or not at all.
 *
 * @param store the database it is an export of ({@code -- T10 base : accounts})
 * @param engines the engines it suits ({@code -- T10 moteurs : h2-postgres})
 * @param setId the set it belongs to ({@code -- T10 jeu : …})
 * @param installationId the installation the set was taken from ({@code -- T10 installation : …})
 * @param created when the set was taken ({@code -- T10 date : …})
 * @param t10Version the T10 that wrote it ({@code -- T10 version : …})
 */
public record ExportHeader(@Nullable String store, @Nullable Set<DbEngine> engines, @Nullable String setId,
                           @Nullable String installationId, @Nullable Instant created, @Nullable String t10Version) {

    static final String BASE = "T10 base : ";
    static final String ENGINES = "T10 moteurs : ";
    static final String SET = "T10 jeu : ";
    static final String INSTALLATION = "T10 installation : ";
    static final String DATE = "T10 date : ";
    static final String VERSION = "T10 version : ";

    /** The set an export belongs to: one id, one installation, one instant — the same in its three files. */
    public record SetMark(String setId, String installationId, Instant created) {
        public SetMark {
            Objects.requireNonNull(setId, "setId");
            Objects.requireNonNull(installationId, "installationId");
            Objects.requireNonNull(created, "created");
        }
    }

    /** Writes the header lines of an export of {@code store}, in the set {@code mark}. */
    static void write(Writer writer, DbStore store, Set<DbEngine> engines, SetMark mark, String t10Version)
            throws IOException {
        writer.write("-- " + BASE + store.name() + "\n");
        writer.write("-- " + ENGINES + DbEngine.names(engines) + "\n");
        writer.write("-- " + SET + mark.setId() + "\n");
        writer.write("-- " + INSTALLATION + mark.installationId() + "\n");
        writer.write("-- " + DATE + mark.created() + "\n");
        writer.write("-- " + VERSION + t10Version + "\n");
    }

    /** The set this export belongs to — null when its header does not say it whole. */
    public @Nullable SetMark mark() {
        return setId == null || installationId == null || created == null ? null
                : new SetMark(setId, installationId, created);
    }

    /**
     * Checks that this is an export of {@code store}, of a set, suiting {@code engine} — T10 never
     * guesses what a file leaves out.
     *
     * @param engine the engine the database it is written into runs on, null when not known yet
     * @throws IllegalStateException with the reason, if it is not
     */
    void require(DbStore store, @Nullable DbEngine engine) {
        if (this.store == null) {
            throw new IllegalStateException("[T10] File refused: it does not say which database it is (no « -- T10 "
                    + "base » line) — it is not a T10 data export.");
        }
        if (!this.store.equals(store.name())) {
            throw new IllegalStateException("[T10] File refused: it is an export of database '" + this.store
                    + "', not of database '" + store.name() + "'.");
        }
        if (engines == null) {
            throw new IllegalStateException("[T10] File refused: it does not say which engines it suits (no « -- T10 "
                    + "moteurs » line) — written by hand, or by an older T10. Export the set again from the "
                    + "DevCenter's « Current database system » screen.");
        }
        if (mark() == null) {
            throw new IllegalStateException("[T10] File refused: it does not say which set it belongs to (no « -- T10 "
                    + "jeu », « installation » or « date » line) — an export made before T10 0.0.145. Export the "
                    + "set again from the DevCenter's « Current database system » screen.");
        }
        if (engine != null && !engines.contains(engine)) {
            throw new IllegalStateException("[T10] File refused: it suits "
                    + engines.stream().map(DbEngine::token).collect(Collectors.joining(", "))
                    + " only, and database '" + store.name() + "' runs on " + engine.token() + " where it is written.");
        }
    }

    /** Collects the header from an export's comments, the first statement ending it. */
    static final class Reader {

        private String store;
        private Set<DbEngine> engines;
        private String setId;
        private String installationId;
        private Instant created;
        private String t10Version;

        /** One comment of the header — any other is ignored. */
        void accept(String comment) {
            if (comment.startsWith(BASE)) {
                store = value(comment, BASE);
            } else if (comment.startsWith(ENGINES)) {
                engines = DbEngine.parse(value(comment, ENGINES));
            } else if (comment.startsWith(SET)) {
                setId = value(comment, SET);
            } else if (comment.startsWith(INSTALLATION)) {
                installationId = value(comment, INSTALLATION);
            } else if (comment.startsWith(DATE)) {
                try {
                    created = Instant.parse(value(comment, DATE));
                } catch (DateTimeParseException e) {
                    throw new IllegalStateException("[T10] File refused: its date does not read (" + comment + ").", e);
                }
            } else if (comment.startsWith(VERSION)) {
                t10Version = value(comment, VERSION);
            }
        }

        ExportHeader header() {
            return new ExportHeader(store, engines == null ? null : Set.copyOf(engines), setId, installationId,
                    created, t10Version);
        }

        private static String value(String comment, String key) {
            String value = comment.substring(key.length()).strip();
            return value.isEmpty() ? null : value;
        }
    }

    /** The engines this header names, for the screens: "h2-postgres". */
    public String engineNames() {
        return engines == null || engines.isEmpty() ? "?" : DbEngine.names(EnumSet.copyOf(engines));
    }
}
