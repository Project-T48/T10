package com.projectt48.T10.security;

import com.vaadin.flow.component.ComponentUtil;
import com.vaadin.flow.component.UI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The realm each browser tab follows, so that what one tab does never moves another: a page bound
 * to a realm sets it for its own tab, and a page of no realm (Mon compte, the login page) shows
 * the realm of the tab it opens in.
 * <p>
 * A tab is the browser's, not Vaadin's: every page load creates a new UI, so the key is the window
 * name Vaadin's client gives each browser tab and sends with every new UI — a reload, or a page
 * load inside the tab, keeps its realm. A UI with no window name is its own tab.
 * <p>
 * The session keeps its own "last realm" beside (TargetUrlCache#saveRequestedRealmClass): it is
 * what a tab seen for the first time starts from, and what code with no tab — a servlet — reads.
 */
public final class TabRealm {

    private static final String ATTR_TABS = "T10_TAB_REALMS";
    /**
     * A realm chosen where no tab was at hand (a servlet: the OIDC return), for the next page load to
     * take whatever its tab followed before.
     */
    private static final String ATTR_PENDING = "T10_TAB_REALM_PENDING";
    /** Marks a UI whose tab realm was already settled once: only a new page load takes a pending realm. */
    private static final String UI_SEEN = "T10_TAB_REALM_SEEN";
    /** Tabs remembered per session: the oldest is forgotten first, and falls back to the session's. */
    static final int MAX_TABS = 32;

    private TabRealm() {
    }

    /**
     * Settles the realm of the tab this navigation happens in, and returns it.
     *
     * @param boundRealmId the realm of the page, when the page binds its tab to it; null for a page
     * of no realm, which keeps the tab's
     * @param sessionRealmId the session's last realm, for a tab seen for the first time
     */
    static String settle(UI ui, HttpSession session, @Nullable String boundRealmId, String sessionRealmId) {
        boolean newPageLoad = ComponentUtil.getData(ui, UI_SEEN) == null;
        ComponentUtil.setData(ui, UI_SEEN, Boolean.TRUE);
        return settle(session, keyOf(ui), newPageLoad, boundRealmId, sessionRealmId);
    }

    static String settle(HttpSession session, String tabKey, boolean newPageLoad,
                         @Nullable String boundRealmId, String sessionRealmId) {
        synchronized (session) {
            Map<String, String> tabs = tabs(session);
            String pending = null;
            if (newPageLoad && session.getAttribute(ATTR_PENDING) instanceof String chosen) {
                session.removeAttribute(ATTR_PENDING);
                pending = chosen;
            }
            String realmId = boundRealmId != null ? boundRealmId
                    : pending != null ? pending
                    : tabs.getOrDefault(tabKey, sessionRealmId);
            // Re-inserted so the tabs in use are the last to be forgotten
            tabs.remove(tabKey);
            tabs.put(tabKey, realmId);
            session.setAttribute(ATTR_TABS, tabs);
            return realmId;
        }
    }

    /** The realm the tab running this request follows, when the request comes from a tab. */
    static Optional<String> current(@Nullable HttpSession session) {
        UI ui = UI.getCurrent();
        if (ui == null || session == null) {
            return Optional.empty();
        }
        return realmOf(session, keyOf(ui));
    }

    static Optional<String> realmOf(HttpSession session, String tabKey) {
        try {
            synchronized (session) {
                return Optional.ofNullable(tabs(session).get(tabKey));
            }
        } catch (IllegalStateException invalidated) {
            return Optional.empty();
        }
    }

    /**
     * A realm chosen on purpose (a realm switch, a panel, an OIDC return): the tab doing it follows
     * it, and so does the next page load when no tab was at hand.
     */
    public static void choose(@Nullable HttpSession session, String realmId) {
        if (session == null || realmId == null) {
            return;
        }
        UI ui = UI.getCurrent();
        synchronized (session) {
            if (ui != null) {
                follow(ui, session, realmId);
                OpenTabs.followRealm(ui, realmId);
            } else {
                session.setAttribute(ATTR_PENDING, realmId);
            }
        }
    }

    /**
     * The tab of this UI follows this realm from now on — a page spanning realms opened on another
     * realm than the tab's (AccountSecurityFilter), or a realm chosen in it.
     */
    static void follow(UI ui, HttpSession session, String realmId) {
        synchronized (session) {
            Map<String, String> tabs = tabs(session);
            String key = keyOf(ui);
            tabs.remove(key);
            tabs.put(key, realmId);
            session.setAttribute(ATTR_TABS, tabs);
        }
    }

    /** The browser tab this UI belongs to: its window name, or the UI alone when it has none. */
    static String keyOf(UI ui) {
        String windowName = null;
        try {
            windowName = ui.getPage().getExtendedClientDetails().getWindowName();
        } catch (RuntimeException unavailable) {
            // No details (a UI outside a real request): the UI stands for its tab
        }
        return windowName != null && !windowName.isBlank() ? "w:" + windowName : "ui:" + ui.getUIId();
    }

    private static Map<String, String> tabs(HttpSession session) {
        if (session.getAttribute(ATTR_TABS) instanceof Recent existing) {
            return existing;
        }
        return new Recent();
    }

    /** Insertion-ordered, bounded: the least recently settled tab goes first. */
    private static final class Recent extends LinkedHashMap<String, String> implements Serializable {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_TABS;
        }
    }
}
