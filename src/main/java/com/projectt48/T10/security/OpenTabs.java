package com.projectt48.T10.security;

import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.server.VaadinServletService;
import com.vaadin.flow.server.VaadinSession;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.io.Serializable;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/** What each open tab requires: declared by the navigation guard, enforced by the HTTP filter. */
final class OpenTabs {

    private static final String ATTR_TABS = "T10_OPEN_TABS";
    private static final String ATTR_ROLE_CHECK_PREFIX = "T10_TAB_ROLE_CHECK_";

    /** How long a role check stays valid — the same minute as the admin-block re-check. */
    static final long ROLE_CHECK_INTERVAL_MS = 60_000L;

    /**
     * What a tab requires to stay usable — and, in {@code pageRealmId}, the realm of the page it
     * shows, the one activity in the tab counts for (RealmIdleExpiry).
     */
    record Requirement(@Nullable String realmId, boolean anyRealm, Role role, @Nullable String pageRealmId)
            implements Serializable {

        /** A tab that has not navigated yet, or a page of no realm (an error page). */
        static final Requirement NONE = new Requirement(null, false, Role.GUEST, null);

        /** Its realm logged in, and the role on that realm unless GUEST. */
        static Requirement realm(String realmId, Role role) {
            Objects.requireNonNull(realmId, "realmId");
            return new Requirement(realmId, false, orGuest(role), realmId);
        }

        /** Any realm logged in, and the role on one of them unless GUEST. */
        static Requirement anyRealm(Role role) {
            return anyRealm(role, null);
        }

        /**
         * Same, shown for the realm its tab follows (TabRealm): activity on it counts for that
         * realm, not for whichever realm the session last went to.
         */
        static Requirement anyRealm(Role role, @Nullable String tabRealmId) {
            return new Requirement(null, true, orGuest(role), tabRealmId);
        }

        /**
         * A public page of this realm: requires nothing, and activity on it counts for its realm.
         */
        static Requirement publicPage(String realmId) {
            return new Requirement(null, false, Role.GUEST, Objects.requireNonNull(realmId, "realmId"));
        }

        boolean requiresNothing() {
            return realmId == null && !anyRealm;
        }

        private static Role orGuest(Role role) {
            return role != null ? role : Role.GUEST;
        }
    }

    private record RoleCheck(long checkedAt, boolean held) implements Serializable {
    }

    private OpenTabs() {
        // utility class
    }

    // ----- Declaring, from the Vaadin side -----

    /** Declares what the tab now requires. */
    static void declare(UI ui, Requirement requirement) {
        String servletName = servletNameOf(ui);
        HttpSession session = httpSessionOf(ui.getSession());
        if (servletName == null || session == null) {
            // The filter will refuse this tab
            LogAPI.warn("OpenTabs", "[T10] Onglet " + ui.getUIId()
                    + " non déclaré : aucun servlet Vaadin ou aucune session HTTP associé.");
            return;
        }
        declare(session, servletName, ui.getUIId(), requirement);
    }

    /**
     * The tab now shows another realm without navigating (Mon compte, the panels switch in place):
     * a page of no realm of its own counts for that realm from now on.
     */
    static void followRealm(UI ui, String realmId) {
        String servletName = servletNameOf(ui);
        HttpSession session = httpSessionOf(ui.getSession());
        if (servletName != null && session != null) {
            followRealm(session, servletName, ui.getUIId(), realmId);
        }
    }

    static void followRealm(HttpSession session, String servletName, int tabId, String realmId) {
        // A realm page stays its realm's: only a page that requires no given realm follows.
        tabs(session).computeIfPresent(key(servletName, tabId), (key, requirement) ->
                requirement.realmId() == null && requirement.pageRealmId() != null
                        ? new Requirement(null, requirement.anyRealm(), requirement.role(), realmId)
                        : requirement);
    }

    /** Drops the tab's declaration when Vaadin closes the tab. */
    static void forgetOnDetach(UI ui) {
        String servletName = servletNameOf(ui);
        if (servletName == null) {
            return;
        }
        int tabId = ui.getUIId();
        // Captures a name and an id only: the listener is serialised with the tab, a session is
        // not.
        ui.addDetachListener(detach -> {
            HttpSession session = httpSessionOf(VaadinSession.getCurrent());
            if (session != null) {
                forget(session, servletName, tabId);
            }
        });
    }

    // ----- The session side, shared with the filter -----

