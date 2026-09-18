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

/**
 * Keeps the browser's messages on HTTP, where ServletSecurityFilter sees them.
 * <p>
 * With {@link Transport#WEBSOCKET}, Vaadin's browser client sends its messages through the push
 * websocket rather than as HTTP requests: no servlet filter ever sees them, so neither the session
 * rules nor the open-tab check would apply to them. {@link Transport#WEBSOCKET_XHR} — Vaadin's
 * default — and {@link Transport#LONG_POLLING} keep them on HTTP. The two websocket modes open the
 * same connection; only the client knows which one it uses, so the filter cannot tell them apart.
 * <p>
 * Refused in two places, because the transport can be set in two ways:
 * <ul>
 *   <li><b>Declared</b> with {@code @Push(transport = WEBSOCKET)} on the AppShell: refused
 *       outright ({@link #refuseDeclaredWebsocket}) — an explicit refusal rather than a silent
 *       switch, so the host's configuration is never changed behind its back.</li>
 *   <li><b>Set in code</b>, tab by tab and at any moment
 *       ({@code ui.getPushConfiguration().setTransport}): invisible at startup, so every request of
 *       such a tab closes it, with an error in the log. The tab stops working; an open connection
 *       cannot be switched cleanly.</li>
 * </ul>
 * The one security hook left on the Vaadin side, and it decides nothing: it only closes.
 */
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
        VaadinSession session = VaadinSession.getCurrent();
        Integer tabId = VaadinProtocol.tabId(request);
        if (session == null || tabId == null) {
            return;
        }
        UI ui = session.getUIById(tabId);
        if (ui == null || ui.getPushConfiguration().getTransport() != Transport.WEBSOCKET) {
            return;
        }
        LogAPI.error("PushTransportGuard", "[T10] Onglet " + tabId + " fermé : le code de l'application a"
                + " passé son push en Transport.WEBSOCKET, ce qui ferait passer ses messages hors du filtre de"
                + " sécurité HTTP. Utilisez WEBSOCKET_XHR (défaut de Vaadin) ou LONG_POLLING.");
        // Vaadin's own way of dropping a tab (VaadinService#removeClosedUIs): removeUI expects that tab
        // to be current, which accessSynchronously arranges. Vaadin then answers that the tab no longer
        // exists, and whatever the request carried is not executed.
        ui.accessSynchronously(() -> session.removeUI(ui));
    }

    @Override
    public void handleException(VaadinRequest request, VaadinResponse response,
                                VaadinSession vaadinSession, Exception t) {
        // Nothing to close on an exception.
    }

    @Override
    public void requestEnd(VaadinRequest request, VaadinResponse response, VaadinSession session) {
        // Everything happens before the request is handled.
    }
}
