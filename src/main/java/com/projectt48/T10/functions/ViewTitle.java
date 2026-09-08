package com.projectt48.T10.functions;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.records.AppConfig;
import com.vaadin.flow.server.VaadinSession;

/**
 * Browser tab titles for T10's own views, as {@code <application> - <realm> - <view>}.
 * <p>
 * The three parts answer three different questions, which is why all three are there: which
 * application this tab belongs to, which realm it is showing (a person authenticated on several
 * realms has several tabs that would otherwise be indistinguishable), and which screen it is.
 * <p>
 * The first part is {@link AppConfig#getAppName()}, not the literal "T10". It defaults to "T10", so
 * an installation that configures nothing gets exactly that — but a host that named its realm gets
 * its own name in the tab rather than the name of a library its users have no reason to know.
 * <p>
 * View names come from short dedicated keys ({@code T10PageTitle…}) rather than the existing screen
 * titles, which already read "T10 - Connexion" and would produce "T10 - realm - T10 - Connexion".
 */
public final class ViewTitle {

    private static final String SEPARATOR = " - ";

    /** What the tab says when no realm is resolved yet — see StartupView. */
    public static final String FALLBACK = "T10";

    private ViewTitle() {
        // utility class
    }

    /**
     * @param realmConfig the realm the view is displaying, or null before one is resolved
     * @param viewKey     translation key naming the screen, e.g. {@code T10PageTitleLogin}
     */
    public static String of(AppConfig realmConfig, String viewKey, VaadinSession session) {
        if (realmConfig == null) {
            return FALLBACK;
        }
        String realmId = realmConfig.getRealmId();
        String appName = realmConfig.getAppName();
        String view = Prefs.translate(realmId, I18nName.account.getValue(), viewKey, session);

        // A realm whose appName was left at the default repeats "T10 - T10 - …", which says
        // nothing twice. Collapsing it is not cosmetic: a tab title is read at a glance, in a
        // narrow strip, and the duplicate crowds out the part that actually identifies the tab.
        if (appName == null || appName.equals(realmId)) {
            return realmId + SEPARATOR + view;
        }
        return appName + SEPARATOR + realmId + SEPARATOR + view;
    }
}
