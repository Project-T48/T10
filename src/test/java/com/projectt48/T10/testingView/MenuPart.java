package com.projectt48.T10.testingView;

import com.projectt48.T10.enums.Role;
import com.projectt48.vaadinUi.records.NavMenuItem;
import com.projectt48.vaadinUi.vaadinComposant.navigation.Navigation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MenuPart {

    private final Navigation menuPrism;

    public MenuPart() {
        this.menuPrism = new Navigation(buildMenu());
        this.menuPrism.setTitle("globalEncrypt - Prism");
    }

    public Navigation getMenuPrism() {
        return menuPrism;
    }

    /**
     * Construit la liste des éléments de navigation du menu Prism.
     */
    private List<NavMenuItem> buildMenu() {
        List<NavMenuItem> items = new ArrayList<>();
        Set<Role> processedRoles = new HashSet<>();

        for (RoutePrism routePrism : RoutePrism.values()) {
            Role role = routePrism.getRole();

            // Ajoute l'élément principal (mainItem) une seule fois par rôle
            if (processedRoles.add(role)) {
                items.add(new NavMenuItem(
                        role.name(),
                        role.name(),
                        NavMenuItem.idNav.mainItem,
                        role.name()
                ));
            }

            // Ajoute le sous-élément (item) rattaché à son rôle parent
            items.add(new NavMenuItem(
                    routePrism.getValue(),
                    routePrism.name(),
                    NavMenuItem.idNav.item,
                    routePrism.name(),
                    role.name() // parentUrl
            ));
        }

        return items;
    }
}