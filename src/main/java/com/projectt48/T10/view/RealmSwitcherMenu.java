package com.projectt48.T10.view;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.composant.MenuT10;
import com.projectt48.T10.context.StartupGate;
import com.projectt48.T10.enums.GroupColor;
import com.projectt48.T10.enums.GroupType;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.MenuItem;
import com.projectt48.T10.records.PublicUserInfo;
import com.vaadin.flow.component.AttachEvent;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.router.AfterNavigationEvent;
import com.vaadin.flow.router.AfterNavigationObserver;
import com.vaadin.flow.server.VaadinSession;

import java.util.List;
import java.util.Optional;

/**
 * The account menu, in two forms: T10's own floating menu, which AccountSecurityInitializer adds to
 * every page, and a menu the application places in its layout (AccountMenu#create — "embedded").
 * <p>
 * Keeps itself current wherever it sits: rebuilt when attached and after every navigation. That
 * used to be the placing code's job — AccountSecurityInitializer discarded the menu and built a new
 * one on each navigation — and a menu living in an application's layout would never have got it.
 * <p>
 * Never two at once: the floating menu steps aside wherever the page carries an embedded one (see
 * refreshAutomatic).
 */
public class RealmSwitcherMenu extends Composite<Div> implements AfterNavigationObserver {

    // See AccountMenu#setAutomaticPlacement. volatile: written by the application's startup code,
    // read on request threads.
    private static volatile boolean automaticPlacement = true;

    private final MenuT10 menuT10;
    // Placed by the application (AccountMenu#create) rather than added by T10.
    private boolean embedded;

    public RealmSwitcherMenu() {
        this.menuT10 = new MenuT10(this::handleLogoutAll);
        menuT10.clear();
        getContent().add(menuT10);
    }

    public static void setAutomaticPlacement(boolean enabled) {
        automaticPlacement = enabled;
    }

    public static boolean isAutomaticPlacement() {
        return automaticPlacement;
    }

    /**
     * See AccountMenu#create: placed by the application, kept in the page flow, and never doubled by
     * T10's floating menu.
     */
    public void setEmbedded(boolean embedded) {
        this.embedded = embedded;
        menuT10.setEmbedded(embedded);
    }

    @Override
    protected void onAttach(AttachEvent attachEvent) {
        super.onAttach(attachEvent);
        UI ui = attachEvent.getUI();
        if (embedded) {
            // At once, not at the next navigation: an application builds the layout holding its menu
            // after T10 has already added the floating one to the page.
            ui.getChildren()
                    .filter(child -> child instanceof RealmSwitcherMenu menu && !menu.embedded)
                    .forEach(child -> child.setVisible(false));
            buildMenu();
        } else {
            refreshAutomatic(ui);
        }
    }

    @Override
    public void afterNavigation(AfterNavigationEvent event) {
        if (embedded) {
            buildMenu();
        } else {
            getUI().ifPresent(this::refreshAutomatic);
        }
    }

    /**
     * T10's floating menu shows — and is rebuilt — only where it is wanted: automatic placement still
     * on, and no menu placed by the application anywhere in the page. Hidden, not removed: T10's own
     * screens (login, account, panels) sit outside the application's layout and carry no placed menu,
     * so the floating one comes back there.
     * <p>
     * Decided after every navigation, not only when T10 adds the menu. An application places its
     * menu, or turns automatic placement off, from a layout built after T10 had already added this
     * one to the page — and both menus stayed.
     */
    private void refreshAutomatic(UI ui) {
        boolean shown = automaticPlacement && !embeddedMenuAttached(ui);
        setVisible(shown);
        if (shown) {
            buildMenu();
        }
    }

    /**
     * Whether a menu placed by the application is anywhere under {@code root} — inside its layout,
     * never as a direct child of the UI.
     */
    static boolean embeddedMenuAttached(Component root) {
        return root.getChildren().anyMatch(child ->
                (child instanceof RealmSwitcherMenu menu && menu.embedded) || embeddedMenuAttached(child));
    }

