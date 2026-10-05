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
            throw new IllegalStateException("[T10] Startup refused: " + shell.getName()
                    + " declares @Push(transport = Transport.WEBSOCKET). In this mode, the browser's messages"
                    + " go through the websocket and bypass T10's HTTP security filter. Remove"
                    + " 'transport' (WEBSOCKET_XHR is Vaadin's default) or choose LONG_POLLING.");
        }
    }

    @Override
    public void requestStart(VaadinRequest request, VaadinResponse response) {
        // Nothing to do yet: Vaadin calls this before it has even found the request's session.
    }

    /**
     * Closes the tab if this request left it on pure websocket: its next messages would travel
     * through the websocket, which the HTTP filter never sees — waiting for its next HTTP request
     * (a heartbeat, up to a minute later) would let them all through.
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
            LogAPI.error("PushTransportGuard", "[T10] Tab " + tabId + " closed: the application's code has"
                    + " switched its push to Transport.WEBSOCKET, which would send its messages outside the HTTP"
                    + " security filter. Use WEBSOCKET_XHR (Vaadin's default) or LONG_POLLING.");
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
        // websocket
        closeIfPureWebsocket(request, session);
    }
}
