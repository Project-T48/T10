package com.projectt48.T10.api;

import com.projectt48.T10.context.StartupGate;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.MenuSection;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.records.AccountMenu;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.MenuEntry;
import com.projectt48.T10.records.RealmIcon;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * What the account menu holds for a session: read from the session in {@link #of}, decided in
 * {@link #build}, which touches nothing but its arguments.
 */
final class MenuModel {

    /** The text of a key, for a realm's bundle and the visitor's language. */
    @FunctionalInterface
    interface Labels {
        String text(String realmId, String key);
    }

    private MenuModel() {
    }

    /** The menu of this session — {@link AccountMenu#empty()} while T10 is still starting. */
    static AccountMenu of(HttpSession session) {
        // A page can be served before T10 has finished starting (see StartupGate): every call
        // below would reach an uninitialised AppContext.
        if (!StartupGate.isReady()) {
            return AccountMenu.empty();
        }
        List<AppConfig> configs = Realms.getAllRealmIds().stream()
                .map(Realms::getRealmConfig)
                .flatMap(Optional::stream)
                .toList();
        if (configs.isEmpty()) {
            return AccountMenu.empty();
        }
        Set<String> signedIn = new HashSet<>();
        for (AppConfig config : configs) {
            if (Auth.isAuthenticated(config.getRealmId(), session)) {
                signedIn.add(config.getRealmId());
            }
        }
        String current = Realms.getCurrentRealmId(session);
        return build(configs, signedIn,
                // The administration opens to a moderator too: each page then asks its own permission.
                firstOf(configs, Roles.authenticatedRealmsWithRole(session, Role.MODERATOR)),
                firstOf(configs, Roles.authenticatedRealmsWithRole(session, Role.DEV)),
                current,
                (realmId, key) -> Prefs.translate(realmId, I18nName.account.getValue(), key, session),
                realmId -> Realms.getRealmIcon(realmId).orElse(null));
    }

    /** The first realm of {@code configs}, in their order, that {@code candidates} names. */
    private static @Nullable String firstOf(List<AppConfig> configs, List<String> candidates) {
        for (AppConfig config : configs) {
            if (candidates.contains(config.getRealmId())) {
                return config.getRealmId();
            }
        }
        return null;
    }

    /** The same, without icons. */
    static AccountMenu build(List<AppConfig> configs, Set<String> signedIn, @Nullable String adminRealm,
                             @Nullable String devRealm, String currentRealmId, Labels labels) {
        return build(configs, signedIn, adminRealm, devRealm, currentRealmId, labels, realmId -> null);
    }

    /**
     * @param configs every realm, in registration order
     * @param signedIn the realms the session is authenticated on
     * @param adminRealm the realm the administration panel is offered through, if any
     * @param devRealm the realm the developer panel is offered through, if any
     * @param currentRealmId the realm of the page the visitor is on
     * @param icons what stands for each realm, null for nothing
     */
    static AccountMenu build(List<AppConfig> configs, Set<String> signedIn, @Nullable String adminRealm,
                             @Nullable String devRealm, String currentRealmId, Labels labels,
                             Function<String, RealmIcon> icons) {
        Map<MenuSection, List<MenuEntry>> bySection = new EnumMap<>(MenuSection.class);
        if (adminRealm != null) {
            bySection.computeIfAbsent(MenuSection.ADMIN, s -> new ArrayList<>()).add(new MenuEntry(
                    MenuSection.ADMIN, adminRealm, labels.text(adminRealm, "T10AdminCenterMenuLabel"), false));
        }
        if (devRealm != null) {
            bySection.computeIfAbsent(MenuSection.DEV, s -> new ArrayList<>()).add(new MenuEntry(
                    MenuSection.DEV, devRealm, labels.text(devRealm, "T10DevCenterMenuLabel"), false));
        }

        for (AppConfig config : configs) {
            String realmId = config.getRealmId();
            boolean isSignedIn = signedIn.contains(realmId);

            // A technical realm (see AppConfig#isTechnicalRealm) is never a destination.
            if (config.isTechnicalRealm()) {
                continue;
            }
            // Login disabled: hidden unless already signed in, so that an existing session can
            // still log out, or unless the realm still takes registrations.
            if (!config.isLoginAllowed() && !isSignedIn && !config.isSelfRegistrationAllowed()) {
                continue;
            }
            MenuSection section = isSignedIn ? MenuSection.ACTIVE : MenuSection.AVAILABLE;
            bySection.computeIfAbsent(section, s -> new ArrayList<>())
                    .add(new MenuEntry(section, realmId, config.getAppName(), realmId.equals(currentRealmId),
                            icons.apply(realmId)));
        }

        List<AccountMenu.Group> groups = new ArrayList<>();
        bySection.forEach((section, entries) ->
                groups.add(new AccountMenu.Group(section, labels.text(currentRealmId, section.getLabelKey()), entries)));
        if (groups.isEmpty()) {
            return AccountMenu.empty();
        }
        return new AccountMenu(
                labels.text(currentRealmId, "T10MenuTitle"),
                labels.text(currentRealmId, "T10MenuToggle"),
                groups,
                labels.text(currentRealmId, "T10MenuLogout"),
                labels.text(currentRealmId, "T10MenuLogoutAll"));
    }
}
