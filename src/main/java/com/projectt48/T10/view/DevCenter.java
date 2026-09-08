package com.projectt48.T10.view;

import com.projectt48.T10.enums.Role;
import com.projectt48.T10.interfaces.AccountRealm;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.router.Route;

import java.util.Optional;

import static com.projectt48.T10.enums.RouteAccess.PRIVATE;

/**
 * The developer panel: what touches the INSTALLATION rather than a realm's users — where the data
 * lives (database target), moving it wholesale (transfer), how the realm itself is declared, and
 * T10's own documentation.
 * <p>
 * A separate route rather than hidden tabs on {@link AdminCenter}: an account without
 * {@link Role#DEV} is refused the navigation by AccountSecurityFilter and never reaches the screens
 * at all. What that separation is worth, and what it is not, is spelled out on {@link Role#DEV} —
 * in short, it separates responsibilities and accidents, not attackers.
 */
@Route("devCenter")
@AccountRealm(access = PRIVATE, bindsRealm = false, anyRealm = true, requiredRoleForNoPublicAccess = Role.DEV)
public class DevCenter extends AdminPanelBase {

    @Override
    protected Role panelRole() {
        return Role.DEV;
    }

    @Override
    protected String titleKey() {
        return "T10PageTitleDev";
    }

    @Override
    protected Optional<Class<? extends Component>> counterpartView() {
        return Optional.of(AdminCenter.class);
    }

    @Override
    protected String counterpartLabelKey() {
        return "T10DevGoToAdminPanel";
    }
}
