package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.StartupWindow;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.UserSearchResult;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.T10.service.AccountVerifiedService;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.*;

// =====================================================================
public final class Admin {
    private Admin() {
    }

    public static void setBootstrapAdminEnabled(boolean enabled) {
        AdminAccountBootstrap.setEnabled(enabled);
    }

    public static boolean isBootstrapAdminEnabled() {
        return AdminAccountBootstrap.isEnabled();
    }

    /**
     * Provisions an administrator account — your code's bootstrap, not a screen.
     *
     * @return the account, or empty when the installation is switched off or the request waits for
     * the owner of the identity
     * @throws IllegalArgumentException what a registration is refused for, or a request or refusal
     * already standing on this address here
     */
    public static Optional<String> registerAdminAccount(String realmId, String email, String username, String rawPassword) {
        if (KillSwitch.isEngaged()) {
            LogAPI.warn("Admin", "[T10] Bootstrap admin refused on " + realmId
                    + ": installation disabled by its operator (-D" + KillSwitch.PROPERTY + ").");
            return Optional.empty();
        }
        AccountVerifiedService requests = AppContext.get().getAccountVerifiedService();
        // Read before filing, which does not create the identity: whether this call joins one.
        boolean joins = AppContext.get().getUserService().idUserByEmail(email).isPresent();
        AccountRequest filed = requests.file(realmId, email, username, rawPassword, null, Role.ADMIN, null);
        if (filed.alreadyFiled()) {
            throw new IllegalArgumentException("A request or a refusal already stands on this address for this realm.");
        }
        // The realm's agreement is the host's own, given by this very call
        Optional<String> created = requests.approveByHost(filed.idRequest(), filed.email(), !joins || StartupWindow.isOpen());
        if (created.isEmpty()) {
            LogAPI.warn("Admin", "[T10] Administrator account requested on " + realmId + " for an address that "
                    + "already belongs to an identity, after startup: request " + filed.idRequest()
                    + " left waiting for its holder.");
            return Optional.empty();
        }
        String idUser = created.get();
        LogAPI.info("Admin", "[T10] Administrator account provisioned on " + realmId + ": request "
                + filed.idRequest() + " validated"
                + (joins ? " silently at startup, attached to the existing identity " + idUser + "." : "."));
        ApiSupport.fireUserRegistered(realmId, idUser);
        Set<Role> after = AppContext.get().getRoleService().getRoles(realmId, idUser);
        ApiSupport.fireRoleChanged(realmId, idUser, EnumSet.noneOf(Role.class), after);
        return Optional.of(idUser);
    }

    public static List<UserSearchResult> searchUsers(String realmId, String adminIdUser, String query, int limit) {
        return AppContext.get().getUserService().searchUsers(adminIdUser, realmId, query, limit);
    }

    public static int countUsers(String realmId) {
        return AppContext.get().getUserService().countUsers(realmId);
    }

    public static Optional<AccountBlock> getActiveBlock(String realmId, String idUser) {
        return AppContext.get().getUserBlockService().getActiveBlock(idUser, realmId);
    }

    public static void blockAccount(String realmId, String idUser, String orderedBy, long durationMillis) {
        AppContext.get().getUserBlockService().setBlock(idUser, realmId, orderedBy, durationMillis);
    }

    public static void unblockAccount(String realmId, String idUser) {
        AppContext.get().getUserBlockService().clearBlock(idUser, realmId);
    }

    public static void blockAccount(String realmId, String idUser, String orderedBy, long durationMillis,
                                    HttpSession session) {
        requireBlockingRight(realmId, idUser, session);
        blockAccount(realmId, idUser, orderedBy, durationMillis);
    }

    public static void unblockAccount(String realmId, String idUser, HttpSession session) {
        requireBlockingRight(realmId, idUser, session);
        unblockAccount(realmId, idUser);
    }

    public static boolean canBlockGlobally(String idUser, HttpSession session) {
        if (idUser == null || idUser.isBlank()) {
            return false;
        }
        List<String> linked = AppContext.get().getUserService().realmIds(idUser);
        return !linked.isEmpty() && new HashSet<>(Roles.authenticatedRealmsWithRole(session, Role.ADMIN)).containsAll(linked);
    }

