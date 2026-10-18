package com.projectt48.T10.db;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.functions.DbTargetRules;
import com.projectt48.T10.functions.FilePermissions;
import com.projectt48.T10.functions.LocalFiles;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.logFacility.LogAPI;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static com.projectt48.T10.functions.I18n.getPath;

/**
 * The files the structure lives in, on the application's machine (docs/PLAN-STRUCTURE-BASES.md): the
 * structure in force, the move waiting for the next start, and the one set aside at the last. The
 * passwords they hold are sealed by the master key (SecretCipher).
 */
public final class DbStructureStore {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String STRUCTURE = "structure.json";
    /** The structure a move replaced, kept until the start that applies it has succeeded. */
    private static final String PREVIOUS = "structure.previous.json";
    private static final String MOVE = "move.json";
    /** What moves left behind, until deleted from the screen (LeftDatabases). */
    private static final String LEFT = "left.json";
    private static final String REFUSED_DIR = "refused";
    private static final String REFUSED_REASON = "raison.txt";

    private DbStructureStore() {
        // utility class
    }

    private static Path structureDir() {
        return Path.of(getPath(CommonDir.dbConf, null));
    }

    /** The recorded structure's file — named in a refusal that asks for it to go. */
    static Path structureFile() {
        return structureDir().resolve(STRUCTURE);
    }

    private static Path moveDir() {
        return Path.of(getPath(CommonDir.dbTargetConf, null));
    }

    /**
     * The structure in force, its passwords in clear for the connections — empty before the first
     * start has recorded one.
     *
     * @throws IllegalStateException if the file does not read, or holds a target T10 refuses
     */
    public static synchronized Optional<DbStructure> recorded() {
        return read(structureDir().resolve(STRUCTURE), DbStructure.class).map(DbStructureStore::unsealed);
    }

    /**
     * Records the structure in force — written whole or not at all.
     *
     * @throws IllegalStateException if it cannot be written
     */
    public static synchronized void record(DbStructure structure) {
        write(structureDir().resolve(STRUCTURE), sealed(structure));
    }

    /** Keeps the structure a move is about to replace, until the start that applies it succeeds. */
    static synchronized void keepPrevious(DbStructure previous) {
        write(structureDir().resolve(PREVIOUS), sealed(previous));
    }

    /** Whether a move's start left the structure it replaced behind — it did not complete. */
    static synchronized boolean hasPrevious() {
        return Files.isRegularFile(structureDir().resolve(PREVIOUS));
    }

