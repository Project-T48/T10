package com.projectt48.T10.view;

import com.projectt48.T10.enums.Role;
import com.projectt48.T10.interfaces.AccountRealm;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.router.Route;

import java.util.Optional;

import static com.projectt48.T10.enums.RouteAccess.PRIVATE;

/**
 * The administration panel: what touches a realm's users and settings.
 * <p>
 * Its counterpart, {@link DevCenter}, holds what touches the installation itself. The pages of each
 * are declared once, on AdminPageDisplay.
 */
@Route("adminCenter")
@AccountRealm(access = PRIVATE, bindsRealm = false, anyRealm = true, requiredRoleForNoPublicAccess = Role.ADMIN)
public class AdminCenter extends AdminPanelBase {

    @Override
    protected Role panelRole() {
        return Role.ADMIN;
    }

    @Override
    protected String titleKey() {
        return "T10PageTitleAdmin";
    }

    @Override
    protected Optional<Class<? extends Component>> counterpartView() {
        return Optional.of(DevCenter.class);
    }

    @Override
    protected String counterpartLabelKey() {
        return "T10AdminGoToDevPanel";
    }
}
