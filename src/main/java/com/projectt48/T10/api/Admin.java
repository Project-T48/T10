package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.UserSearchResult;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

// =====================================================================
public final class Admin {
    private Admin() {
        // groupe statique, non instanciable
    }


    /**
     * Registers the bootstrap admin account on this realm. DIFFERS FROM registerAccount():
     * intentionally bypasses isSelfRegistrationAllowed() — admin bootstrap must work even when
     * public registration is closed — but applies the same validations otherwise (username
     * taken, email already registered, Password.isValid()). Fires both fireUserRegistered and
     * fireRoleChanged (registerAccount() only fires the former). Bootstrap use only: no
     * checkRegistrationAllowed() guard, this is not a public spam-exposed form.
     */
    /**
     * Turns T10's auto-created administrator account on or off. Host-side switch only: it is
     * deliberately absent from the admin panel and from any system property, so it can never be
     * flipped back on from a browser — that account's password is stored in plaintext in the
     * admin config file (see AdminAccountBootstrap), which is acceptable only for a first-run
     * bootstrap, not as something re-enablable by whoever reaches the panel.
     * <p>
     * Covers creation and login together: realms without a bootstrap account never get one, and
     * an account created before the switch was flipped is refused at login. Call before
     * register()/run() to prevent it existing at all; call later to neutralize an existing one.
     */
    public static void setBootstrapAdminEnabled(boolean enabled) {
        AdminAccountBootstrap.setEnabled(enabled);
    }


    public static boolean isBootstrapAdminEnabled() {
        return AdminAccountBootstrap.isEnabled();
    }


    public static Optional<String> registerAdminAccount(String realmId, String email, String username, String rawPassword) {
        if (KillSwitch.isEngaged()) {
            LogAPI.warn("Admin", "[T10] Bootstrap admin refusé sur " + realmId
                    + " : installation désactivée par l'exploitant (-D" + KillSwitch.PROPERTY + ").");
            return Optional.empty();
        }
        String idUser = AppContext.get().getUserService()
                .registerNewAccount(realmId, email, username, rawPassword, null, Role.ADMIN);
        ApiSupport.fireUserRegistered(realmId, ApiSupport.buildPublicUserInfo(realmId, idUser));
        Set<Role> after = AppContext.get().getRoleService().getRoles(realmId, idUser);
        ApiSupport.fireRoleChanged(realmId, idUser, EnumSet.noneOf(Role.class), after);
        return Optional.of(idUser);
    }


    // ===== User administration =====

    /**
     * Searches this realm's accounts by email, idUser or username, bounded by limit.
     * <p>
     * {@code adminIdUser} is the administrator performing the search, recorded for traceability
     * rather than used to filter — pass the acting admin, not the account being looked for.
     * <p>
     * Deliberately bounded and never "list everything": an account directory is exactly the kind
     * of surface that should not be dumpable in one call.
     */
    public static List<UserSearchResult> searchUsers(String realmId, String adminIdUser, String query, int limit) {
        return AppContext.get().getUserService().searchUsers(adminIdUser, realmId, query, limit);
    }


    /**
     * How many accounts this realm holds.
     */
    public static int countUsers(String realmId) {
        return AppContext.get().getUserService().countUsers(realmId);
    }


    /**
     * The block currently standing against this account, if any.
     * <p>
     * A GLOBAL block (every realm) outranks a realm-specific one, so the result may describe a
     * block that has nothing to do with the realmId asked about — read
     * {@link AccountBlock#idRealm()}, which is null in that case, before telling anyone which
     * realm they are blocked on.
     */
    public static Optional<AccountBlock> getActiveBlock(String realmId, String idUser) {
        return AppContext.get().getUserBlockService().getActiveBlock(idUser, realmId);
    }


