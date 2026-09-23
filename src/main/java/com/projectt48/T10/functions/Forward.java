package com.projectt48.T10.functions;

import com.vaadin.flow.component.Component;
import com.vaadin.flow.router.BeforeEvent;
import com.vaadin.flow.router.RouteConfiguration;

import java.util.Optional;

/**
 * Forwards a navigation so that the browser's address follows it, under Vaadin's React router too.
 */
public final class Forward {

    private Forward() {
        // utility class
    }

    /** Forwards to {@code target}, the address following. */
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
