package com.projectt48.T10.context;

/**
 * Puts the application back in its startup, or takes it out, for the tests of what only a startup
 * may do: whichever test first sent a request through the filter closed it for the whole JVM.
 */
public final class StartupWindowTesting {

    private StartupWindowTesting() {
    }

    public static void starting() {
        StartupWindow.reopenForTests();
    }

    public static void serving() {
        StartupWindow.closeOnFirstRequest();
    }
}