    static void declare(HttpSession session, String servletName, int tabId, Requirement requirement) {
        tabs(session).put(key(servletName, tabId), Objects.requireNonNull(requirement, "requirement"));
    }

    static void forget(HttpSession session, String servletName, int tabId) {
        try {
            tabs(session).remove(key(servletName, tabId));
        } catch (IllegalStateException invalidated) {
            // The session is gone, and its declarations with it.
        }
    }

    /** What the tab requires, or null when it was never declared. */
    static @Nullable Requirement requirementOf(HttpSession session, String servletName, int tabId) {
        return tabs(session).get(key(servletName, tabId));
    }

    /**
     * The realm activity in this tab counts for (RealmIdleExpiry), or null for none: a tab nobody
     * declared, one not navigated yet, an error page.
     */
    static @Nullable String activityRealmOf(HttpSession session, String servletName, int tabId) {
        Requirement requirement = requirementOf(session, servletName, tabId);
        if (requirement == null) {
            return null;
        }
        if (requirement.anyRealm() && requirement.pageRealmId() == null) {
            AppConfig current = TargetUrlCache.requestedRealmConfig(session);
            return current != null ? current.getRealmId() : null;
        }
        return requirement.pageRealmId();
    }

    /**
     * Whether this tab may still be used: declared, and its requirement still holds.
     *
     * @param now the request's time, epoch milliseconds
     */
    static boolean isAllowed(HttpSession session, String servletName, int tabId, long now) {
        Requirement requirement = requirementOf(session, servletName, tabId);
        if (requirement == null) {
            return false;
        }
        if (requirement.requiresNothing()) {
            return true;
        }
        if (requirement.anyRealm()) {
            return SecurityContext.isAnyRealmAuthenticated(session)
                    && (requirement.role() == Role.GUEST || holdsRoleOnAnyRealm(session, requirement.role(), now));
        }
        String realmId = requirement.realmId();
        SecurityContext context = SecurityContext.getHttp(session, AppContext.get().getConfig(realmId), realmId);
        return context.isAuthenticated()
                && (requirement.role() == Role.GUEST
                || holdsRole(session, realmId, context.getUserId(), requirement.role(), now));
    }

    private static boolean holdsRole(HttpSession session, String realmId, String idUser, Role role, long now) {
        return cached(session, ATTR_ROLE_CHECK_PREFIX + realmId + "|" + idUser + "|" + role, now,
                () -> Roles.hasRole(realmId, idUser, role));
    }

    private static boolean holdsRoleOnAnyRealm(HttpSession session, Role role, long now) {
        // The logged-in realms are part of the key: one of them closing must not leave behind a
        // cached "yes" that was earned on it.
        TreeSet<String> realms = new TreeSet<>();
        for (String realmId : Auth.getAuthenticatedRealms(session)) {
            realms.add(realmId);
        }
        String key = ATTR_ROLE_CHECK_PREFIX + "*|" + String.join(",", realms) + "|"
                + SecurityContext.getSharedUserId(session) + "|" + role;
        return cached(session, key, now, () -> Roles.hasRoleOnAnyAuthenticatedRealm(session, role));
    }

    private static boolean cached(HttpSession session, String key, long now, BooleanSupplier check) {
        if (session.getAttribute(key) instanceof RoleCheck previous) {
            long age = now - previous.checkedAt();
            if (age >= 0 && age < ROLE_CHECK_INTERVAL_MS) {
                return previous.held();
            }
        }
        boolean held = check.getAsBoolean();
        session.setAttribute(key, new RoleCheck(now, held));
        return held;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Requirement> tabs(HttpSession session) {
        synchronized (session) {
            if (session.getAttribute(ATTR_TABS) instanceof Map<?, ?> existing) {
                return (Map<String, Requirement>) existing;
            }
            Map<String, Requirement> created = new ConcurrentHashMap<>();
            session.setAttribute(ATTR_TABS, created);
            return created;
        }
    }

    private static String key(String servletName, int tabId) {
        return servletName + "#" + tabId;
    }

    private static @Nullable String servletNameOf(UI ui) {
        VaadinSession vaadinSession = ui.getSession();
        return (vaadinSession != null && vaadinSession.getService() instanceof VaadinServletService service)
                ? service.getServiceName()
                : null;
    }

    private static @Nullable HttpSession httpSessionOf(@Nullable VaadinSession vaadinSession) {
        if (vaadinSession == null) {
            return null;
        }
        try {
            return VaadinSessionBridge.toHttpSession(vaadinSession);
        } catch (IllegalStateException unavailable) {
            return null;
        }
    }
}
