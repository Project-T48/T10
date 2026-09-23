package com.projectt48.T10.security;

import com.projectt48.T10.view.loginView;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.component.HasElement;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.shared.communication.PushMode;
import jakarta.servlet.http.HttpSession;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;

/**
 * Takes the tabs still showing a realm's login page off it once that realm has been logged into —
 * the mirror of StaleTabReloader, and like it only for the tabs Vaadin can reach: tabs with push.
 */
final class LoginTabReloader implements BiConsumer<HttpSession, String> {

    private static final ExecutorService EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    @Override
    public void accept(HttpSession session, String realmId) {
        if (realmId == null) {
            return;
        }
        List<VaadinSession> vaadinSessions = StaleTabReloader.vaadinSessionsOf(session);
        if (vaadinSessions.isEmpty()) {
            return;
        }
        // Read on the thread that logs in: the tab it acts for, if the login came from a tab at all
        // (an OIDC return or an HTTP Basic call comes from none).
        UI origin = UI.getCurrent();
        CurrentHttpRequest.afterResponse(() -> EXECUTOR.execute(() -> {
            for (VaadinSession vaadinSession : vaadinSessions) {
                try {
                    vaadinSession.access(() -> reloadLoginTabs(vaadinSession, realmId, origin));
                } catch (RuntimeException e) {
                    LogAPI.warn("LoginTabReloader", "[T10] Rechargement des pages de connexion impossible : " + e);
                }
            }
        }));
    }

    /** Runs under the Vaadin session's lock. */
    private static void reloadLoginTabs(VaadinSession vaadinSession, String realmId, UI origin) {
        // A copy: pushing runs pending tasks, which may add or remove tabs.
        for (UI ui : new ArrayList<>(vaadinSession.getUIs())) {
            PushMode mode = ui.getPushConfiguration().getPushMode();
            if (ui == origin || !mode.isEnabled() || !showsLoginOf(ui, realmId)) {
                continue;
            }
            ui.getPage().reload();
            // AUTOMATIC push sends it when the lock is released
            if (mode == PushMode.MANUAL) {
                ui.push();
            }
        }
    }

    /** Whether this tab is showing the login page of {@code realmId}. */
    static boolean showsLoginOf(UI ui, String realmId) {
        for (HasElement target : ui.getInternals().getActiveRouterTargetsChain()) {
            if (target instanceof loginView login && realmId.equals(login.displayedRealmId())) {
                return true;
            }
        }
        return false;
    }
}
