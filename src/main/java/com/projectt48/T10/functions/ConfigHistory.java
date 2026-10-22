package com.projectt48.T10.functions;

import com.projectt48.T10.context.AppContext;
import jakarta.servlet.http.HttpSession;

import java.util.Map;

/**
 * Records a change of configuration made through T10's API — the one place it is recorded, whatever
 * front-end asked: the configuration history, not the audit log. The actor is the account of the
 * request's session, AdminAuditLogger#CODE outside any request.
 */
public final class ConfigHistory {

    /** Not a realm: what belongs to the whole installation. */
    public static final String INSTALLATION = "_installation";

    private ConfigHistory() {
    }

    public static void record(String realmId, ConfigChanges changes) {
        String actor = AdminAuditLogger.currentAdminIdUser();
        AppContext.get().getConfigHistoryService()
                .recordAdmin(realmId, actor != null ? actor : AdminAuditLogger.CODE, changes.list());
    }

    /** The same, the actor read from this session — the one the API call was given. */
    public static void record(HttpSession session, String realmId, ConfigChanges changes) {
        String actor = AdminAuditLogger.actorOf(session);
        AppContext.get().getConfigHistoryService().recordAdmin(realmId, actor, changes.list());
    }

    /** A change of what belongs to the whole installation. */
    public static void recordInstallation(ConfigChanges changes) {
        record(INSTALLATION, changes);
    }

    /**
     * Makes a change of this realm's settings (AppContext#settingsInForce) and records the fields it
     * changed — nothing when it changed none, nothing either when it throws.
     */
    public static void changeRealm(String realmId, Runnable change) {
        Map<String, Object> before = AppContext.get().settingsInForce(realmId);
        change.run();
        record(realmId, ConfigChanges.between(before, AppContext.get().settingsInForce(realmId)));
    }
}
