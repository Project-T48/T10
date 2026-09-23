package com.projectt48.T10.functions;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.records.AppConfig;
import com.vaadin.flow.server.VaadinSession;

/** Browser tab titles for T10's own views, as {@code <application> - <realm> - <view>}. */
public final class ViewTitle {

    private static final String SEPARATOR = " - ";

    /** What the tab says when no realm is resolved yet — see StartupView. */
    public static final String FALLBACK = "T10";

    private ViewTitle() {
        // utility class
    }

    /**
     * @param realmConfig the realm the view is displaying, or null before one is resolved
     * @param viewKey translation key naming the screen, e.g. {@code T10PageTitleLogin}
     */
    public static String of(AppConfig realmConfig, String viewKey, VaadinSession session) {
        if (realmConfig == null) {
            return FALLBACK;
        }
        String realmId = realmConfig.getRealmId();
        String appName = realmConfig.getAppName();
        String view = Prefs.translate(realmId, I18nName.account.getValue(), viewKey, session);

        // A realm whose appName was left at the default repeats "T10 - T10 - …", which says nothing
        // twice.
        if (appName == null || appName.equals(realmId)) {
            return realmId + SEPARATOR + view;
        }
        return appName + SEPARATOR + realmId + SEPARATOR + view;
    }
}
