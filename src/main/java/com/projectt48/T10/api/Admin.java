package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.context.StartupWindow;
import com.projectt48.T10.enums.AdminEmailChange;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.ConfigHistory;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.ConfigHistoryEntry;
import com.projectt48.T10.records.StoredAccountRequest;
import com.projectt48.T10.records.UserSearchResult;
import com.projectt48.T10.security.BruteForceGuard;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.T10.service.AccountVerifiedService;
import com.projectt48.T10.service.ConfigHistoryService;
import com.projectt48.logFacility.LogAPI;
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
     * Whether this session's account is the realm's auto-created administrator still holding the
     * derived address (admin@&lt;instance&gt;.t10.local) — which it may replace, once, with
     * {@link #changeInitialAdminEmail}. Never on a realm whose code gives the address.
     */
    public static boolean canChangeInitialAdminEmail(String realmId, HttpSession session) {
        SecurityContext secContext = ApiSupport.securityContext(realmId, session);
        // Asked by a registration step: the arrival is where it is answered.
        return secContext.isSignedIn() && AdminAccountBootstrap.mayReplaceEmail(realmId, secContext.getUserId());
    }

    /**
     * Replaces the derived address of the installation's administrator with a real one, confirmed by
     * the password of this realm's account. T10 sends no mail: the address is taken as typed. The
     * identity is the same on every realm, so the address changes on all of them, and it stays the
     * installation's administrator — the new address is kept as the installation's.
     *
     * @throws com.projectt48.T10.exceptions.TooManyAttemptsException too many wrong passwords
     */
    public static AdminEmailChange changeInitialAdminEmail(String realmId, String newEmail, String currentPassword,
                                                           HttpSession session) {
        if (!canChangeInitialAdminEmail(realmId, session)) {
            return AdminEmailChange.NOT_ALLOWED;
        }
        String idUser = ApiSupport.securityContext(realmId, session).getUserId();
        String current = AppContext.get().getUserService().email(idUser);
        String email = newEmail == null ? "" : newEmail.trim().toLowerCase(Locale.ROOT);
        if (!isRealAddress(email)) {
            return AdminEmailChange.INVALID_ADDRESS;
        }
        if (!Accounts.verifyPassword(realmId, current, currentPassword)) {
            return AdminEmailChange.WRONG_PASSWORD;
        }
        AccountVerifiedService requests = AppContext.get().getAccountVerifiedService();
        if (AppContext.get().getUserService().idUserByEmail(email).isPresent()
                || requests.getAllRecordsNoBlobForEmail(email).stream().anyMatch(StoredAccountRequest::isPending)) {
            return AdminEmailChange.ADDRESS_TAKEN;
        }
        if (requests.getAllRecordsNoBlobForEmail(current).stream().anyMatch(StoredAccountRequest::isPending)) {
            return AdminEmailChange.REQUEST_WAITING;
        }
        AdminAccountBootstrap.replaceEmail(idUser, email);
        AdminAuditLogger.record(realmId, "admin.email", "from=" + current + " to=" + email);
        return AdminEmailChange.CHANGED;
    }

    /** One @, something on each side, a dotted domain, no space — and not a derived address again. */
    private static boolean isRealAddress(String email) {
        int at = email.indexOf('@');
        return email.length() <= 255 && at > 0 && at == email.lastIndexOf('@')
                && email.indexOf('.', at) > at + 1 && !email.endsWith(".")
                && email.chars().noneMatch(Character::isWhitespace)
                && !AdminAccountBootstrap.isPlaceholder(email);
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
        auditBlock(realmId, idUser, "user.block", ", duration=" + java.time.Duration.ofMillis(durationMillis));
    }

    public static void unblockAccount(String realmId, String idUser) {
        AppContext.get().getUserBlockService().clearBlock(idUser, realmId);
        auditBlock(realmId, idUser, "user.unblock", "");
    }

    /** On the realm blocked — on each realm of the account for a global block (null realm). */
    private static void auditBlock(String realmId, String idUser, String action, String more) {
        List<String> realms = (realmId != null) ? List.of(realmId) : AppContext.get().getUserService().realmIds(idUser);
        for (String one : realms) {
            AdminAuditLogger.record(one, action, "idUser=" + idUser + ", scope="
                    + (realmId == null ? "global" : realmId) + more);
        }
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
        Optional<String> created = Accounts.validateAccountRequest(realmId, email, idRequest);
        // Nothing was done when the kill switch kept the account from being created.
        if (created.isPresent() || !KillSwitch.isEngaged()) {
            auditRequest(session, realmId, "account.request.validate", idRequest);
        }
        return created;
    }

    /**
     * The request by its id, not its address: the audit log is read by every administrator of the
     * realm.
     */
    private static void auditRequest(HttpSession session, String realmId, String action, String idRequest) {
        AdminAuditLogger.record(session, realmId, action, "idRequest=" + idRequest);
    }

    /**
     * The realm's refusal of a registration waiting for it — see {@link #validateAccountRequest}.
     */
    public static void rejectAccountRequest(String realmId, String email, String idRequest, HttpSession session) {
        requireRealmAdmin(realmId, session, "Refusing an account creation request");
        requireRequestOnRealm(realmId, email, idRequest);
        Accounts.rejectAccountRequest(idRequest, email);
        auditRequest(session, realmId, "account.request.refuse", idRequest);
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
        auditRequest(session, realmId, "account.request.reopen", idRequest);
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

    /**
     * This realm's configuration history in this instance, newest first — every change of its
     * settings, whoever made it: the values of its first start, what its class imposed (configId),
     * what its administrators changed. From the default realm, the installation's changes too
     * (ConfigHistory#INSTALLATION).
     *
     * @throws IllegalArgumentException the session is neither ADMIN of this realm nor DEV
     */
    public static List<ConfigHistoryEntry> configHistory(String realmId, HttpSession session) {
        if (!Roles.hasRoleOnAnyAuthenticatedRealm(session, Role.DEV)) {
            requireRealmAdmin(realmId, session, "Reading the configuration history");
        }
        ConfigHistoryService history = AppContext.get().getConfigHistoryService();
        if (!AppContext.get().ownsGlobalSettings(realmId)) {
            return history.history(realmId);
        }
        List<ConfigHistoryEntry> entries = new ArrayList<>(history.history(realmId));
        entries.addAll(history.history(ConfigHistory.INSTALLATION));
        entries.sort(Comparator.comparingLong(ConfigHistoryEntry::changedAt).reversed());
        return entries;
    }

    /**
     * Every realm's configuration history in this instance, and the installation's, newest first —
     * for a DEV.
     *
     * @throws IllegalArgumentException the session is DEV on no realm
     */
    public static List<ConfigHistoryEntry> allConfigHistory(HttpSession session) {
        if (!Roles.hasRoleOnAnyAuthenticatedRealm(session, Role.DEV)) {
            LogAPI.warn("Admin", "[T10] Reading every configuration history refused: DEV role missing.");
            throw new IllegalArgumentException("[T10] Reading every configuration history requires the DEV role.");
        }
        return AppContext.get().getConfigHistoryService().historyAll();
    }

    /**
     * Demands a new password of this account: its connections on this realm close now, and its next
     * login by password goes through the choice of another, with a rescue key.
     *
     * @return false when the identity has no account on this realm
     * @throws IllegalArgumentException the session is not an administrator of this realm
     */
    public static boolean demandPasswordRotation(String realmId, String idUser, HttpSession session) {
        requireRealmAdmin(realmId, session, "Password rotation demand");
        boolean demanded = AppContext.get().getUserService().demandPasswordChange(realmId, idUser);
        if (demanded) {
            AdminAuditLogger.record(session, realmId, "user.passwordRotation", "idUser=" + idUser);
        }
        return demanded;
    }

    /**
     * The emergency rotation of this realm: every password written until now has to go, and every
     * connection to the realm closes — the caller's included.
     *
     * @return how many accounts it reached
     * @throws IllegalArgumentException the session is not an administrator of this realm
     */
    public static int emergencyPasswordRotation(String realmId, HttpSession session) {
        requireRealmAdmin(realmId, session, "Emergency password rotation");
        // First: the caller loses the session that names them.
        AdminAuditLogger.record(session, realmId, "security.passwordEmergency", "accounts=" + countUsers(realmId));
        return AppContext.get().getUserService().demandPasswordChangeOfRealm(realmId);
    }

    private static void requireRealmAdmin(String realmId, HttpSession session, String action) {
        if (!Roles.authenticatedRealmsWithRole(session, Role.ADMIN).contains(realmId)) {
            LogAPI.warn("Admin", "[T10] Action refused on " + realmId + " (" + action + "): ADMIN role missing.");
            throw new IllegalArgumentException("[T10] " + action + " requires the ADMIN role on this realm.");
        }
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
        AdminAuditLogger.record(session, realmId, "user.roleChange",
                "idUser=" + idUser + ", roles=" + Roles.getRoles(realmId, idUser));
    }

    /**
     * Lifts a lockout the brute-force guard holds (the security monitor), for an administrator or a
     * developer of this realm.
     *
     * @throws IllegalArgumentException the session is neither ADMIN nor DEV on this realm
     */
    public static void unlockLockout(String realmId, String key, HttpSession session) {
        if (!canGrantDevRole(realmId, session)) {
            requireRealmAdmin(realmId, session, "Lifting a lockout");
        }
        BruteForceGuard.recordSuccess(key);
        AdminAuditLogger.record(session, realmId, "security.unlock", "key=" + key);
    }

    public static boolean canGrantDevRole(String realmId, HttpSession session) {
        return realmId != null && Roles.authenticatedRealmsWithRole(session, Role.DEV).contains(realmId);
    }
}
