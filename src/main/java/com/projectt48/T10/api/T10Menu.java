package com.projectt48.T10.api;

import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.records.AccountMenu;
import com.projectt48.T10.records.MenuEntry;
import com.projectt48.T10.view.MenuActions;
import com.projectt48.T10.view.RealmSwitcherMenu;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

/**
 * The account menu: the realms the visitor is signed in to and those they can sign in to, the way
 * to the administration panel, and logging out.
 * <p>
 * Three ways to have it, from the least to the most work:
 * <ul>
 * <li>do nothing — T10 floats its own menu over every page;</li>
 * <li>{@link #create()} — T10's menu, placed in the application's layout;</li>
 * <li>{@link #accountMenu(VaadinSession)} with {@link #open}, {@link #logout} and
 * {@link #logoutAll} — the application draws its own, T10 supplying what to show and what each
 * choice does ({@link #setAutomaticPlacement} off, so that T10's menu stays away).</li>
 * </ul>
 */
public final class T10Menu {

    private static volatile boolean automaticPlacement = true;

    private T10Menu() {
    }

    // ===== Placement =====

    /** Turns T10's own floating menu on or off. */
    public static void setAutomaticPlacement(boolean enabled) {
        automaticPlacement = enabled;
    }

    public static boolean isAutomaticPlacement() {
        return automaticPlacement;
    }

    /**
     * T10's menu, for the application to place in its own layout — a header, a side bar, its
     * navigation. It keeps itself current: drawn again when attached and after each navigation.
     */
    public static Component create() {
        RealmSwitcherMenu menu = new RealmSwitcherMenu();
        menu.setEmbedded(true);
        return menu;
    }

    // ===== The menu as data =====

    /**
     * What the menu holds for this session: the sections that have rows, in the order ADMIN, DEV,
     * ACTIVE, AVAILABLE, each row labelled in the language of the realm the visitor is working in.
     * <p>
     * A snapshot — read it again after a navigation or a login, as the page it sits on changes.
     * {@link AccountMenu#empty()} while T10 is still starting, and when no realm has anything to
     * offer.
     */
    public static AccountMenu accountMenu(HttpSession session) {
        return MenuModel.of(session);
    }

    /** VaadinSession overload of {@link #accountMenu(HttpSession)}. */
    public static AccountMenu accountMenu(VaadinSession session) {
        return accountMenu(VaadinSessionBridge.toHttpSession(session));
    }

    // ===== What a choice does =====

    /**
     * Chooses a row, in the Vaadin request of the visitor who chose it: a panel opens, a realm they
     * are signed in to resumes, one they are not goes to login — and comes back to the page they
     * were on once signed in.
     * <p>
     * Nothing here grants anything: the page reached applies its own checks.
     *
     * @throws IllegalArgumentException the entry names a realm that does not exist
     */
    public static void open(MenuEntry entry) {
        MenuActions.open(entry);
    }

    /**
     * Logs the visitor out of one realm: of the page they are on, it leaves for the landing page;
     * of another realm, the page reloads.
     *
     * @throws IllegalArgumentException the entry is not a realm the visitor is signed in to
     * ({@link MenuEntry#canLogout()})
     */
    public static void logout(MenuEntry entry) {
        MenuActions.logout(entry);
    }

    /** Logs the visitor out of every realm and leaves for the landing page. */
    public static void logoutAll() {
        MenuActions.logoutAll();
    }
}
