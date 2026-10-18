package com.projectt48.T10.db;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.exceptions.GlobalSettingRefusedException;
import jakarta.annotation.Nullable;

import java.io.OutputStream;
import java.util.function.Function;

/**
 * What acts on the databases of the whole installation, asked from a realm's screen: allowed only
 * from the default realm (AppContext#ownsGlobalSettings) — every call names the realm it comes from
 * and is refused otherwise (GlobalSettingRefusedException). The screens go through here; the
 * functions behind stay T10's own.
 */
public final class InstallationActions {

    private InstallationActions() {
        // utility class
    }

    private static void require(String fromRealmId, String what) {
        AppContext.get().requireGlobalSettingsOwner(fromRealmId, what);
    }

    /**
     * The export of the three databases (T10Archive#write).
     *
     * @throws GlobalSettingRefusedException when fromRealmId is not the default realm
     */
    public static ExportHeader.SetMark export(String fromRealmId, ArchiveFormat format,
                                              Function<DbStore, DatabaseTransferService> transfers,
                                              char[] passphrase, OutputStream out) {
        require(fromRealmId, "Exporting the databases");
        return T10Archive.write(format, transfers, passphrase, out);
    }

    /**
     * A set of files to import (ImportSet#create).
     *
     * @throws GlobalSettingRefusedException when fromRealmId is not the default realm
     */
    public static ImportSet openImport(String fromRealmId) {
        require(fromRealmId, "Importing databases");
        StructureMoves.requireNoRefusal();
        return ImportSet.create();
    }

    /**
     * Clears the move refused at a start, and the deposit set aside with it (StructureMoves#clearRefusal).
     *
     * @throws GlobalSettingRefusedException when fromRealmId is not the default realm
     */
    public static void clearMoveRefusal(String fromRealmId) {
        require(fromRealmId, "Clearing a refused move");
        StructureMoves.clearRefusal();
    }

    /**
     * Prepares a move of the databases (StructureMoves#prepare).
     *
     * @throws GlobalSettingRefusedException when fromRealmId is not the default realm
     */
    public static ExportHeader.SetMark prepareMove(String fromRealmId,
                                                   Function<DbStore, DatabaseTransferService> transfers,
                                                   DbMove move, @Nullable ImportSet set, ArchiveFormat format,
                                                   char[] passphrase, OutputStream out) {
        require(fromRealmId, "Moving the databases");
        return StructureMoves.prepare(transfers, move, set, format, passphrase, out);
    }

    /** Arms a prepared move for the next start (StructureMoves#arm). */
    public static void armMove(String fromRealmId, DbMove move) {
        require(fromRealmId, "Moving the databases");
        StructureMoves.arm(move);
    }

    /** Abandons a move before it was armed (StructureMoves#abandon). */
    public static void abandonMove(String fromRealmId) {
        require(fromRealmId, "Moving the databases");
        StructureMoves.abandon();
    }

    /** Withdraws the move waiting for the next start (StructureMoves#cancelPending). */
    public static void cancelPendingMove(String fromRealmId) {
        require(fromRealmId, "Moving the databases");
        StructureMoves.cancelPending();
    }

    /** Deletes the databases left behind by a move (LeftDatabases#deleteAll). */
    public static LeftDatabases.Outcome deleteLeftDatabases(String fromRealmId, DbStructure current) {
        require(fromRealmId, "Deleting the databases left behind");
        return LeftDatabases.deleteAll(current);
    }

    /** Forgets a database left behind without deleting it (LeftDatabases#forget). */
    public static void forgetLeftDatabase(String fromRealmId, String id) {
        require(fromRealmId, "Forgetting a database left behind");
        LeftDatabases.forget(id);
    }

    /** Turns the repair of lost secrets on or off (LostSecretRepair#set). */
    public static void setLostSecretRepair(String fromRealmId, boolean enabled) {
        require(fromRealmId, "Changing the lost secret repair");
        LostSecretRepair.set(enabled);
    }
}
