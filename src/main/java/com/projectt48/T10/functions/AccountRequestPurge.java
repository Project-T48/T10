package com.projectt48.T10.functions;

import com.projectt48.T10.service.AccountVerifiedService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.StructureMoves;
import com.projectt48.logFacility.LogAPI;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Deletes account requests past the delay their realm allows them (see
 * {@link com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount}).
 */
public final class AccountRequestPurge {

    private static final long INTERVAL_MINUTES = 5;

    private AccountRequestPurge() {
        // utility class, no instances
    }

    /**
     * Starts the sweep once per JVM — once the host's databases are known
     * (AppLifecycleObserver#databasesKnown): a pass before would open the accounts database on the
     * default target.
     */
    public static void start() {
        // First pass right away: a server that was down while requests expired deletes them at
        // startup rather than on the first interval.
        PeriodicTask.every("t10-account-request-purge", 0, INTERVAL_MINUTES, TimeUnit.MINUTES,
                AccountRequestPurge::runOnce);
    }

    /** One sweep over every realm, now. */
    public static int runOnce() {
        if (!AppContext.isInitialized()) {
            return 0;
        }
        AccountVerifiedService service = AppContext.get().getAccountVerifiedService();
        Set<String> realmIds = new LinkedHashSet<>(AppContext.get().getAllConfigs().keySet());
        try {
            realmIds.addAll(service.realmIdsWithRequests());
        } catch (RuntimeException failure) {
            LogAPI.warnFor("T10", "AccountRequestPurge", "[T10] Deletion of account creation requests postponed: "
                    + failure.getMessage());
            return 0;
        }

        int deleted = 0;
        for (String realmId : realmIds) {
            try {
                deleted += service.deleteExpired(realmId);
                // The other half of the sweep: a request settled long enough ago that the screen
                // holding its document cannot still exist keeps nothing in the vaults.
                service.releaseAbandonedVaultMaterial(realmId);
            } catch (RuntimeException failure) {
                // One realm's failure must not stop the others from being swept.
                LogAPI.warnFor("T10", "AccountRequestPurge", "[T10] Deletion of account creation requests"
                        + " failed on " + realmId + ": " + failure.getMessage());
            }
        }
        // Orders waiting for a connection that never came, on the same delay and for the same
        // reason: something half-done may wait exactly as long as its realm lets a half-made
        // registration wait (see service.PendingOrderService).
        try {
            AppContext.get().getPendingOrderService().deleteExpired();
        } catch (RuntimeException failure) {
            LogAPI.warnFor("T10", "AccountRequestPurge", "[T10] Deletion of expired orders postponed: "
                    + failure.getMessage());
        }
        // A move refused at a start, the same way: it blocks the next move until read and cleared,
        // and waits no longer than the default realm lets a half-made registration wait.
        try {
            String defaultRealmId = AppContext.get().getDefaultRealmId();
            if (defaultRealmId != null) {
                StructureMoves.forgetExpiredRefusal(
                        AppContext.get().getConfig(defaultRealmId).getAccountRequestMaxKeep().getMillis(),
                        System.currentTimeMillis());
            }
        } catch (RuntimeException failure) {
            LogAPI.warnFor("T10", "AccountRequestPurge", "[T10] Deletion of the refused move postponed: "
                    + failure.getMessage());
        }
        return deleted;
    }
}