    private static void requireBlockingRight(String realmId, String idUser, HttpSession session) {
        boolean allowed = (realmId == null)
                ? canBlockGlobally(idUser, session)
                : Roles.authenticatedRealmsWithRole(session, Role.ADMIN).contains(realmId);
        if (!allowed) {
            LogAPI.warn("Admin", "[T10] Block refused for idUser [" + idUser + "] — scope "
                    + (realmId == null ? "global" : realmId) + ": ADMIN role missing.");
            throw new IllegalArgumentException(realmId == null
                    ? "[T10] Blocking an account on all realms requires the ADMIN role on each of its realms."
                    : "[T10] Blocking an account on this realm requires being ADMIN there.");
        }
    }

    /**
     * The registrations of this realm waiting for an administrator's agreement, oldest first — for
     * an administrator of that realm.
     */
    public static List<AccountRequest> listAccountRequests(String realmId, HttpSession session) {
        requireRealmAdmin(realmId, session, "Viewing account creation requests");
        return Accounts.listAccountRequestsAwaitingAdmin(realmId);
    }

    /**
     * The realm's agreement to a registration waiting on it (requestApprovalAdmin).
     *
     * @return the identity the account belongs to, or empty while the owner of the address has
     * still to agree
     * @throws IllegalArgumentException the session is not ADMIN here, no such request, one filed on
     * another realm, or one that does not wait for the realm
     */
    public static Optional<String> validateAccountRequest(String realmId, String email, String idRequest,
                                                          HttpSession session) {
        requireRealmAdmin(realmId, session, "Validating an account creation request");
        requireRequestOnRealm(realmId, email, idRequest);
        return Accounts.validateAccountRequest(realmId, email, idRequest);
    }

    /**
     * The realm's refusal of a registration waiting for it — see {@link #validateAccountRequest}.
     */
    public static void rejectAccountRequest(String realmId, String email, String idRequest, HttpSession session) {
        requireRealmAdmin(realmId, session, "Refusing an account creation request");
        requireRequestOnRealm(realmId, email, idRequest);
        Accounts.rejectAccountRequest(idRequest, email);
    }

    /**
     * The refusals an administrator of this realm wrote and has not taken back, most recent first —
     * the ones an administrator may lift.
     */
    public static List<AccountRequest> listRefusedAccountRequests(String realmId, HttpSession session) {
        requireRealmAdmin(realmId, session, "Viewing refused requests");
        return Accounts.listRefusedAccountRequests(realmId);
    }

    /**
     * Lifts a refusal an administrator of this realm wrote: the address may register there again.
     *
     * @throws IllegalArgumentException the session is not ADMIN here, no such request, one filed on
     * another realm, or one no administrator refused
     */
    public static void reopenAccountRequest(String realmId, String email, String idRequest, HttpSession session) {
        requireRealmAdmin(realmId, session, "Lifting the refusal of an account creation request");
        requireRequestOnRealm(realmId, email, idRequest);
        Accounts.reopenAccountRequest(idRequest, email);
    }

    /**
     * The request, provided it was filed on this realm — the one this session is administrator of,
     * and the only one it is administrator of.
     */
    private static void requireRequestOnRealm(String realmId, String email, String idRequest) {
        AccountRequest request = Accounts.getAccountRequest(email, idRequest)
                .orElseThrow(() -> new IllegalArgumentException("[T10] Account creation request not found."));
        if (!request.realmId().equals(realmId)) {
            LogAPI.warn("Admin", "[T10] Action refused on " + realmId + ": request " + idRequest
                    + " was filed on " + request.realmId() + ".");
            throw new IllegalArgumentException("[T10] This request was not filed on this realm.");
        }
    }

    private static void requireRealmAdmin(String realmId, HttpSession session, String action) {
        if (!Roles.authenticatedRealmsWithRole(session, Role.ADMIN).contains(realmId)) {
            LogAPI.warn("Admin", "[T10] Action refused on " + realmId + " (" + action + "): ADMIN role missing.");
            throw new IllegalArgumentException("[T10] " + action + " requires the ADMIN role on this realm.");
        }
    }

