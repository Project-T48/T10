package com.projectt48.T10.context;

import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.security.TargetUrlCache;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.server.VaadinSession;

public final class NavigationContextTransfer {

    private NavigationContextTransfer() {}

    /**
     * Stores the target realm in the session context, then navigates — use for manual
     * navigation (outside the normal @AccountRealm flow) that must carry a specific realm to
     * the target view.
     */
    public static void navigateWithRealmContext(Class<? extends Component> target,
                                                 Class<? extends FullRealmDefinition> realmClass) {
        TargetUrlCache.saveRequestedRealmClass(VaadinSessionBridge.toHttpSession(VaadinSession.getCurrent()), realmClass);
        UI.getCurrent().navigate(target);
    }

}