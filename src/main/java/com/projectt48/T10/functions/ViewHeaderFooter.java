package com.projectt48.T10.functions;

import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.vaadinUi.vaadinComposant.maincontent.MainContent;
import com.vaadin.flow.component.Component;

/**
 * Resolves a realm's optional header/footer (see
 * {@link com.projectt48.T10.interfaces.ViewHeaderFooterSupport}) and orders them around a view's own
 * content.
 * <p>
 * Every call into host code goes through {@link #resolve}, which swallows RuntimeException and
 * returns null. That is the whole point of this class existing rather than the views calling the
 * realm directly: a host header that throws would otherwise abort the login view — the one page
 * that must render even when the rest of the application is broken, because it is the way back
 * in. Losing the decoration is a visible but survivable failure; losing login is not.
 */
public final class ViewHeaderFooter {

    private ViewHeaderFooter() {
        // utility class
    }


    public static MainContent mainContent(AppConfig realmConfig, Component... children) {
        return MainContent.withHeaderFooter(resolve(realmConfig, true), resolve(realmConfig, false), children);
    }

    private static Component resolve(AppConfig realmConfig, boolean header) {
        if (realmConfig == null || realmConfig.getRealmClass() == null) {
            return null;
        }
        try {
            FullRealmDefinition definition = Definitions.of(realmConfig.getRealmClass());
            return header ? definition.createHeader() : definition.createFooter();
        } catch (RuntimeException e) {
            LogAPI.warn("ViewHeaderFooter", "[T10] " + (header ? "createHeader()" : "createFooter()")
                    + " a échoué pour le realm [" + realmConfig.getRealmId() + "] : " + e.getMessage()
                    + " — la vue est rendue sans cette décoration.");
            return null;
        }
    }
}