    /**
     * Blocks an account for a duration. The holder keeps their credentials and their data; they
     * are refused at authentication, and an existing session is cut on its next navigation rather
     * than left running until it expires (see AccountSecurityFilter).
     *
     * @param realmId        the realm to block on, or null to block across every realm
     * @param idUser         the account being blocked
     * @param orderedBy      the administrator ordering it, kept so the decision stays attributable
     * @param durationMillis how long, or -1 for a block with no end date
     */
    public static void blockAccount(String realmId, String idUser, String orderedBy, long durationMillis) {
        AppContext.get().getUserBlockService().setBlock(idUser, realmId, orderedBy, durationMillis);
    }


    /**
     * Lifts a block. Pass the same realmId that was used to set it — clearing a realm-specific
     * block leaves a global one standing, and the account stays blocked.
     *
     * @param realmId the realm to unblock on, or null to lift a global block
     */
    public static void unblockAccount(String realmId, String idUser) {
        AppContext.get().getUserBlockService().clearBlock(idUser, realmId);
    }


    /**
     * Replaces an account's roles <b>on behalf of the administrator using this session</b> —
     * the entry point for a screen, where {@link Roles#setRoles} is the entry point for code.
     * <p>
     * The difference is {@link Role#DEV}: it may only be granted, or taken away, by someone who
     * holds it. Without that rule the separation between the two panels would be decorative — an
     * administrator would promote themselves in two clicks and walk into the screens that hold the
     * database target. The rule lives here rather than on {@code Roles.setRoles} because only this
     * path has a caller to check; the host's own code stays above the panel, as it does everywhere
     * else in T10.
     * <p>
     * An actor without DEV neither adds it nor removes it: the target's current DEV membership is
     * carried over untouched, so an ordinary administrator saving the roles of a developer account
     * does not silently demote it. That is the half a UI check alone would have missed — the form
     * does not offer the role, so every one of its saves omits it, and role saving REPLACES the set.
     * <p>
     * Only an actual escalation — asking for DEV on a target that does not have it — is refused,
     * and loudly.
     *
     * @param session the acting administrator's session — its roles decide, not the ones requested
     * @throws IllegalArgumentException if the request tries to grant DEV without holding it
     */
    public static void updateRoles(String realmId, String idUser, Set<Role> roles, HttpSession session) {
        Set<Role> requested = (roles != null) ? new LinkedHashSet<>(roles) : new LinkedHashSet<>();
        Set<Role> current = Roles.getRoles(realmId, idUser);

        boolean actorIsDev = Roles.hasRoleOnAnyAuthenticatedRealm(session, Role.DEV);
        boolean targetIsDev = current.contains(Role.DEV);

        if (!actorIsDev) {
            // The only refusal is an actual escalation attempt. Everything else preserves what the
            // target already had: a form that does not OFFER the role sends every save without it,
            // so treating omission as removal would demote a developer the first time anyone
            // touched their roles — and refusing every such save would make the screen unusable.
            if (requested.contains(Role.DEV) && !targetIsDev) {
                throw new IllegalArgumentException("[T10] Seul un compte DEV peut accorder le rôle DEV.");
            }
            if (targetIsDev) {
                requested.add(Role.DEV);
            } else {
                requested.remove(Role.DEV);
            }
        }

        Roles.setRoles(realmId, idUser, requested);
    }


    /**
     * Whether the account on this session may grant {@link Role#DEV} — what a screen asks before
     * offering the checkbox at all, so the refusal above is a safety net rather than the first
     * thing an administrator meets.
     */
    public static boolean canGrantDevRole(HttpSession session) {
        return Roles.hasRoleOnAnyAuthenticatedRealm(session, Role.DEV);
    }


    /** VaadinSession overload of {@link #updateRoles(String, String, Set, HttpSession)}. */
    public static void updateRoles(String realmId, String idUser, Set<Role> roles, VaadinSession session) {
        updateRoles(realmId, idUser, roles, VaadinSessionBridge.toHttpSession(session));
    }


    /** VaadinSession overload of {@link #canGrantDevRole(HttpSession)}. */
    public static boolean canGrantDevRole(VaadinSession session) {
        return canGrantDevRole(VaadinSessionBridge.toHttpSession(session));
    }
}