    /** VaadinSession overload of {@link #listAccountRequests(String, HttpSession)}. */
    public static List<AccountRequest> listAccountRequests(String realmId, VaadinSession session) {
        return listAccountRequests(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * VaadinSession overload of
     * {@link #validateAccountRequest(String, String, String, HttpSession)}.
     */
    public static Optional<String> validateAccountRequest(String realmId, String email, String idRequest,
                                                          VaadinSession session) {
        return validateAccountRequest(realmId, email, idRequest, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * VaadinSession overload of {@link #rejectAccountRequest(String, String, String, HttpSession)}.
     */
    public static void rejectAccountRequest(String realmId, String email, String idRequest, VaadinSession session) {
        rejectAccountRequest(realmId, email, idRequest, VaadinSessionBridge.toHttpSession(session));
    }

    /** VaadinSession overload of {@link #listRefusedAccountRequests(String, HttpSession)}. */
    public static List<AccountRequest> listRefusedAccountRequests(String realmId, VaadinSession session) {
        return listRefusedAccountRequests(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * VaadinSession overload of {@link #reopenAccountRequest(String, String, String, HttpSession)}.
     */
    public static void reopenAccountRequest(String realmId, String email, String idRequest, VaadinSession session) {
        reopenAccountRequest(realmId, email, idRequest, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * VaadinSession overload of {@link #blockAccount(String, String, String, long, HttpSession)}.
     */
    public static void blockAccount(String realmId, String idUser, String orderedBy, long durationMillis,
                                    VaadinSession session) {
        blockAccount(realmId, idUser, orderedBy, durationMillis, VaadinSessionBridge.toHttpSession(session));
    }

    /** VaadinSession overload of {@link #unblockAccount(String, String, HttpSession)}. */
    public static void unblockAccount(String realmId, String idUser, VaadinSession session) {
        unblockAccount(realmId, idUser, VaadinSessionBridge.toHttpSession(session));
    }

    /** VaadinSession overload of {@link #canBlockGlobally(String, HttpSession)}. */
    public static boolean canBlockGlobally(String idUser, VaadinSession session) {
        return canBlockGlobally(idUser, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * Sets this account's roles on this realm, for an administrator of that realm — DEV granted or
     * taken only by a DEV of the realm.
     *
     * @throws IllegalArgumentException the session is neither ADMIN nor DEV on this realm, or grants
     * DEV without being DEV there
     */
    public static void updateRoles(String realmId, String idUser, Set<Role> roles, HttpSession session) {
        boolean actorIsDev = canGrantDevRole(realmId, session);
        if (!actorIsDev) {
            requireRealmAdmin(realmId, session, "Changing an account's roles");
        }
        Set<Role> requested = (roles != null) ? new LinkedHashSet<>(roles) : new LinkedHashSet<>();
        Set<Role> current = Roles.getRoles(realmId, idUser);

        boolean targetIsDev = current.contains(Role.DEV);

        if (!actorIsDev) {
            if (requested.contains(Role.DEV) && !targetIsDev) {
                throw new IllegalArgumentException("[T10] Only a DEV account of this realm can grant the DEV role there.");
            }
            if (targetIsDev) {
                requested.add(Role.DEV);
            } else {
                requested.remove(Role.DEV);
            }
        }

        Roles.setRoles(realmId, idUser, requested);
    }

    public static boolean canGrantDevRole(String realmId, HttpSession session) {
        return realmId != null && Roles.authenticatedRealmsWithRole(session, Role.DEV).contains(realmId);
    }

    /** VaadinSession overload of {@link #updateRoles(String, String, Set, HttpSession)}. */
    public static void updateRoles(String realmId, String idUser, Set<Role> roles, VaadinSession session) {
        updateRoles(realmId, idUser, roles, VaadinSessionBridge.toHttpSession(session));
    }

    /** VaadinSession overload of {@link #canGrantDevRole(String, HttpSession)}. */
    public static boolean canGrantDevRole(String realmId, VaadinSession session) {
        return canGrantDevRole(realmId, VaadinSessionBridge.toHttpSession(session));
    }
}
