package com.projectt48.T10.context;

import com.projectt48.logFacility.LogAPI;

/**
 * The application's startup, as T10 can tell it: from T10's loading until the first HTTP request
 * reaches its filter (ServletSecurityFilter). Before that, no visitor can have caused anything —
 * what runs is the host's own startup code.
 * <p>
 * Not StartupGate: that one opens when T10 has initialised, and under Quarkus the host registers
 * its realms, and provisions their administrators, after that.
 * <p>
 * The one thing only a startup may do: join an identity without its owner's approval
 * (Admin#registerAdminAccount validating its request silently).
 */
public final class StartupWindow {

    private static volatile boolean closed;

    private StartupWindow() {
        // utility class
    }

    /** Whether the application is still starting — no HTTP request served yet. */
    public static boolean isOpen() {
        return !closed;
    }

    /** Called by the HTTP filter on every request: the first one ends the startup, for good. */
    public static void closeOnFirstRequest() {
        if (!closed) {
            closed = true;
            LogAPI.info("StartupWindow", "[T10] Première requête HTTP : fin du démarrage de l'application.");
        }
    }

    /** For the tests of what only a startup may do: another test's request has closed it. */
    static void reopenForTests() {
        closed = false;
    }
}
