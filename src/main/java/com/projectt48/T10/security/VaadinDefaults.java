package com.projectt48.T10.security;

import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.server.Constants;
import com.vaadin.flow.server.InitParameters;
import jakarta.annotation.Nullable;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletRegistration;

import java.util.List;
import java.util.Map;

/** The Vaadin setting T10 relies on, filled in when the host left it unset. */
final class VaadinDefaults {

    /** One Vaadin setting and the value T10 gives it by default. */
    record Default(String parameter, String value, String effect) {

        /** The system property Vaadin reads for it. */
        String systemProperty() {
            return Constants.VAADIN_PREFIX + parameter;
        }
    }

    static final Default HEARTBEAT_INTERVAL = new Default(InitParameters.SERVLET_PARAMETER_HEARTBEAT_INTERVAL,
            "60", "un onglet dont le realm est fermé quitte l'écran en une minute au plus");

    private VaadinDefaults() {
        // utility class
    }

    /**
     * Sets each default the host left unset.
     *
     * @param context the application's servlet context, or null when there is none
     */
    static void fillGaps(@Nullable ServletContext context) {
        for (Default setting : List.of(HEARTBEAT_INTERVAL)) {
            if (!setByHost(setting, context)) {
                System.setProperty(setting.systemProperty(), setting.value());
                LogAPI.info("VaadinDefaults", "[T10] " + setting.systemProperty() + "=" + setting.value()
                        + " : " + setting.effect() + ".");
            }
        }
    }

    /** Whether the setting already has a value, in any of the places Vaadin reads it from. */
    static boolean setByHost(Default setting, @Nullable ServletContext context) {
        if (System.getProperty(setting.systemProperty()) != null) {
            return true;
        }
        if (context == null) {
            return false;
        }
        if (context.getInitParameter(setting.parameter()) != null) {
            return true;
        }
        Map<String, ? extends ServletRegistration> registrations = context.getServletRegistrations();
        if (registrations == null) {
            return false;
        }
        for (Map.Entry<String, ? extends ServletRegistration> entry : registrations.entrySet()) {
            if (entry.getValue().getInitParameter(setting.parameter()) != null
                    && VaadinProtocol.isVaadinServlet(ServletTarget.byName(context, entry.getKey()))) {
                return true;
            }
        }
        return false;
    }
}