    /**
     * The move failed at the start that applied it: the structure it replaced is in force again, for
     * the next start.
     */
    static synchronized void restorePrevious() {
        Path previous = structureDir().resolve(PREVIOUS);
        if (!Files.isRegularFile(previous)) {
            return;
        }
        try {
            Files.move(previous, structureDir().resolve(STRUCTURE), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] The structure before the move could not be put back: "
                    + e.getMessage() + " Rename " + previous + " to " + STRUCTURE + " before the next start.", e);
        }
    }

    /** The start that applied a move succeeded: the structure it replaced is no longer needed. */
    static synchronized void forgetPrevious() {
        deleteQuietly(structureDir().resolve(PREVIOUS));
    }

    /** The move validated from the screen and waiting for the next start — empty when none. */
    public static synchronized Optional<DbMove> pendingMove() {
        return read(moveDir().resolve(MOVE), DbMove.class).map(move -> move.withStoreMoves(DbStructureStore::unsealed));
    }

    /**
     * Saves the move for the next start, its passwords sealed — replacing one that waited, and
     * forgetting the refusal of an older one.
     */
    public static synchronized void saveMove(DbMove move) {
        Path dir = moveDir();
        deleteTree(dir.resolve(REFUSED_DIR));
        write(dir.resolve(MOVE), move.withStoreMoves(DbStructureStore::sealed));
    }

    /** Withdraws the move that waited, and forgets a refused one. */
    public static synchronized void cancelMove() {
        deleteQuietly(moveDir().resolve(MOVE));
        deleteTree(moveDir().resolve(REFUSED_DIR));
    }

    /** The move that waited no longer applies: set aside beside its reason, never retried. */
    static synchronized void setMoveAside(String reason) {
        Path dir = moveDir();
        Path refused = dir.resolve(REFUSED_DIR);
        try {
            deleteTree(refused);
            Files.createDirectories(refused);
            FilePermissions.restrictToOwner(refused);
            Path move = dir.resolve(MOVE);
            if (Files.isRegularFile(move)) {
                Files.move(move, refused.resolve(MOVE), StandardCopyOption.REPLACE_EXISTING);
            }
            Files.writeString(refused.resolve(REFUSED_REASON), reason, StandardCharsets.UTF_8);
        } catch (IOException e) {
            // Not set aside: removed, rather than replayed at every start.
            LogAPI.error("DbStructureStore", "[T10] Refused move not set aside, deleted: " + e.getMessage(), e);
            deleteQuietly(dir.resolve(MOVE));
        }
    }

    /** Why the last move was refused, at the start that tried it — empty when none was. */
    public static synchronized Optional<String> lastMoveRefusal() {
        Path reason = refusalReason();
        try {
            return Files.isRegularFile(reason)
                    ? Optional.of(Files.readString(reason, StandardCharsets.UTF_8))
                    : Optional.empty();
        } catch (IOException e) {
            return Optional.of(e.getMessage());
        }
    }

    /** When the last move was refused — empty when none was. */
    public static synchronized Optional<Instant> refusedAt() {
        Path reason = refusalReason();
        if (!Files.isRegularFile(reason)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Files.getLastModifiedTime(reason).toInstant());
        } catch (IOException e) {
            return Optional.of(Instant.now());
        }
    }

    /** Forgets the refused move and the deposit set aside with it: a new move may be prepared. */
    public static synchronized void forgetRefusal() {
        deleteTree(moveDir().resolve(REFUSED_DIR));
        PendingRestore.forgetRefused();
    }

    private static Path refusalReason() {
        return moveDir().resolve(REFUSED_DIR).resolve(REFUSED_REASON);
    }

    /** The databases moves left behind, their passwords in clear — empty when none. */
    static synchronized List<LeftDatabases.Left> left() {
        return read(structureDir().resolve(LEFT), LeftDatabases.Left[].class)
                .map(left -> Arrays.stream(left)
                        .map(one -> new LeftDatabases.Left(one.id(), one.storeName(), unsealed(one.place()), one.leftAt()))
                        .toList())
                .orElse(List.of());
    }

    /** Records them, their passwords sealed — the file removed when none is left. */
    static synchronized void recordLeft(List<LeftDatabases.Left> left) {
        Path file = structureDir().resolve(LEFT);
        if (left.isEmpty()) {
            deleteQuietly(file);
            return;
        }
        write(file, left.stream()
                .map(one -> new LeftDatabases.Left(one.id(), one.storeName(), sealed(one.place()), one.leftAt()))
                .toArray(LeftDatabases.Left[]::new));
    }

    // ===== Passwords =====

    private static DbStructure sealed(DbStructure structure) {
        return map(structure, DbStructureStore::sealed);
    }

    private static DbStructure unsealed(DbStructure structure) {
        return map(structure, DbStructureStore::unsealed);
    }

    private static DbStructure map(DbStructure structure, UnaryOperator<DbPlace> operator) {
        return new DbStructure(operator.apply(structure.accounts()), operator.apply(structure.vault()),
                operator.apply(structure.configuration()));
    }

    private static DbMove.StoreMove sealed(DbMove.StoreMove move) {
        return new DbMove.StoreMove(sealed(move.place()), move.content());
    }

    private static DbMove.StoreMove unsealed(DbMove.StoreMove move) {
        return new DbMove.StoreMove(unsealed(move.place()), move.content());
    }

    private static DbPlace sealed(DbPlace place) {
        DbConfig config = place.config();
        return config == null ? place : place.withConfig(config.withPassword(SecretCipher.seal(config.password())));
    }

    /** In clear, and checked as a target T10 accepts — a file edited by hand is not trusted more. */
    private static DbPlace unsealed(DbPlace place) {
        DbConfig config = place.config();
        if (config == null) {
            return place;
        }
        DbConfig clear = config.withPassword(SecretCipher.unseal(config.password()));
        try {
            DbTargetRules.requireAllowed(clear);
        } catch (IllegalArgumentException refused) {
            throw new IllegalStateException(refused.getMessage() + " Target of the structure refused: the file "
                    + STRUCTURE + " or " + MOVE + " was changed by hand.", refused);
        }
        return place.withConfig(clear);
    }

    // ===== Files =====

    private static <T> Optional<T> read(Path file, Class<T> type) {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            T value = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), type);
            if (value == null) {
                throw new JsonParseException("empty file");
            }
            return Optional.of(value);
        } catch (IOException | JsonParseException | IllegalArgumentException | NullPointerException e) {
            throw new IllegalStateException("[T10] " + file + " unreadable: " + e.getMessage()
                    + ". T10 does not guess where its databases are: put the file back as it was.", e);
        }
    }

    private static void write(Path file, Object value) {
        try {
            LocalFiles.writeTextAtomically(file, GSON.toJson(value));
        } catch (IOException e) {
            throw new IllegalStateException("[T10] " + file + " could not be written: " + e.getMessage(), e);
        }
    }

    private static void deleteTree(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            LogAPI.warn("DbStructureStore", "[T10] Incomplete deletion of " + root + ": " + e.getMessage());
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            LogAPI.warn("DbStructureStore", "[T10] " + path + " not deleted: " + e.getMessage());
        }
    }
}
