package com.projectt48.T10.view.part;

import com.projectt48.T10.db.DbIdentity;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.DbPlace;
import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.db.DbMove;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.vaadinUi.components.feedback.Callout;
import com.projectt48.vaadinUi.components.feedback.Tone;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * How a database's place reads on the structure screens (docs/PLAN-STRUCTURE-BASES.md): what it is,
 * where, who reaches it, the engine, and who decided it — one fact a line, never a password.
 */
final class DbPlaceText {

    private final Function<String, String> translate;

    DbPlaceText(Function<String, String> translate) {
        this.translate = translate;
    }

    /** The translation key naming one of T10's databases: T10DataBaseStoreAccounts… */
    static String labelKey(DbStore store) {
        return "T10DataBaseStore" + Character.toUpperCase(store.name().charAt(0)) + store.name().substring(1);
    }

    String label(DbStore store) {
        return translate.apply(labelKey(store));
    }

    /** A callout whose message keeps its lines. */
    static Callout callout(Tone tone, @Nullable String title, String message) {
        Callout callout = Callout.builder(tone, message).title(title).build();
        callout.getElement().getStyle().set("white-space", "pre-line");
        return callout;
    }

    /**
     * The place in force, with the database open there.
     *
     * @param open the database as this start opened it — what a supplied pool and the engine are read from
     */
    String describe(DbStore store, DbPlace place, @Nullable DbManager open) {
        List<String> lines = new ArrayList<>();
        lines.add(line("T10DbPlaceKind", kind(place)));
        if (place.isSupplied()) {
            try {
                Optional<DbIdentity> identity = open == null ? Optional.empty() : open.identity();
                identity.ifPresent(found -> {
                    lines.add(line("T10DbPlaceServer", found.server()));
                    if (!found.database().isBlank()) {
                        lines.add(line("T10DataBaseNameLabel", found.database()));
                    }
                    if (found.schema() != null) {
                        lines.add(line("T10DataBaseSchemaLabel", found.schema()));
                    }
                    lines.add(line("T10DataBaseUserLabel", found.user()));
                });
            } catch (RuntimeException unreachable) {
                lines.add(translate.apply("T10DbPlaceUnreachable") + " " + unreachable.getMessage());
            }
        } else {
            lines.addAll(target(store, place.config()));
        }
        if (open != null) {
            try {
                lines.add(line("T10DbPlaceEngine", open.engineDescription()));
            } catch (RuntimeException unreachable) {
                lines.add(translate.apply("T10DbPlaceUnreachable") + " " + unreachable.getMessage());
            }
        }
        lines.add(line("T10DbPlaceOrigin", origin(place)));
        return String.join("\n", lines);
    }

    /** Where a target is, as T10 will open it — its defaults applied. */
    List<String> target(DbStore store, DbConfig config) {
        List<String> lines = new ArrayList<>();
        switch (config.type()) {
            case H2_LOCAL -> {
                // Its own file in T10's data folder: the kind says it all.
            }
            case H2_REMOTE, POSTGRESQL_REMOTE -> {
                lines.add(line("T10DbPlaceServer", config.host() + ":" + config.port()));
                lines.add(line("T10DataBaseNameLabel", DbManager.databaseOf(store, config)));
                lines.add(line("T10DataBaseSchemaLabel", String.valueOf(DbManager.schemaOf(store, config))));
                lines.add(line("T10DataBaseUserLabel", String.valueOf(config.user())));
            }
        }
        return lines;
    }

    /** One line naming a target, for the summary. */
    String shortTarget(DbStore store, DbConfig config) {
        return switch (config.type()) {
            case H2_LOCAL -> translate.apply("T10DbPlaceLocalFile");
            case H2_REMOTE, POSTGRESQL_REMOTE -> kindOf(config) + " " + config.host() + ":" + config.port() + "/"
                    + DbManager.databaseOf(store, config) + " (" + translate.apply("T10DataBaseSchemaLabel") + " "
                    + DbManager.schemaOf(store, config) + ", " + config.user() + ")";
        };
    }

    /** The same for a place, which may be the application's pool. */
    String shortPlace(DbStore store, DbPlace place) {
        return place.isSupplied() ? translate.apply("T10DbPlaceSupplied") : shortTarget(store, place.config());
    }

    String content(DbMove.Content content) {
        return translate.apply(switch (content) {
            case KEEP -> "T10DbStructureContentKeep";
            case IMPORT -> "T10DbStructureContentImport";
            case EMPTY -> "T10DbStructureContentEmpty";
        });
    }

    private String kind(DbPlace place) {
        return place.isSupplied() ? translate.apply("T10DbPlaceSupplied") : kindOf(place.config());
    }

    private String kindOf(DbConfig config) {
        return translate.apply(switch (config.type()) {
            case H2_LOCAL -> "T10DbPlaceLocalFile";
            case H2_REMOTE -> "T10DbPlaceH2Server";
            case POSTGRESQL_REMOTE -> "T10DbPlacePostgres";
        });
    }

    private String origin(DbPlace place) {
        if (place.isSupplied()) {
            return translate.apply("T10DbPlaceOriginSupplied");
        }
        return translate.apply(switch (place.origin()) {
            case DEFAULT -> "T10DbPlaceOriginDefault";
            case HOST -> "T10DbPlaceOriginHost";
            case SCREEN -> "T10DbPlaceOriginScreen";
        });
    }

    private String line(String labelKey, String value) {
        return translate.apply(labelKey) + " : " + value;
    }
}
