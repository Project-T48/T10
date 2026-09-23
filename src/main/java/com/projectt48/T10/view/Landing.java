package com.projectt48.T10.view;

import com.projectt48.T10.api.Realms;
import com.vaadin.flow.component.UI;

/**
 * A full load of the application's landing page — not navigate("/"), since "/" is a path that may
 * be no route, and a load also takes down whatever the tab had open.
 */
public final class Landing {

    private Landing() {
    }

    public static void go() {
        UI.getCurrent().getPage().setLocation(url());
    }

    /** The same, once the snackbar just shown has had time to be read. */
    public static void goAfterSnackbar() {
        UI.getCurrent().getPage().executeJs("setTimeout(() => window.location.assign($0), 1500)", url());
    }

    /** Relative to the application's base URL, which Vaadin's bootstrap sets: "./" is its root. */
    private static String url() {
        String landing = Realms.defaultLandingPath();
        return landing.isEmpty() ? "./" : landing;
    }
}