    /**
     * Rebuilds the list of all registered realms as MenuT10 items.
     */
    public void buildMenu() {
        menuT10.clear();
        VaadinSession session = VaadinSession.getCurrent();
        // Nothing to list yet: no session to read, or attached before T10 finished starting (a page
        // can be served first, see StartupGate), where every call below would reach an
        // uninitialised AppContext. Left empty; the first navigation after startup fills it.
        if (session == null || !StartupGate.isReady()) {
            return;
        }
        List<AppConfig> allConfigs = Realms.getAllRealmIds().stream()
                .map(Realms::getRealmConfig)
                .flatMap(Optional::stream)
                .toList();
        if (allConfigs.isEmpty()) {
            return;
        }

        // The menu's own words, in the language of the realm the visitor is working in.
        String currentRealmId = Realms.getCurrentRealmId(session);
        menuT10.setTranslator(key -> Prefs.translate(currentRealmId, I18nName.account.getValue(), key, session));

        // One entry per panel, offered from the first realm the session is authenticated on where
        // the account holds that panel's role — the panel then opens on that realm. The DEV entry is
        // what gives a DEV account without ADMIN a way in: the admin panel's button to the dev panel
        // only ever helped someone holding both roles.
        firstAuthenticatedRealmWithRole(allConfigs, session, Role.ADMIN).ifPresent(realmId -> menuT10.addItem(new MenuItem(
                GroupType.ADMIN,
                GroupColor.ORANGE,
                Prefs.translate(realmId, I18nName.account.getValue(), "T10AdminCenterMenuLabel", session),
                false,
                () -> openPanel(realmId, AdminCenter.class),
                null
        )));
        firstAuthenticatedRealmWithRole(allConfigs, session, Role.DEV).ifPresent(realmId -> menuT10.addItem(new MenuItem(
                GroupType.DEV,
                GroupColor.BLUE,
                Prefs.translate(realmId, I18nName.account.getValue(), "T10DevCenterMenuLabel", session),
                false,
                () -> openPanel(realmId, DevCenter.class),
                null
        )));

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
     * The first realm this session is authenticated on where its account holds the role.
     * <p>
     * Only realms where {@code isAuthenticated} holds are asked, and that is what makes
     * {@code getCurrentUser} safe to read here: it stays present through AWAITING_2FA, so on its
     * own it would not prove the second factor was ever completed.
     */
    private static Optional<String> firstAuthenticatedRealmWithRole(List<AppConfig> configs, VaadinSession session, Role role) {
        for (AppConfig config : configs) {
            String realmId = config.getRealmId();
            if (!Auth.isAuthenticated(realmId, session)) {
                continue;
            }
            String idUser = Accounts.getCurrentUser(realmId, session)
                    .map(PublicUserInfo::idUser)
                    .orElse(null);
            if (idUser != null && Roles.hasRole(realmId, idUser, role)) {
                return Optional.of(realmId);
            }
        }
        return Optional.empty();
    }

    private static void openPanel(String realmId, Class<? extends Component> panel) {
        Realms.setRequestedRealm(realmId, VaadinSession.getCurrent());
        UI.getCurrent().navigate(panel);
    }

    /**
     * Logs out of a specific realm.
     * <p>
     * Reloading in place is right only while the page still leads somewhere: on a page of the realm
     * just left — "Mon compte" is the usual one, since that is where the menu was open — the reload
     * lands on a private route the session no longer holds, and T10 answers with the login form.
     * Somebody who just chose to leave is then asked to come back in, which reads as the logout
     * having failed.
     */
    private void handleLogout(String realmId) {
        VaadinSession session = VaadinSession.getCurrent();
        boolean leavingTheCurrentPage = realmId.equals(Realms.getCurrentRealmConfig(session).getRealmId());
        Auth.logout(realmId, session);
        if (leavingTheCurrentPage) {
            leaveForLandingPage();
        } else {
            // Another realm's page: it is still this session's to read, and a reload keeps the
            // visitor where they were, with the menu simply showing one realm less.
            UI.getCurrent().getPage().reload();
        }
    }

    private void handleLogoutAll() {
        Auth.logoutAll(VaadinSession.getCurrent());
        // Nothing private is reachable any more, whichever page this was.
        leaveForLandingPage();
    }

    /**
     * Leaves for the landing page with a page load, not a navigation: the new page must build its
     * own context rather than inherit the one of the page being left (see loginView, same move).
     */
    private void leaveForLandingPage() {
        String landing = Realms.defaultLandingPath();
        UI.getCurrent().getPage().setLocation(landing.isEmpty() ? "./" : landing);
    }

    /**
     * Redirects to the login view for the selected realm.
     */
    private void handleLogin(VaadinSession session, String realmId, String currentPath) {
        Realms.setReturnLocation(realmId, currentPath, session);
        UI.getCurrent().navigate("login");
    }

    /** Where the visitor is now, query string included — it is where login sends them back. */
    private String eventLocationPath() {
        return UI.getCurrent().getInternals().getActiveViewLocation().getPathWithQueryParameters();
    }
}
