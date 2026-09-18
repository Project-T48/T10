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
 * <p>
 * A visitor with the login page open in one tab who logged in from another saw the first stay on the
 * form. Each such tab of the same browser session is now told to reload through its push connection;
 * the login page then finds its realm authenticated and forwards to the landing page. A tab without
 * push cannot be reached and stays on the form until its next action.
 * <p>
 * <b>Left alone:</b> a tab on another realm's login page, which keeps what was typed in it; and the
 * tab the login was made in, which goes its own way — to the application, or to the rescue keys shown
 * after an account creation, which a reload would wipe before they are copied.
 * <p>
 * <b>Once the login's response has gone.</b> The login renewed the session id, and the browser learns
 * the new one from that response. Pushed straight away — Vaadin pushes before writing the response —
 * a reload reached the other tab first: it sent the old id, the container gave it a new empty session
 * whose cookie replaced the renewed one, and the visitor lost every realm, not just the one logged
 * into. Hence CurrentHttpRequest#afterResponse.
 * <p>
 * Runs on a virtual thread and through VaadinSession#access, like StaleTabReloader: the login that
 * triggers it runs inside a request and must not wait for pushes to other tabs.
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
            // AUTOMATIC push sends it when the lock is released; MANUAL has to be asked.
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
