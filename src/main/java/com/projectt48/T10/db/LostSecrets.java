package com.projectt48.T10.db;

import com.projectt48.T10.internal.SecretState;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.functions.PeriodicTask;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.queryList;

/**
 * The rows that name a vault entry the vault does not have (T10Databases#VAULT_REFERENCES) — the
 * other side of VaultOrphanSweep. Never left to throw: such a secret reads as lost
 * (GlobalEncryptCipher#read, SecretState), and lost always refuses — a password, a second factor, a
 * provider; a captcha falls back to ALTCHA (AltchaStandIn).
 *
 * <p>Always found and shown; repaired only when the developer turned it on (LostSecretRepair):
 * the account, the provider, the captcha keep their row and receive SecretState#MARKER, a rescue
 * key, a trusted device, an API token, a request waiting go. Final either way — the vault put back
 * afterwards brings nothing back to a row repaired.
 */
public final class LostSecrets {

    private static final long INTERVAL_MINUTES = 60;

    /** What the system account is called in the administrators' audit. */
    static final String AUDIT_ACTOR = "T10";

    /**
     * A row naming an entry the vault does not have — or carrying the marker already.
     *
     * @param who the account, provider or request the row is about; null for a realm's captcha
     * @param marked the row carries SecretState#MARKER: repaired already, waiting for a new secret
     */
    public record Found(VaultReference reference, String realmId, @Nullable String who, String value,
                        boolean marked) {

        /** The row, as two passes recognise it. */
        String key() {
            return reference.table() + "." + reference.column() + "=" + value;
        }
    }

    /** The rows one pass repaired. */
    public record Result(int marked, int deleted) {
        public int total() {
            return marked + deleted;
        }
    }

    /** What the previous pass found lost: repaired if this one finds it so again. */
    private Set<String> suspects = Set.of();

    /**
     * Starts the passes once per JVM — once the host's databases are known
     * (AppLifecycleObserver#databasesKnown) — after recording what the application's code chose, if
     * nothing was recorded yet.
     */
    public static void start(Supplier<T10Databases> databases, @Nullable Boolean seed) {
        if (seed != null && LostSecretRepair.seed(seed)) {
            LogAPI.infoFor("T10", "LostSecrets", "[T10] Lost secret repair " + (seed ? "on" : "off")
                    + ", as the application's code gives it; from now on, the DevCenter decides.");
        }
        LostSecrets repair = new LostSecrets();
        PeriodicTask.every("t10-lost-secret-repair", INTERVAL_MINUTES, INTERVAL_MINUTES, TimeUnit.MINUTES,
                () -> {
                    Result result = repair.pass(databases.get());
                    if (result.total() > 0) {
                        LogAPI.warnFor("T10", "LostSecrets", "[T10] Lost secrets repaired: " + result.marked()
                                + " row(s) marked, " + result.deleted() + " row(s) deleted.");
                    }
                });
    }

    /**
     * Every row naming an entry the vault does not have, and every row marked already. A value that
     * does not read as an encrypted one is left out: it is not known to be lost.
     */
    public static List<Found> scan(T10Databases databases) {
        // The rows first, then the vault: an entry is always written before the row that names it,
        // so a row read here had its entry in the vault before the vault is read below.
        List<Found> rows = new ArrayList<>();
        for (VaultReference reference : T10Databases.VAULT_REFERENCES) {
            rows.addAll(queryList(databases.get(reference.store()),
                    "SELECT " + reference.realmColumn() + ", "
                            + (reference.whoColumn() != null ? reference.whoColumn() : "NULL") + ", "
                            + reference.column() + " FROM " + reference.table()
                            + " WHERE " + reference.column() + " IS NOT NULL",
                    rs -> new Found(reference, rs.getString(1), rs.getString(2), rs.getString(3),
                            SecretState.isMarker(rs.getString(3)))));
        }
        DbManager vault = databases.vault();
        Set<String> hashes = new HashSet<>(queryList(vault, "SELECT idHash FROM confHashValueVault",
                rs -> rs.getString(1)));
        Set<String> keys = new HashSet<>(queryList(vault, "SELECT idTransaction FROM confEncryptKeyVault",
                rs -> rs.getString(1)));

        List<Found> found = new ArrayList<>();
        for (Found row : rows) {
            if (row.marked() || isLost(row, hashes, keys)) {
                found.add(row);
            }
        }
        return found;
    }

    private static boolean isLost(Found row, Set<String> hashes, Set<String> keys) {
        return switch (row.reference().kind()) {
            case HASH -> !hashes.contains(row.value());
            case KEY -> !keys.contains(row.value());
            case ENCRYPTED -> {
                String key = GlobalEncryptCipher.vaultRefOrNull(row.value());
                yield key != null && !keys.contains(key);
            }
        };
    }

    /**
     * One pass: nothing unless the repair is on and the three databases carry the same instance —
     * a vault of another installation would have everything repaired away. A row is repaired only
     * if the previous pass found it lost too, and only if it still names what it named then.
     */
    synchronized Result pass(T10Databases databases) {
        if (!LostSecretRepair.enabled()) {
            suspects = Set.of();
            return new Result(0, 0);
        }
        if (!InstallationIdentity.consistent(databases)) {
            LogAPI.warnFor("T10", "LostSecrets", "[T10] Lost secret repair skipped: the three databases do not carry the "
                    + "same installation (InstallationIdentity). Nothing is repaired until they do.");
            suspects = Set.of();
            return new Result(0, 0);
        }
        Set<String> lostNow = new HashSet<>();
        int marked = 0;
        int deleted = 0;
        for (Found row : scan(databases)) {
            if (row.marked()) {
                continue;
            }
            lostNow.add(row.key());
            if (!suspects.contains(row.key())) {
                continue;
            }
            VaultReference.OnLost done = repair(databases, row);
            if (done == VaultReference.OnLost.MARK) {
                marked++;
            } else if (done == VaultReference.OnLost.DELETE_ROW) {
                deleted++;
            }
        }
        suspects = Set.copyOf(lostNow);
        return new Result(marked, deleted);
    }

    /**
     * The row repaired — if it still names what it named: a secret changed meanwhile is not lost.
     * What was done, or null when nothing was.
     */
    private static @Nullable VaultReference.OnLost repair(T10Databases databases, Found row) {
        VaultReference reference = row.reference();
        VaultReference.OnLost onLost = reference.onLost();
        DbManager store = databases.get(reference.store());
        int changed = switch (onLost) {
            case MARK -> executeUpdate(store,
                    "UPDATE " + reference.table() + " SET " + reference.column() + " = ? WHERE " + reference.column() + " = ?",
                    "Error marking a lost secret in " + reference.table(), SecretState.MARKER, row.value());
            case DELETE_ROW -> executeUpdate(store,
                    "DELETE FROM " + reference.table() + " WHERE " + reference.column() + " = ?",
                    "Error deleting a row whose secret was lost in " + reference.table(), row.value());
        };
        if (changed == 0) {
            return null;
        }
        String what = reference.table() + "." + reference.column() + (row.who() != null ? " (" + row.who() + ")" : "");
        LogAPI.warnFor("T10", "LostSecrets", "[T10] Secret lost from the vault, " + (onLost == VaultReference.OnLost.MARK
                ? "marked as lost" : "row deleted") + ": " + what + ", realm " + row.realmId() + ".");
        AdminAuditLogger.log(AUDIT_ACTOR, row.realmId(),
                onLost == VaultReference.OnLost.MARK ? "vault.lost.mark" : "vault.lost.delete", what);
        return onLost;
    }
}
