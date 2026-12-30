package com.projectt48.T10.db;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.exceptions.GlobalSettingRefusedException;
import com.projectt48.T10.exceptions.KeyServerException;
import com.projectt48.T10.exceptions.SecretRequiredException;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.ConfigChanges;
import com.projectt48.T10.functions.ConfigHistory;
import com.projectt48.T10.records.KeyServerSettings;
import com.projectt48.T10.internal.VaultProtectionState;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.io.OutputStream;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What acts on the databases of the whole installation, asked from a realm's screen: allowed only
 * from the default realm (AppContext#ownsGlobalSettings) — every call names the realm it comes from
 * and is refused otherwise (GlobalSettingRefusedException). The screens go through here; the
 * functions behind stay T10's own. Each action is recorded here, in the audit trail and the log —
 * never by the screen that asked.
 */
public final class InstallationActions {

    private InstallationActions() {
        // utility class
    }

    private static void require(String fromRealmId, String what) {
        AppContext.get().requireGlobalSettingsOwner(fromRealmId, what);
    }

    /**
     * The export of the three databases (T10Archive#write) — recorded, a failure included.
     *
     * @throws GlobalSettingRefusedException when fromRealmId is not the default realm
     */
    public static ExportHeader.SetMark export(String fromRealmId, ArchiveFormat format,
                                              Function<DbStore, DatabaseTransferService> transfers,
                                              char[] passphrase, OutputStream out) {
        require(fromRealmId, "Exporting the databases");
        ExportHeader.SetMark mark;
        try {
            mark = T10Archive.write(format, transfers, passphrase, out);
        } catch (RuntimeException e) {
            exportFailed(fromRealmId, e);
            throw e;
        }
        AdminAuditLogger.record(fromRealmId, "db.export.set", "set=" + mark.setId() + ", format=" + format);
        return mark;
    }

    /**
     * An export that failed after T10Archive wrote it — the download could not be sent: recorded.
     */
    public static void exportFailed(String fromRealmId, Exception e) {
        String failure = reasonOf(e);
        LogAPI.errorFor("T10", "InstallationActions", "[T10] Export of a set failed: " + failure, e);
        AdminAuditLogger.record(fromRealmId, "db.export.failed", failure);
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
     * Gives one file of the set (ImportSet#add) — recorded once read.
     *
     * @throws GlobalSettingRefusedException when fromRealmId is not the default realm
     */
    public static ImportSet.Entry addImportFile(String fromRealmId, ImportSet set, DbStore store, Path uploaded,
                                                String fileName, @Nullable char[] passphrase,
                                                DatabaseTransferService transfer) {
        require(fromRealmId, "Importing databases");
        ImportSet.Entry entry = set.add(store, uploaded, fileName, passphrase, transfer);
        AdminAuditLogger.record(fromRealmId, "db.structure.import.file", "store=" + store.id() + ", file="
                + fileName + ", set=" + entry.header().setId() + ", instance=" + entry.header().installationId()
                + ", rows=" + entry.rows());
        return entry;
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

    /** Arms a prepared move for the next start (StructureMoves#arm) — recorded with its backup. */
    public static void armMove(String fromRealmId, DbMove move, ArchiveFormat format, ExportHeader.SetMark backup) {
        require(fromRealmId, "Moving the databases");
        StructureMoves.arm(move);
        AdminAuditLogger.record(fromRealmId, "db.structure.move", describe(move) + ", format=" + format
                + ", backupSet=" + backup.setId());
    }

    /** Abandons a move before it was armed (StructureMoves#abandon) — recorded with why. */
    public static void abandonMove(String fromRealmId, Exception why) {
        require(fromRealmId, "Moving the databases");
        StructureMoves.abandon();
        String failure = reasonOf(why);
        LogAPI.errorFor("T10", "InstallationActions", "[T10] Move abandoned: " + failure, why);
        AdminAuditLogger.record(fromRealmId, "db.structure.abandon", failure);
    }

    /** Withdraws the move waiting for the next start (StructureMoves#cancelPending). */
    public static void cancelPendingMove(String fromRealmId) {
        require(fromRealmId, "Moving the databases");
        StructureMoves.cancelPending();
        AdminAuditLogger.record(fromRealmId, "db.structure.cancel", "");
    }

    /**
     * Clears the move refused at a start, and the deposit set aside with it (StructureMoves#clearRefusal).
     *
     * @throws GlobalSettingRefusedException when fromRealmId is not the default realm
     */
    public static void clearMoveRefusal(String fromRealmId) {
        require(fromRealmId, "Clearing a refused move");
        String reason = DbStructureStore.lastMoveRefusal().orElse("");
        StructureMoves.clearRefusal();
        AdminAuditLogger.record(fromRealmId, "db.structure.refusal.clear", reason);
    }

    /** Deletes the databases left behind by a move (LeftDatabases#deleteAll). */
    public static LeftDatabases.Outcome deleteLeftDatabases(String fromRealmId, DbStructure current) {
        require(fromRealmId, "Deleting the databases left behind");
        LeftDatabases.Outcome outcome = LeftDatabases.deleteAll(current);
        AdminAuditLogger.record(fromRealmId, outcome.refused() ? "db.left.refused" : "db.left.delete",
                "deleted=" + outcome.deleted().size() + ", failed=" + outcome.failed().size()
                        + ", forgotten=" + outcome.forgotten().size() + ", blocking=" + outcome.blocking().size());
        return outcome;
    }

    /** Forgets a database left behind without deleting it (LeftDatabases#forget). */
    public static void forgetLeftDatabase(String fromRealmId, String id) {
        require(fromRealmId, "Forgetting a database left behind");
        String what = LeftDatabases.listed().stream().filter(left -> left.id().equals(id))
                .map(left -> left.storeName() + " — " + left.place()).findFirst().orElse(id);
        LeftDatabases.forget(id);
        AdminAuditLogger.record(fromRealmId, "db.left.forget", what);
    }

    /** Turns the repair of lost secrets on or off (LostSecretRepair#set). */
    public static void setLostSecretRepair(String fromRealmId, boolean enabled) {
        require(fromRealmId, "Changing the lost secret repair");
        boolean before = LostSecretRepair.enabled();
        LostSecretRepair.set(enabled);
        ConfigHistory.recordInstallation(ConfigChanges.of().field("lostSecretRepair", before, LostSecretRepair.enabled()));
    }

    // ===== The key server and the protection of the vault (VaultProtection) =====

    private static VaultProtection protection() {
        return AppContext.get().getDatabases().vault().vaultProtection();
    }

    /** Where the protection of the vault stands. */
    public static VaultProtectionState vaultProtection(String fromRealmId) {
        require(fromRealmId, "Looking at the protection of the vault");
        return protection().state();
    }

    /** The key server recorded, its secret left out — empty when none is. */
    public static Optional<KeyServerSettings> keyServer(String fromRealmId) {
        require(fromRealmId, "Looking at the key server");
        return KeyServerStore.read().map(settings -> settings.withSecret(null));
    }

    /**
     * Tries a key server on random bytes; nothing is recorded.
     *
     * @param settings a null secret stands for the one recorded
     * @throws KeyServerException with why it does not serve T10
     */
    public static void tryKeyServer(String fromRealmId, KeyServerSettings settings) {
        require(fromRealmId, "Trying a key server");
        VaultProtection.tryServer(withKnownSecret(settings));
    }

    /**
     * Records the key server once it served, and has it seal the vault's key when there is one.
     *
     * @param settings a null secret stands for the one recorded
     * @throws KeyServerException with why it does not serve T10: nothing is recorded
     */
    public static void setKeyServer(String fromRealmId, KeyServerSettings settings) {
        require(fromRealmId, "Changing the key server");
        String before = describeKeyServer();
        protection().changeServer(withKnownSecret(settings));
        ConfigHistory.recordInstallation(ConfigChanges.of().field("keyServer", before, describeKeyServer()));
        // The history sees the address and the names only: a secret changed alone shows here.
        AdminAuditLogger.record(fromRealmId, "vault.keyserver.set", describeKeyServer());
    }

    private static KeyServerSettings withKnownSecret(KeyServerSettings settings) {
        if (settings.secret() != null && !settings.secret().isBlank()) {
            return settings;
        }
        KeyServerSettings recorded = KeyServerStore.read().orElse(null);
        if (recorded != null && recorded.secret() != null && !recorded.endpoint().equals(settings.endpoint())) {
            throw new SecretRequiredException("[T10] The key server's address changed: its secret is asked again.");
        }
        return settings.withSecret(recorded == null ? null : recorded.secret());
    }

    private static String describeKeyServer() {
        return KeyServerStore.read().map(one -> one.endpoint() + ", application=" + one.application() + ", zone="
                + one.zone()).orElse("");
    }

    /** Forgets the key server — refused while it protects anything. */
    public static void removeKeyServer(String fromRealmId) {
        require(fromRealmId, "Removing the key server");
        String before = describeKeyServer();
        protection().removeServer();
        ConfigHistory.recordInstallation(ConfigChanges.of().field("keyServer", before, ""));
        AdminAuditLogger.record(fromRealmId, "vault.keyserver.remove", before);
    }

    /**
     * Makes a key for the vault and the recovery code that opens it without the key server, to turn the
     * protection on or to renew the key. The code is given this once; nothing changes before
     * {@link #confirmVaultKey}.
     */
    public static VaultProtection.Prepared prepareVaultKey(String fromRealmId) {
        require(fromRealmId, "Protecting the vault");
        return protection().prepare();
    }

    /** The recovery code was noted: the key prepared seals the vault from now on. */
    public static void confirmVaultKey(String fromRealmId, String id) {
        require(fromRealmId, "Protecting the vault");
        boolean renewed = protection().state().active();
        protection().confirm(id);
        AdminAuditLogger.record(fromRealmId, renewed ? "vault.protection.renew" : "vault.protection.on", "key=" + id);
    }

    /** Forgets a key prepared whose code was not noted. */
    public static void abandonVaultKey(String fromRealmId) {
        require(fromRealmId, "Protecting the vault");
        protection().abandon();
    }

    /** Puts the vault's entries back in clear — refused while its key is not open. */
    public static void turnOffVaultProtection(String fromRealmId) {
        require(fromRealmId, "Turning off the protection of the vault");
        protection().turnOff();
        AdminAuditLogger.record(fromRealmId, "vault.protection.off", "");
    }

    /**
     * Opens the vault with its recovery code, without the key server.
     *
     * @return whether the code is right; a wrong one is recorded too
     */
    public static boolean recoverVault(String fromRealmId, String code) {
        require(fromRealmId, "Opening the vault with its recovery code");
        boolean opened = protection().recover(code);
        AdminAuditLogger.record(fromRealmId, opened ? "vault.protection.recover" : "vault.protection.recover.refused", "");
        return opened;
    }

    private static String describe(DbMove move) {
        return move.moved().stream()
                .map(store -> store.id() + "=" + move.get(store).content() + "@" + move.get(store).place())
                .collect(Collectors.joining(", ", "moved=[", "]"))
                + ", instance=" + move.installationId() + ", validatedOn=" + move.validatedOn()
                + (move.importSet() != null ? ", set=" + move.importSet() : "")
                + (move.takesOther() ? ", takesOther" : "");
    }

    private static String reasonOf(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }
}
