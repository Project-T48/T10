package com.projectt48.T10.security;

import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;

/**
 * Tells ConnectionRegistry when the container ends a session — expiry, invalidation — which closes
 * its connections without a logout.
 */
final class ConnectionSessionListener implements HttpSessionListener {

    @Override
    public void sessionDestroyed(HttpSessionEvent event) {
        ConnectionRegistry.sessionEnded(event.getSession());
    }
}
