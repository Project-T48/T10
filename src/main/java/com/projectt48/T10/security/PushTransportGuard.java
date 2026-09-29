package com.projectt48.T10.security;

import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.page.AppShellConfigurator;
import com.vaadin.flow.component.page.Push;
import com.vaadin.flow.server.AppShellRegistry;
import com.vaadin.flow.server.VaadinContext;
import com.vaadin.flow.server.VaadinRequest;
import com.vaadin.flow.server.VaadinRequestInterceptor;
import com.vaadin.flow.server.VaadinResponse;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.shared.ui.Transport;

/** Keeps the browser's messages on HTTP, where ServletSecurityFilter sees them. */
final class PushTransportGuard implements VaadinRequestInterceptor {

    /**
     * Refuses an application whose AppShell declares pure websocket push.
     *
     * @throws IllegalStateException when it does
     */
    static void refuseDeclaredWebsocket(VaadinContext context) {
        Class<? extends AppShellConfigurator> shell = AppShellRegistry.getInstance(context).getShell();
        Push push = (shell != null) ? shell.getAnnotation(Push.class) : null;
        if (push != null && push.transport() == Transport.WEBSOCKET) {
            throw new IllegalStateException("[T10] Démarrage refusé : " + shell.getName()
                    + " déclare @Push(transport = Transport.WEBSOCKET). Dans ce mode, les messages du navigateur"
                    + " passent par le websocket et échappent au filtre de sécurité HTTP de T10. Retirez"
                    + " « transport » (WEBSOCKET_XHR est le défaut de Vaadin) ou choisissez LONG_POLLING.");
        }
    }

    @Override
    public void requestStart(VaadinRequest request, VaadinResponse response) {
        // Nothing to do yet: Vaadin calls this before it has even found the request's session.
    }

    /**
     * Closes the tab if this request left it on pure websocket: its next messages would travel
     * through the websocket, which the HTTP filter never sees — waiting for its next HTTP request (a
     * heartbeat, up to a minute later) would let them all through.
     */
    static void closeIfPureWebsocket(VaadinRequest request, VaadinSession session) {
        Integer tabId = VaadinProtocol.tabId(request);
        if (session == null || tabId == null) {
            return;
        }
        // Tabs are read under the session's lock, which the request has released by now.
        session.accessSynchronously(() -> {
            UI ui = session.getUIById(tabId);
            if (ui == null || ui.getPushConfiguration().getTransport() != Transport.WEBSOCKET) {
                return;
            }
            LogAPI.error("PushTransportGuard", "[T10] Onglet " + tabId + " fermé : le code de l'application a"
                    + " passé son push en Transport.WEBSOCKET, ce qui ferait passer ses messages hors du filtre de"
                    + " sécurité HTTP. Utilisez WEBSOCKET_XHR (défaut de Vaadin) ou LONG_POLLING.");
            // Vaadin's own way of dropping a tab (VaadinService#removeClosedUIs): removeUI expects
            // that tab to be current, which accessSynchronously arranges.
            ui.accessSynchronously(() -> session.removeUI(ui));
        });
    }

    @Override
    public void handleException(VaadinRequest request, VaadinResponse response,
                                VaadinSession vaadinSession, Exception t) {
        // Nothing to close on an exception.
    }

    @Override
    public void requestEnd(VaadinRequest request, VaadinResponse response, VaadinSession session) {
        // The request that switched the tab was HTTP: closed now, the tab sends nothing more by the
        // websocket — its next message finds no tab, and the browser reloads the page.
        closeIfPureWebsocket(request, session);
    }
}
