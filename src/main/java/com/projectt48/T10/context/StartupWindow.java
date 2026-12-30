package com.projectt48.T10.context;

import com.projectt48.logFacility.LogAPI;

/**
 * The application's startup, as T10 can tell it: from T10's loading until the first HTTP request
 * reaches its filter (ServletSecurityFilter).
 */
public final class StartupWindow {

    private static volatile boolean closed;
    private static final ThreadLocal<Boolean> LATE_START = new ThreadLocal<>();
    private StartupWindow() {
        // utility class
    }

    /**
     * Whether the application is still starting — no HTTP request served yet — or T10 is only now doing
     * what it could not at its start, on this thread, which serves nobody.
     */
    public static boolean isOpen() {
        return !closed || LATE_START.get() != null;
    }

    /** Runs what belongs to T10's own start, however late a database let it. */
    static void asStartup(Runnable work) {
        LATE_START.set(Boolean.TRUE);
        try {
            work.run();
        } finally {
            LATE_START.remove();
        }
    }
    /** Called by the HTTP filter on every request: the first one ends the startup, for good. */
    public static void closeOnFirstRequest() {
        if (!closed) {
            closed = true;
            LogAPI.infoFor("T10", "StartupWindow", "[T10] First HTTP request: application startup complete.");
        }
    }

    /** For the tests of what only a startup may do: another test's request has closed it. */
    static void reopenForTests() {
        closed = false;
    }
}
