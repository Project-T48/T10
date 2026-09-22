package com.projectt48.T10.functions;

import com.projectt48.T10.Service.AccountVerifiedService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.logFacility.LogAPI;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Deletes account requests past the delay their realm allows them (see
 * {@link com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount}).
 * <p>
 * The delay is a maximum, not a wish, so it is enforced from both ends: a request past it is
 * refused wherever it can be read (AccountVerifiedService), and this sweep is what actually takes
 * the row — and the vault entries its document named — out of the database. Every five minutes,
 * which is well inside the shortest delay a host may choose.
 * <p>
 * Realms are taken from the registrations AND from the table itself: a realm the host stopped
 * registering still has rows, and they have a delay to be deleted on too — {@code getConfig} answers
 * for an unknown realm with the application's default one, so those rows are swept on its delay
 * rather than left for good.
 * <p>
 * The sweep never brings the application down: a database that is unavailable fails this pass, which
 * is logged, and the next pass tries again.
 */
public final class AccountRequestPurge {

    private static final long INTERVAL_MINUTES = 5;

    private static final AtomicBoolean STARTED = new AtomicBoolean(false);

    private AccountRequestPurge() {
        // utility class, no instances
    }

    /**
     * Starts the sweep once per JVM — called once the realms are registered (AppLifecycleObserver).
     * A daemon thread: it must never be the reason a server refuses to stop.
     */
    public static void start() {
        if (!STARTED.compareAndSet(false, true)) {
            return;
        }
        ScheduledExecutorService sweeper = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "t10-account-request-purge");
            thread.setDaemon(true);
            return thread;
        });
        // First pass right away: a server that was down while requests expired deletes them at
        // startup rather than on the first interval.
        sweeper.scheduleAtFixedRate(AccountRequestPurge::runOnce, 0, INTERVAL_MINUTES, TimeUnit.MINUTES);
    }

    /**
     * One sweep over every realm, now. Returns how many requests were deleted — 0 when T10 is not
     * initialised yet, and 0 rather than a failure when the database is unavailable.
     */
    public static int runOnce() {
        if (!AppContext.isInitialized()) {
            return 0;
        }
        AccountVerifiedService service = AppContext.get().getUserVerifiedService();
        Set<String> realmIds = new LinkedHashSet<>(AppContext.get().getAllConfigs().keySet());
        try {
            realmIds.addAll(service.realmIdsWithRequests());
        } catch (RuntimeException failure) {
            LogAPI.warn("AccountRequestPurge", "[T10] Suppression des demandes de création de compte reportée : "
                    + failure.getMessage());
            return 0;
        }

        int deleted = 0;
        for (String realmId : realmIds) {
            try {
                deleted += service.deleteExpired(realmId);
                // The other half of the sweep: a request settled long enough ago that the screen
                // holding its document cannot still exist keeps nothing in the vaults. The row
                // stays — a settled request is kept — only its material goes.
                service.releaseAbandonedVaultMaterial(realmId);
            } catch (RuntimeException failure) {
                // One realm's failure must not stop the others from being swept.
                LogAPI.warn("AccountRequestPurge", "[T10] Suppression des demandes de création de compte"
                        + " impossible sur " + realmId + " : " + failure.getMessage());
            }
        }
        // Orders waiting for a connection that never came, on the same delay and for the same
        // reason: something half-done may wait exactly as long as its realm lets a half-made
        // registration wait (see Service.PendingOrders).
        try {
            AppContext.get().getPendingOrders().deleteExpired();
        } catch (RuntimeException failure) {
            LogAPI.warn("AccountRequestPurge", "[T10] Suppression des ordres expirés reportée : "
                    + failure.getMessage());
        }
        return deleted;
    }
}
