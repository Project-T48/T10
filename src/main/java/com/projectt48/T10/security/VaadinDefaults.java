package com.projectt48.T10.security;

import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.server.Constants;
import com.vaadin.flow.server.InitParameters;
import jakarta.annotation.Nullable;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletRegistration;

import java.util.List;
import java.util.Map;

/**
 * The Vaadin setting T10 relies on, filled in when the host left it unset.
 * <ul>
 *   <li><b>{@code heartbeatInterval=60}</b> seconds (Vaadin: 300). A tab whose realm has closed is
 *       refused at its next request (ServletSecurityFilter); for a tab left alone, that request is
 *       its heartbeat, so this bounds how long it keeps showing a private page — a minute instead
 *       of five. Vaadin also releases a closed browser's tabs sooner: it drops a tab after 3.1
 *       missed heartbeats, about three minutes instead of fifteen.</li>
 * </ul>
 * <b>Not {@code closeIdleSessions}.</b> T10 used to set it too. It makes Vaadin close its own session
 * once no tab message has arrived for the HTTP session's timeout: a second idle clock, counting only
 * messages where RealmIdleExpiry also counts uploads, servlet calls and logins. The two raced. A tab
 * whose realm had expired went to the login page, or merely reloaded in place with its realm still
 * open, depending on which clock struck first; and a public page reloaded after the visited realm's
 * timeout for no reason at all. Realm expiry has needed no help from Vaadin since it moved into the
 * filter, so a tab now leaves the screen only when its realm closes. The cost: a session whose tab
 * stays open is kept alive by heartbeats, as in any Vaadin application — closing the tab releases
 * it. A host that wants Vaadin's closing sets it itself, and gets the race back.
 * <p>
 * <b>The host's choice wins, wherever it was made.</b> Vaadin reads a system property first, then the
 * servlet's init parameter, then the context parameter (AbstractPropertyConfiguration,
 * PropertyDeploymentConfiguration). T10 fills a gap with a system property — the one form every
 * container lets it set before Vaadin reads its configuration — and that same precedence means it
 * would override the host's parameters. So all three places are looked at first, and a value found
 * in any of them is left alone.
 * <p>
 * Run by T10ServletInitializer, before any servlet starts. Out of its sight: a Vaadin servlet the
 * host registers from code later on; such a host sets it as a system property.
 */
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
     * @param context the application's servlet context, or null when there is none — then only the
     *                system properties can show a host's choice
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
