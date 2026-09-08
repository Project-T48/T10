package com.projectt48.T10.view;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.composant.MenuT10;
import com.projectt48.T10.enums.GroupColor;
import com.projectt48.T10.enums.GroupType;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.MenuItem;
import com.projectt48.T10.records.PublicUserInfo;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.server.VaadinSession;

import java.util.List;
import java.util.Optional;

public class RealmSwitcherMenu extends Composite<Div> {

    /**
     * Session attribute key for the realm currently being logged into.
     */
    public static final String ATTR_PENDING_REALM = "PENDING_LOGIN_REALM_ID";
    private final MenuT10 menuT10;

    public RealmSwitcherMenu() {
        this.menuT10 = new MenuT10(this::handleLogoutAll);
        menuT10.clear();
        getContent().add(menuT10);
    }

    /**
     * Rebuilds the list of all registered realms as MenuT10 items.
     */
    public void buildMenu() {
        menuT10.clear();
        VaadinSession session = VaadinSession.getCurrent();
        List<AppConfig> allConfigs = Realms.getAllRealmIds().stream()
                .map(Realms::getRealmConfig)
                .flatMap(Optional::stream)
                .toList();
        boolean adminCenter = false;
        if (allConfigs.isEmpty()) {
            return;
        }

        // contructution du admin center :

        for (AppConfig config : allConfigs) {
            String realmId = config.getRealmId();
            boolean isAuth = Auth.isAuthenticated(realmId, session);

            if (!adminCenter && isAuth) {
                // Reached only when isAuth is true, which is what makes getCurrentUser safe to
                // read here: it stays present through AWAITING_2FA, so on its own it would not
                // prove the second factor was ever completed.
                String idUser = Accounts.getCurrentUser(realmId, session)
                        .map(PublicUserInfo::idUser)
                        .orElse(null);
                boolean hasRole = idUser != null && Roles.hasRole(realmId, idUser, Role.ADMIN);
                if (hasRole) {
                    menuT10.addItem(new MenuItem(
                            GroupType.ADMIN,
                            GroupColor.ORANGE,
                            Prefs.translate(config.getRealmId(), I18nName.account.getValue(), "T10AdminCenterMenuLabel", session),
                            false,
                            () -> {
                                Realms.setRequestedRealm(realmId, VaadinSession.getCurrent());
                                UI.getCurrent().navigate("adminCenter");
                            },
                            null
                    ));
                    adminCenter = true;
                    break;
                }

            }
        }

        for (AppConfig config : allConfigs) {
            String realmId = config.getRealmId();
            boolean isAuth = Auth.isAuthenticated(realmId, session);

            // A technical realm (see AppConfig#isTechnicalRealm) is never a destination — it owns
            // no accounts. Checked explicitly rather than relying on the login/self-registration
            // combination below to hide it incidentally.
            if (config.isTechnicalRealm()) {
                continue;
            }

            // Realm with login disabled (AppConfig.isLoginAllowed): hidden from the menu unless
            // already authenticated there, so an existing session can still log out.
            if (!config.isLoginAllowed() && !isAuth && !config.isSelfRegistrationAllowed()) {
                continue;
            }


            GroupType groupType = isAuth ? GroupType.ACTIFS : GroupType.DISPO;
            GroupColor groupColor = isAuth ? GroupColor.GREEN : GroupColor.RED;

            // Main action = access/login, secondary = logout
            Runnable mainAction;
            Runnable subAction;


            if (isAuth) {
                mainAction = () -> {
                    Realms.setRequestedRealm(realmId, VaadinSession.getCurrent());
                    UI.getCurrent().navigate("resumeAccount");
                };
                subAction = () -> handleLogout(realmId);
            } else {
                mainAction = () -> {
                    Realms.setRequestedRealm(realmId, VaadinSession.getCurrent());
                    handleLogin(session, realmId, eventLocationPath());
                };
                subAction = null;
            }

            MenuItem item = new MenuItem(
                    groupType,
                    groupColor,
                    config.getAppName(),
                    false,
                    mainAction,
                    subAction
            );

            menuT10.addItem(item);
        }
    }

    /**
     * Logs out of a specific realm.
     */
    private void handleLogout(String realmId) {
        Auth.logout(realmId, VaadinSession.getCurrent());
        UI.getCurrent().getPage().reload();
    }

    private void handleLogoutAll() {
        Auth.logoutAll(VaadinSession.getCurrent());
        UI.getCurrent().getPage().reload();
    }

    /**
     * Redirects to the login view for the selected realm.
     */
    private void handleLogin(VaadinSession session, String realmId, String currentPath) {
        session.setAttribute(ATTR_PENDING_REALM, realmId);
        Realms.setReturnLocation(realmId, currentPath, session);
        UI.getCurrent().navigate("login");
    }

    private String eventLocationPath() {
        return UI.getCurrent().getInternals().getActiveViewLocation().getPath();
    }
}