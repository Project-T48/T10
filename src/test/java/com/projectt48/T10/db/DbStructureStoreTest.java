package com.projectt48.T10.db;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.records.DbConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static com.projectt48.T10.functions.T10Instance.getPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The files the structure lives in: read back as written, passwords never in clear, the structure a
 * move replaces kept until its start succeeds, a refused move set aside with its reason.
 */
@Tag("platform")
class DbStructureStoreTest {

    private static final String PASSWORD = "mot-de-passe-en-clair";
    private static final DbConfig POSTGRES = DbConfig.remote(DatabaseType.POSTGRESQL_REMOTE,
            "db.test", 5432, "t10", PASSWORD, 2, 10, 30_000L);

    private StructureFiles before;

    @BeforeEach
    void noStructure() {
        before = StructureFiles.setAside();
    }

    @AfterEach
    void structureBack() {
        before.putBack();
    }

    private static DbStructure mixed() {
        return new DbStructure(DbPlace.internal(POSTGRES, DbPlace.Origin.SCREEN).withSeal("sceau-comptes"),
                DbPlace.supplied(), DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.DEFAULT));
    }

    private static DbMove moveOfAccounts() {
        return new DbMove(new DbMove.StoreMove(DbPlace.internal(POSTGRES, DbPlace.Origin.SCREEN), DbMove.Content.KEEP),
                null, null, "installation-a", "installation-a", null, false, 1_000L);
    }

    @Test
    @DisplayName("Nothing recorded before the first start")
    void nothingBeforeTheFirstStart() {
        assertTrue(DbStructureStore.recorded().isEmpty());
        assertTrue(DbStructureStore.pendingMove().isEmpty());
        assertTrue(DbStructureStore.lastMoveRefusal().isEmpty());
    }

    @Test
    @DisplayName("A mixed structure reads back as written, its passwords sealed on disk")
    void structureReadsBackPasswordSealed() throws IOException {
        DbStructure structure = mixed();

        DbStructureStore.record(structure);

        assertEquals(structure, DbStructureStore.recorded().orElseThrow());
        String onDisk = Files.readString(StructureFiles.structureFile(), StandardCharsets.UTF_8);
        assertFalse(onDisk.contains(PASSWORD), "In clear on disk: " + onDisk);
        assertTrue(onDisk.contains("SUPPLIED"), onDisk);
    }

    @Test
    @DisplayName("A target without connection parameters reads back with none, not null")
    void missingParametersReadBackEmpty() throws IOException {
        DbStructureStore.record(mixed());
        String onDisk = Files.readString(StructureFiles.structureFile(), StandardCharsets.UTF_8);
        String withoutParameters = onDisk.replaceAll("\\s*<entry key=\"parameters\"/>", "");
        assertFalse(withoutParameters.contains("parameters"), withoutParameters);
        Files.writeString(StructureFiles.structureFile(), withoutParameters, StandardCharsets.UTF_8);

        assertEquals(Map.of(), DbStructureStore.recorded().orElseThrow().accounts().config().parameters());
    }

    @Test
    @DisplayName("A file edited by hand to a target T10 refuses, or that does not read, is refused — never guessed at")
    void handEditedFileIsRefused() throws IOException {
        DbStructureStore.record(mixed());
        String onDisk = Files.readString(StructureFiles.structureFile(), StandardCharsets.UTF_8);
        Files.writeString(StructureFiles.structureFile(), onDisk.replace("db.test", "db test;drop"), StandardCharsets.UTF_8);

        IllegalStateException refused = assertThrows(IllegalStateException.class, DbStructureStore::recorded);
        assertTrue(refused.getMessage().contains("changed by hand"), refused.getMessage());

        Files.writeString(StructureFiles.structureFile(), "{ pas du json", StandardCharsets.UTF_8);
        refused = assertThrows(IllegalStateException.class, DbStructureStore::recorded);
        assertTrue(refused.getMessage().contains("unreadable"), refused.getMessage());
    }

    @Test
    @DisplayName("The structure a move replaces is kept until its start succeeds, and put back if it does not")
    void previousStructureComesBack() {
        DbStructure before = mixed();
        DbStructure after = before.with(T10Databases.VAULT, DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.SCREEN));
        DbStructureStore.record(before);

        DbStructureStore.keepPrevious(before);
        DbStructureStore.record(after);
        assertTrue(DbStructureStore.hasPrevious());
        assertEquals(after, DbStructureStore.recorded().orElseThrow());

        DbStructureStore.restorePrevious();
        assertFalse(DbStructureStore.hasPrevious());
        assertEquals(before, DbStructureStore.recorded().orElseThrow());

        DbStructureStore.keepPrevious(before);
        DbStructureStore.forgetPrevious();
        assertFalse(DbStructureStore.hasPrevious());
    }

    @Test
    @DisplayName("A move waits sealed, is set aside with its reason, and a new one forgets the refusal")
    void moveWaitsThenIsSetAside() throws IOException {
        DbMove move = moveOfAccounts();

        DbStructureStore.saveMove(move);
        assertEquals(move, DbStructureStore.pendingMove().orElseThrow());
        assertFalse(Files.readString(StructureFiles.moveFile(), StandardCharsets.UTF_8).contains(PASSWORD));

        DbStructureStore.setMoveAside("raison du refus");
        assertTrue(DbStructureStore.pendingMove().isEmpty(), "Set aside, never retried");
        assertEquals("raison du refus", DbStructureStore.lastMoveRefusal().orElseThrow());

        DbStructureStore.saveMove(move);
        assertTrue(DbStructureStore.lastMoveRefusal().isEmpty(), "The refusal of an older move says nothing of this one");

        DbStructureStore.cancelMove();
        assertTrue(DbStructureStore.pendingMove().isEmpty());
    }

    @Test
    @DisplayName("A refused move blocks the next one until cleared, its deposit set aside going with it")
    void refusalBlocksUntilCleared() throws IOException {
        Path deposits = Path.of(getPath(CommonDir.dbRestorePending, null));
        Files.createDirectories(deposits);
        Files.writeString(deposits.resolve("accounts.sql"), "-- dépôt", StandardCharsets.UTF_8);
        try {
            DbStructureStore.saveMove(moveOfAccounts());
            DbStructureStore.setMoveAside("raison du refus");
            PendingRestore.setAside("raison du refus");
            assertTrue(Files.isRegularFile(deposits.resolve("refused").resolve("accounts.sql")));

            IllegalStateException blocked = assertThrows(IllegalStateException.class, StructureMoves::requireNoRefusal);
            assertTrue(blocked.getMessage().contains("clear"), blocked.getMessage());
            assertThrows(IllegalStateException.class,
                    () -> StructureMoves.prepare(null, moveOfAccounts(), null, null, null, null),
                    "Nothing is archived nor deposited while a refusal stands");

            StructureMoves.clearRefusal();
            assertTrue(DbStructureStore.lastMoveRefusal().isEmpty());
            assertFalse(Files.exists(deposits.resolve("refused")), "The deposit set aside goes with the refusal");
            StructureMoves.requireNoRefusal();
        } finally {
            PendingRestore.cancel();
        }
    }

    @Test
    @DisplayName("The sweep forgets a refused move once the delay has passed, not before")
    void sweepForgetsAnOldRefusal() {
        DbStructureStore.setMoveAside("raison du refus");
        long refusedAt = DbStructureStore.refusedAt().orElseThrow().toEpochMilli();
        long hour = 3_600_000L;

        assertFalse(StructureMoves.forgetExpiredRefusal(hour, refusedAt + hour - 1));
        assertTrue(DbStructureStore.lastMoveRefusal().isPresent(), "Still there before the delay");

        assertTrue(StructureMoves.forgetExpiredRefusal(hour, refusedAt + hour + 1));
        assertTrue(DbStructureStore.lastMoveRefusal().isEmpty());
        assertFalse(StructureMoves.forgetExpiredRefusal(hour, refusedAt + 2 * hour), "Nothing left to forget");
    }

    @Test
    @DisplayName("A move never puts a database on the application's pool, and moves at least one")
    void moveShape() {
        assertThrows(IllegalArgumentException.class,
                () -> new DbMove.StoreMove(DbPlace.supplied(), DbMove.Content.KEEP));
        assertThrows(IllegalArgumentException.class, () -> new DbMove(null, null, null, "x", "x", null, false, 0L));
    }

    @Test
    @DisplayName("An import takes the three databases and names its set; another instance's are taken, the three together")
    void importAndOtherInstanceShape() {
        DbMove.StoreMove imported = new DbMove.StoreMove(DbPlace.internal(POSTGRES, DbPlace.Origin.SCREEN), DbMove.Content.IMPORT);
        DbMove.StoreMove kept = new DbMove.StoreMove(DbPlace.internal(POSTGRES, DbPlace.Origin.SCREEN), DbMove.Content.KEEP);

        assertThrows(IllegalArgumentException.class,
                () -> new DbMove(imported, null, null, "shop", "shop", "set-1", false, 0L), "One database imported");
        assertThrows(IllegalArgumentException.class,
                () -> new DbMove(imported, imported, imported, "shop", "shop", null, false, 0L), "An import without its set");
        assertThrows(IllegalArgumentException.class,
                () -> new DbMove(kept, null, null, "shop", "shop", "set-1", false, 0L), "A set without an import");
        assertThrows(IllegalArgumentException.class,
                () -> new DbMove(kept, null, null, "shop", "shop", null, true, 0L), "Nothing taken from another instance");
        assertThrows(IllegalArgumentException.class,
                () -> new DbMove(kept, kept, kept, "other", "shop", null, false, 0L), "Another instance's, not chosen");
        assertThrows(IllegalArgumentException.class,
                () -> new DbMove(kept, null, null, "other", "shop", null, true, 0L), "Another instance's, one only");

        assertEquals(3, new DbMove(imported, imported, imported, "shop", "shop", "set-1", true, 0L).imports().size());
        assertTrue(new DbMove(kept, kept, kept, "other", "shop", null, true, 0L).takesOther());
    }
}
