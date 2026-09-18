package com.projectt48.T10.functions;

import com.vaadin.flow.component.Component;
import com.vaadin.flow.router.BeforeEvent;
import com.vaadin.flow.router.RouteConfiguration;

import java.util.Optional;

/**
 * Forwards a navigation so that the browser's address follows it, under Vaadin's React router too.
 * <p>
 * A plain forwardTo updates the address with a history replace that the React router applies on its
 * own. When that replace arrives while the router is still handling a navigation, it is lost: the
 * forwarded view is shown and the address keeps the page that was asked for. The back button landing
 * on the login page of a session already logged in showed exactly that — the landing page under
 * {@code /login}. {@code forwardTo(view, true)} (Vaadin 24.4.9+) has the browser navigate to the
 * forwarded address itself instead, which keeps the two in step.
 * <p>
 * <b>The forwarded view's beforeEnter runs twice.</b> The browser's navigation comes back to the
 * server, and Vaadin re-runs the navigation on the view instance already shown. A view reached this
 * way must only consume one-shot state in a way that tolerates a second pass: the login page's
 * messages are consumed on the first and stay on screen, a SnackBar being attached to the UI rather
 * than to the view.
 * <p>
 * Only the class form of forwardTo takes the callback, so a path is resolved to its view first. A
 * path no view answers to exactly — unregistered, an alias, or carrying route parameters — falls back
 * to the plain forward: an address that lags is better than a navigation that fails.
 */
public final class Forward {

    private Forward() {
        // utility class
    }

    /** Forwards to {@code target}, the address following. The navigation's query parameters are kept. */
    public static void to(BeforeEvent event, Class<? extends Component> target) {
        event.forwardTo(target, true);
    }

    /** Forwards to the view registered at {@code path}, the address following when it can. */
    public static void to(BeforeEvent event, String path) {
        Optional<Class<? extends Component>> target = viewAt(path);
        if (target.isPresent()) {
            event.forwardTo(target.get(), true);
        } else {
            event.forwardTo(path);
        }
    }

    /** The view whose own address is {@code path}, or empty when none is — or Vaadin cannot say. */
    private static Optional<Class<? extends Component>> viewAt(String path) {
        try {
            RouteConfiguration routes = RouteConfiguration.forSessionScope();
            return routes.getRoute(path).filter(view -> routes.getUrl(view).equals(path));
        } catch (RuntimeException unresolvable) {
            return Optional.empty();
        }
    }
}
