package com.projectt48.T10.testingView;

import com.vaadin.flow.component.UI;
import com.vaadin.flow.server.ServiceInitEvent;
import com.vaadin.flow.server.VaadinServiceInitListener;

public class PrismMenuService implements VaadinServiceInitListener {

    @Override
    public void serviceInit(ServiceInitEvent event) {
        event.getSource().addUIInitListener(uiInitEvent -> {
            UI ui = uiInitEvent.getUI();

            // 1. Register security filter

            // 2. Fully rebuild the menu on every navigation
            ui.addBeforeEnterListener(beforeEnterEvent -> {
                ui.getChildren()
                        .filter(MenuPart.class::isInstance)
                        .toList()
                        .forEach(ui::remove);

                MenuPart menuPart = new MenuPart();
                ui.addComponentAsFirst(menuPart.getMenuPrism());
            });
        });
    }
}
