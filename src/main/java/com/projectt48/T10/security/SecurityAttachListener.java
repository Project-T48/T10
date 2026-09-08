package com.projectt48.T10.security;

import com.projectt48.T10.api.Roles;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.records.AppConfig;
import com.vaadin.flow.component.AttachEvent;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.ComponentEventListener;
import com.vaadin.flow.server.VaadinSession;

/**
 * Hides a component if the user isn't authenticated on the given realm, or lacks the required
 * role (per-realm RBAC, see com.projectt48.T10.Service.RoleService).
 */
public class SecurityAttachListener implements ComponentEventListener<AttachEvent> {

    private final AppConfig appConfig;
    private final String requiredRealmId;
    private final Role requiredRole;

    public SecurityAttachListener(AppConfig appConfig, String requiredRealmId, Role requiredRole) {
        this.appConfig = appConfig;
        this.requiredRealmId = requiredRealmId;
        this.requiredRole = requiredRole;
    }

    @Override
    public void onComponentEvent(AttachEvent event) {
        Component component = event.getSource();
        VaadinSession session = VaadinSession.getCurrent();

        if (session == null) {
            component.setVisible(false);
            return;
        }

        SecurityContext secContext = SecurityContext.getHttp(VaadinSessionBridge.toHttpSession(session), appConfig, requiredRealmId);
        if (!secContext.isAuthenticated()) {
            component.setVisible(false);
            return;
        }

        if (requiredRole != null && requiredRole != Role.GUEST) {
            boolean hasRole = Roles.hasRole(requiredRealmId, secContext.getUserId(), requiredRole);
            if (!hasRole) {
                component.setVisible(false);
            }
        }
    }

    /**
     * Static helper to easily attach the guard to a sub-component.
     */
    public static void protect(Component component, AppConfig appConfig, String realmId, Role requiredRole) {
        component.addAttachListener(new SecurityAttachListener(appConfig, realmId, requiredRole));
    }
}
