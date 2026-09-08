package com.projectt48.T10.security;

import com.projectt48.T10.api.AccountModuleInitializer;
import com.projectt48.T10.records.PrefInitialiseCommon;
import com.projectt48.T10.view.RealmSwitcherMenu;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.server.ServiceInitEvent;
import com.vaadin.flow.server.VaadinServiceInitListener;

public class AccountSecurityInitializer implements VaadinServiceInitListener {

    private final AccountSecurityFilter securityFilter = new AccountSecurityFilter();

    @Override
    public void serviceInit(ServiceInitEvent event) {
        PrefInitialiseCommon common = TargetUrlCache.getInitialiseCommon();
        if (common == null) {
            common = AccountModuleInitializer.getInitialiseCommon();
        }
        TargetUrlCache.setInitialiseCommon(event.getSource().getContext(), common);
        event.getSource().addUIInitListener(uiInitEvent -> {
            UI ui = uiInitEvent.getUI();

            // 1. Register security filter
            ui.addBeforeEnterListener(securityFilter);

            // 2. Fully rebuild the menu on every navigation
            ui.addBeforeEnterListener(beforeEnterEvent -> {
                ui.getChildren()
                        .filter(RealmSwitcherMenu.class::isInstance)
                        .toList()
                        .forEach(ui::remove);

                RealmSwitcherMenu realmSwitcherMenu = new RealmSwitcherMenu();
                realmSwitcherMenu.buildMenu();
                ui.addComponentAsFirst(realmSwitcherMenu);
            });
        });
    }
}