package com.projectt48.T10.view;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.server.DefaultErrorHandler;
import com.vaadin.flow.server.ErrorEvent;
import com.vaadin.flow.server.ErrorHandler;
import com.vaadin.flow.server.VaadinSession;

import java.util.Optional;

/**
 * The last word of every T10 screen, an uncaught exception ending in a snackbar rather than in
 * silence, while errors from the application's own components go to the handler it had.
 */
public final class ViewErrorHandler implements ErrorHandler {

    private final ErrorHandler previous;

    public ViewErrorHandler(ErrorHandler previous) {
        this.previous = previous != null ? previous : new DefaultErrorHandler();
    }

    @Override
    public void error(ErrorEvent event) {
        UI ui = UI.getCurrent();
        if (ui == null || !raisedByT10(event.getComponent())) {
            previous.error(event);
            return;
        }
        LogAPI.error("ViewErrorHandler", "[T10] Erreur non traitée dans un écran T10", event.getThrowable());
        String realmId = Optional.ofNullable(Realms.getCurrentRealmConfig(VaadinSession.getCurrent()))
                .map(AppConfig::getRealmId)
                .orElse(null);
        new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarUnexpectedError",
                VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
    }

    /** Whether the component, or one it sits in, is T10's. */
    private static boolean raisedByT10(Optional<Component> component) {
        Optional<Component> current = component;
        while (current.isPresent()) {
            if (current.get().getClass().getName().startsWith("com.projectt48.T10.")) {
                return true;
            }
            current = current.get().getParent();
        }
        return false;
    }
}
