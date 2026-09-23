package com.projectt48.T10.security;

import com.projectt48.T10.api.RealmRegister;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.records.PrefInitialiseCommon;
import com.projectt48.T10.view.RealmSwitcherMenu;
import com.projectt48.T10.view.ViewErrorHandler;
import com.projectt48.T10.view.part.ReadyOrdersPopup;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.server.ServiceInitEvent;
import com.vaadin.flow.server.VaadinServiceInitListener;

public class AccountSecurityInitializer implements VaadinServiceInitListener {

    private final AccountSecurityFilter securityFilter = new AccountSecurityFilter();

    @Override
    public void serviceInit(ServiceInitEvent event) {
        PrefInitialiseCommon common = TargetUrlCache.getInitialiseCommon();
        if (common == null) {
            common = RealmRegister.getInitialiseCommon();
        }
        TargetUrlCache.setInitialiseCommon(event.getSource().getContext(), common);

        // Pure websocket push would carry the browser's messages past the HTTP filter: refused
        // outright when declared, and closed tab by tab when set in code (PushTransportGuard).
        PushTransportGuard.refuseDeclaredWebsocket(event.getSource().getContext());
        event.addVaadinRequestInterceptor(new PushTransportGuard());

        // A realm closing reloads, through push, the tabs it leaves without the right to stay open.
        SecurityContext.onRealmClosed(new StaleTabReloader());

        // The mirror: a realm opening takes the session's other tabs off its login page, through
        // push (LoginTabReloader).
        SecurityContext.onRealmOpened(new LoginTabReloader());

        // Whatever a T10 screen fails to catch still ends in a snackbar (ViewErrorHandler).
        event.getSource().addSessionInitListener(sessionInit -> sessionInit.getSession()
                .setErrorHandler(new ViewErrorHandler(sessionInit.getSession().getErrorHandler())));

        event.getSource().addUIInitListener(uiInitEvent -> {
            UI ui = uiInitEvent.getUI();

            // Asked again for each new tab: the AppShell is not guaranteed to be registered yet
            // when the service starts, and it always is once a tab is being created.
            PushTransportGuard.refuseDeclaredWebsocket(uiInitEvent.getSource().getContext());

            // 0. Declared from its creation: Vaadin creates a tab in one request and navigates it
            // in the next (JavaScriptBootstrapHandler), and ServletSecurityFilter refuses any tab
            // nobody declared (OpenTabs).
            OpenTabs.declare(ui, OpenTabs.Requirement.NONE);
            OpenTabs.forgetOnDetach(ui);

            // 1. Register security filter
            ui.addBeforeEnterListener(securityFilter);

            // 2. T10's floating account menu.
            ui.addBeforeEnterListener(beforeEnterEvent -> {
                if (RealmSwitcherMenu.isAutomaticPlacement()
                        && ui.getChildren().noneMatch(RealmSwitcherMenu.class::isInstance)) {
                    ui.addComponentAsFirst(new RealmSwitcherMenu());
                }
            });

            // 3. What the orders placed before this connection bring, on the first page it shows.
            ui.addAfterNavigationListener(afterNavigationEvent -> ReadyOrdersPopup.offer(ui));
        });
    }
}
