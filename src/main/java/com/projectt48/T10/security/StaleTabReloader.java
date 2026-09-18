package com.projectt48.T10.security;

import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.server.VaadinServletService;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.shared.communication.PushMode;
import jakarta.servlet.http.HttpSession;

import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Reloads straight away the open tabs a realm closure has left without the right to stay open — the
 * ones Vaadin can reach, that is: tabs with push.
 * <p>
 * ServletSecurityFilter already refuses such a tab at its next request, and the heartbeat bounds how
 * long that takes (VaadinDefaults). This removes the wait where it can. When a realm of a session
 * closes — logout, idle expiry, admin block, kill switch — every tab of that browser session whose
 * requirement no longer holds (OpenTabs) is told to reload through its push connection, and the
 * navigation guard takes it to the login page. A tab without push cannot be reached from the
 * server: it keeps waiting for its next request.
 * <p>
 * Nothing here decides access; the filter has already. This is the view catching up.
 * <p>
 * Runs on a virtual thread and through VaadinSession#access, which never waits for the session
 * lock: the logout that triggers it may hold the HTTP session's monitor or run inside a Vaadin
 * request, and must not be slowed down by pushing to other tabs.
 */
final class StaleTabReloader implements Consumer<HttpSession> {

    private static final ExecutorService EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    @Override
    public void accept(HttpSession session) {
        List<VaadinSession> vaadinSessions = vaadinSessionsOf(session);
        if (vaadinSessions.isEmpty()) {
            return;
        }
        EXECUTOR.execute(() -> {
            for (VaadinSession vaadinSession : vaadinSessions) {
                try {
                    vaadinSession.access(() -> reloadStaleTabs(session, vaadinSession));
                } catch (RuntimeException e) {
                    LogAPI.warn("StaleTabReloader", "[T10] Rechargement des onglets impossible : " + e);
                }
            }
        });
    }

    /** The Vaadin sessions living in this HTTP session — one per Vaadin servlet, usually one. */
    static List<VaadinSession> vaadinSessionsOf(HttpSession session) {
        List<VaadinSession> found = new ArrayList<>();
        try {
            for (Enumeration<String> names = session.getAttributeNames(); names.hasMoreElements(); ) {
                if (session.getAttribute(names.nextElement()) instanceof VaadinSession vaadinSession) {
                    found.add(vaadinSession);
                }
            }
        } catch (IllegalStateException invalidated) {
            // Invalidated meanwhile: its tabs end with it.
        }
        return found;
    }

    /** Runs under the Vaadin session's lock. */
    private static void reloadStaleTabs(HttpSession session, VaadinSession vaadinSession) {
        if (!(vaadinSession.getService() instanceof VaadinServletService service)) {
            return;
        }
        String servletName = service.getServiceName();
        long now = System.currentTimeMillis();
        // A copy: pushing runs pending tasks, which may add or remove tabs.
        for (UI ui : new ArrayList<>(vaadinSession.getUIs())) {
            PushMode mode = ui.getPushConfiguration().getPushMode();
            if (!mode.isEnabled() || isStillAllowed(session, servletName, ui.getUIId(), now)) {
                continue;
            }
            ui.getPage().reload();
            // AUTOMATIC push sends it when the lock is released; MANUAL has to be asked.
            if (mode == PushMode.MANUAL) {
                ui.push();
            }
        }
    }

    private static boolean isStillAllowed(HttpSession session, String servletName, int tabId, long now) {
        try {
            return OpenTabs.isAllowed(session, servletName, tabId, now);
        } catch (IllegalStateException invalidated) {
            return false;
        }
    }
}
