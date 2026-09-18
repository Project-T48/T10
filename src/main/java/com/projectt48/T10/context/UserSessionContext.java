package com.projectt48.T10.context;

import com.projectt48.T10.records.AppConfig;
import jakarta.servlet.http.HttpSession;

/**
 * LOW-LEVEL ENGINE — migrated to HttpSession (deliberate breaking change, no more
 * VaadinSession param; see SecurityContext / TargetUrlCache).
 */
public class UserSessionContext {

    private static final ThreadLocal<String> CURRENT_REALM = new ThreadLocal<>();
    private static final ThreadLocal<SecurityContext> CURRENT_SECURITY_CONTEXT = new ThreadLocal<>();

    // --- Realm context (set by @AccountRealm or navigation) ---
    // Valid for the current request only: ServletSecurityFilter clears it at the start and end of
    // each one. Left in place, a pooled thread handed a realm to the next request — possibly
    // another visitor's.

    public static void setCurrentRealm(String realmId) {
        CURRENT_REALM.set(realmId);
    }

    public static String getCurrentRealm() {
        String realm = CURRENT_REALM.get();
        return (realm != null) ? realm : "DEFAULT_REALM";
    }

    public static void clearCurrentRealm() {
        CURRENT_REALM.remove();
        CURRENT_SECURITY_CONTEXT.remove();
    }

    // --- Isolated SecurityContext retrieval ---

    public static SecurityContext getSecurityContext(HttpSession session) {
        return getSecurityContext(session, getCurrentRealm());
    }

    public static SecurityContext getSecurityContext(HttpSession session, String realmId) {

        AppConfig config = AppContext.get().getConfig(realmId);

        if (session == null) {
            throw new IllegalStateException("HttpSession nulle.");
        }

        // Reuses the per-realm isolated factory, with the config that actually matches this realmId.
        return SecurityContext.getHttp(session, config, realmId);
    }
}
