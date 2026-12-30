package com.projectt48.T10.api;

import com.projectt48.T10.enums.BlockDuration;
import com.projectt48.T10.exceptions.StrongerAccountException;
import com.projectt48.T10.records.UserId;
import jakarta.annotation.Nullable;
import com.projectt48.T10.security.CurrentHttpRequest;
import com.projectt48.T10.mail.MailCodes;
import com.projectt48.T10.mail.MailCodeActions;
import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.context.StartupWindow;
import com.projectt48.T10.enums.AdminEmailChange;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.security.T10Permissions;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.ConfigHistory;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.ConfigHistoryEntry;
import com.projectt48.T10.internal.StoredAccountRequest;
import com.projectt48.T10.records.UserSearchResult;
import com.projectt48.T10.security.BruteForceGuard;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.T10.security.RoleCatalogs;
import com.projectt48.T10.service.AccountVerifiedService;
import com.projectt48.T10.service.ConfigHistoryService;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.http.HttpSession;

import java.time.Duration;
import java.util.Collection;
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

    /** The same, no code given: enough where this realm sends no mail. */
    public static AdminEmailChange changeInitialAdminEmail(String realmId, String newEmail, String currentPassword,
                                                           HttpSession session) {
        return changeInitialAdminEmail(realmId, newEmail, currentPassword, null, session);
    }

    /**
     * Replaces the derived address of the installation's administrator with a real one, confirmed by
     * the password of this realm's account — and, on a realm that sends mail, by a code sent to the new
     * address: the first call sends it, the same call with the code makes the change. Without mail, or when
     * the message cannot be sent, the address is taken as typed. The
     * identity is the same on every realm, so the address changes on all of them, and it stays the
     * installation's administrator — the new address is kept as the installation's.
     *
     * @throws com.projectt48.T10.exceptions.TooManyAttemptsException too many wrong passwords
     */
    public static AdminEmailChange changeInitialAdminEmail(String realmId, String newEmail, String currentPassword,
                                                           @Nullable String code, HttpSession session) {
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
        boolean confirmed = false;
        if (AppContext.get().getMailService().isAvailable(realmId)) {
            if (code == null || code.isBlank()) {
                switch (MailCodeActions.send(session, realmId, MailCodes.Purpose.ADMIN_ADDRESS, email, email,
                        AppContext.get().getUserService().username(realmId, idUser), I18n.getLocale(realmId, idUser),
                        CurrentHttpRequest.remoteAddress())) {
                    case SENT -> {
                        return AdminEmailChange.CODE_SENT;
                    }
                    case LIMITED -> {
                        return AdminEmailChange.CODE_LIMITED;
                    }
                    default -> LogAPI.warnFor("T10", "Admin", "[T10] Address of the installation's administrator taken as typed "
                            + "on " + realmId + ": the message could not be sent.");
                }
            } else if (MailCodeActions.spend(session, realmId, MailCodes.Purpose.ADMIN_ADDRESS, email, code)) {
                confirmed = true;
            } else {
                return AdminEmailChange.WRONG_CODE;
            }
        }
        AdminAccountBootstrap.replaceEmail(idUser, email);
        if (confirmed) {
            AppContext.get().getUserService().updateAccountBlob(realmId, idUser, blob -> blob.withConfirmedAddress(email));
        }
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
            LogAPI.warnFor("T10", "Admin", "[T10] Bootstrap admin refused on " + realmId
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
            LogAPI.warnFor("T10", "Admin", "[T10] Administrator account requested on " + realmId + " for an address that "
                    + "already belongs to an identity, after startup: request " + filed.idRequest()
                    + " left waiting for its holder.");
            return Optional.empty();
        }
        String idUser = created.get();
        LogAPI.infoFor("T10", "Admin", "[T10] Administrator account provisioned on " + realmId + ": request "
                + filed.idRequest() + " validated"
                + (joins ? " silently at startup, attached to the existing identity " + idUser + "." : "."));
        // The realm's initial roles no one holds yet (RolesSupport#initialRoles): a host that provisions
        // its own administrators, the bootstrap account switched off, would otherwise leave the realm's
        // own permissions held by no one — and its roles grantable by no one.
        AdminAccountBootstrap.giveInitialRoles(realmId,
                RoleCatalogs.initialRoles(AppContext.get().getConfig(realmId)), idUser);
        ApiSupport.fireUserRegistered(realmId, idUser);
        ApiSupport.fireRoleChanged(realmId, idUser, Set.of(), Roles.getRoleIds(realmId, idUser));
        return Optional.of(idUser);
    }

    public static List<UserSearchResult> searchUsers(String realmId, String adminIdUser, String query, int limit) {
        return AppContext.get().getUserService().searchUsers(adminIdUser, realmId, query, limit);
    }

    /** The same, among the accounts blocked now, on this realm or on all of them. */
    public static List<UserSearchResult> searchBlockedUsers(String realmId, String adminIdUser, String query, int limit) {
        return AppContext.get().getUserService().searchBlockedUsers(adminIdUser, realmId, query, limit);
    }

    public static int countUsers(String realmId) {
        return AppContext.get().getUserService().countUsers(realmId);
    }

    public static Optional<AccountBlock> getActiveBlock(String realmId, String idUser) {
        return AppContext.get().getUserBlockService().getActiveBlock(idUser, realmId);
    }

    /** The same for several accounts, read together — those free left out. */
    public static Map<String, AccountBlock> getActiveBlocks(String realmId, Collection<String> idUsers) {
        return AppContext.get().getUserBlockService().getActiveBlocks(idUsers, realmId);
    }

    /**
     * For the application's own code: no administrator is checked — see {@link #blockAccount} for one.
     *
     * @param realmId null for every realm of the account
     * @param orderedBy who or what decided it, kept with the block — not the account itself: that would be
     * its own emergency lock ({@link Connections#emergencyLock})
     * @param duration null for a block without an end
     */
    public static void blockAccountWithoutProof(String realmId, String idUser, String orderedBy,
                                                @Nullable Duration duration) {
        if (idUser == null || idUser.equals(orderedBy)) {
            throw new IllegalArgumentException("[T10] An account does not block itself: its holder has the emergency lock.");
        }
        if (duration != null && !duration.isPositive()) {
            throw new IllegalArgumentException("[T10] A block lasts some time: null for one without an end.");
        }
        AppContext.get().getUserBlockService().setBlock(idUser, realmId, orderedBy,
                duration == null ? BlockDuration.PERMANENT.getMillis() : duration.toMillis());
        auditBlock(realmId, idUser, "user.block", ", duration=" + (duration == null ? "permanent" : duration));
    }

    /** For the application's own code: no administrator is checked — see {@link #unblockAccount} for one. */
    public static void unblockAccountWithoutProof(String realmId, String idUser) {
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

    /**
     * Blocks an account, in the name of the administrator this session is signed in as.
     *
     * @param realmId null for every realm of the account ({@link #canBlockGlobally})
     * @throws StrongerAccountException the account may do more than that administrator
     * @throws IllegalArgumentException the session may not block there, the account is the administrator's
     * own, or the duration is {@link BlockDuration#UNBLOCK}
     */
    public static void blockAccount(String realmId, String idUser, BlockDuration duration, HttpSession session) {
        requireBlockingRight(realmId, idUser, session);
        if (duration == null || duration == BlockDuration.UNBLOCK) {
            throw new IllegalArgumentException("[T10] A block takes a duration: see unblockAccount to lift one.");
        }
        blockAccountWithoutProof(realmId, idUser, AdminAuditLogger.actorOf(session, realmId),
                duration == BlockDuration.PERMANENT ? null : Duration.ofMillis(duration.getMillis()));
    }

    /**
     * Lifts a block, or an emergency lock its holder set. Not on an account that may do more than this
     * administrator, its own lock included: that one waits for its end, or for the application's code
     * ({@link #unblockAccountWithoutProof}).
     *
     * @throws StrongerAccountException the account may do more than that administrator
     * @throws IllegalArgumentException the session may not lift it there
     */
    public static void unblockAccount(String realmId, String idUser, HttpSession session) {
        requireBlockingRight(realmId, idUser, session);
        unblockAccountWithoutProof(realmId, idUser);
    }

    public static boolean canBlockGlobally(String idUser, HttpSession session) {
        if (idUser == null || idUser.isBlank()) {
            return false;
        }
        List<String> linked = AppContext.get().getUserService().realmIds(idUser);
        return !linked.isEmpty() && new HashSet<>(Permissions.realmsWith(session, T10Permissions.ACCOUNTS_MANAGE)).containsAll(linked);
    }

    private static void requireBlockingRight(String realmId, String idUser, HttpSession session) {
        boolean allowed = (realmId == null)
                ? canBlockGlobally(idUser, session)
                : Permissions.has(realmId, session, T10Permissions.ACCOUNTS_MANAGE);
        if (!allowed) {
            LogAPI.warnFor("T10", "Admin", "[T10] Block refused for idUser [" + idUser + "] — scope "
                    + (realmId == null ? "global" : realmId) + ": permission " + T10Permissions.ACCOUNTS_MANAGE + " missing.");
            throw new IllegalArgumentException(realmId == null
                    ? "[T10] Blocking an account on all realms requires the permission " + T10Permissions.ACCOUNTS_MANAGE
                    + " on each of its realms."
                    : "[T10] Blocking an account on this realm requires the permission " + T10Permissions.ACCOUNTS_MANAGE + " there.");
        }
        List<String> realms = realmId != null ? List.of(realmId) : AppContext.get().getUserService().realmIds(idUser);
        realms.forEach(one -> requireNotStronger(one, idUser, session, "Block"));
    }

    /**
     * The registrations of this realm waiting for an administrator's agreement, oldest first — for
     * an administrator of that realm.
     */
    public static List<AccountRequest> listAccountRequests(String realmId, HttpSession session) {
        requirePermission(realmId, session, T10Permissions.REQUESTS_VALIDATE, "Viewing account creation requests");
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
        requirePermission(realmId, session, T10Permissions.REQUESTS_VALIDATE, "Validating an account creation request");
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
        requirePermission(realmId, session, T10Permissions.REQUESTS_VALIDATE, "Refusing an account creation request");
        requireRequestOnRealm(realmId, email, idRequest);
        Accounts.rejectAccountRequest(realmId, email, idRequest);
        auditRequest(session, realmId, "account.request.refuse", idRequest);
    }

    /**
     * The refusals an administrator of this realm wrote and has not taken back, most recent first —
     * the ones an administrator may lift.
     */
    public static List<AccountRequest> listRefusedAccountRequests(String realmId, HttpSession session) {
        requirePermission(realmId, session, T10Permissions.REQUESTS_VALIDATE, "Viewing refused requests");
        return Accounts.listRefusedAccountRequests(realmId);
    }

    /**
     * Lifts a refusal an administrator of this realm wrote: the address may register there again.
     *
     * @throws IllegalArgumentException the session is not ADMIN here, no such request, one filed on
     * another realm, or one no administrator refused
     */
    public static void reopenAccountRequest(String realmId, String email, String idRequest, HttpSession session) {
        requirePermission(realmId, session, T10Permissions.REQUESTS_VALIDATE, "Lifting the refusal of an account creation request");
        requireRequestOnRealm(realmId, email, idRequest);
        Accounts.reopenAccountRequest(realmId, email, idRequest);
        auditRequest(session, realmId, "account.request.reopen", idRequest);
    }

    /**
     * The request, provided it was filed on this realm — the one this session is administrator of,
     * and the only one it is administrator of.
     */
    private static void requireRequestOnRealm(String realmId, String email, String idRequest) {
        if (Accounts.getAccountRequest(realmId, email, idRequest).isEmpty()) {
            LogAPI.warnFor("T10", "Admin", "[T10] Action refused on " + realmId + ": no request " + idRequest
                    + " filed there on this address.");
            throw new IllegalArgumentException("[T10] Account creation request not found on this realm.");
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
        if (!Permissions.hasOnAnyRealm(session, T10Permissions.INSTALLATION_LOGS)) {
            requirePermission(realmId, session, T10Permissions.LOG_READ, "Reading the configuration history");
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
        if (!Permissions.hasOnAnyRealm(session, T10Permissions.INSTALLATION_LOGS)) {
            LogAPI.warnFor("T10", "Admin", "[T10] Reading every configuration history refused: permission "
                    + T10Permissions.INSTALLATION_LOGS + " missing (on the default realm).");
            throw new IllegalArgumentException("[T10] Reading every configuration history requires the permission "
                    + T10Permissions.INSTALLATION_LOGS + ", held on the default realm.");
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
        requirePermission(realmId, session, T10Permissions.ACCOUNTS_MANAGE, "Password rotation demand");
        requireNotStronger(realmId, idUser, session, "Password rotation demand");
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
        requirePermission(realmId, session, T10Permissions.REALM_SECURITY, "Emergency password rotation");
        // First: the caller loses the session that names them.
        AdminAuditLogger.record(session, realmId, "security.passwordEmergency", "accounts=" + countUsers(realmId));
        return AppContext.get().getUserService().demandPasswordChangeOfRealm(realmId);
    }

    /**
     * Demands a new second factor of this account (Otp#demandRenewal): its connections on this realm
     * close now, and its next login by code goes through the set-up of another.
     *
     * @return false when the account has no second factor on this realm
     * @throws IllegalArgumentException the session is not an administrator of this realm
     */
    public static boolean demandSecondFactorRenewal(String realmId, String idUser, HttpSession session) {
        requirePermission(realmId, session, T10Permissions.ACCOUNTS_MANAGE, "Second factor renewal demand");
        requireNotStronger(realmId, idUser, session, "Second factor renewal demand");
        boolean demanded = Otp.demandRenewal(realmId, idUser);
        if (demanded) {
            AdminAuditLogger.record(session, realmId, "user.secondFactorRenewal", "idUser=" + idUser);
        }
        return demanded;
    }

    /**
     * The same of every account of this realm that has a second factor — the caller's included, whose
     * connection closes with the others.
     *
     * @return how many accounts it reached
     * @throws IllegalArgumentException the session is not an administrator of this realm
     */
    public static int emergencySecondFactorRenewal(String realmId, HttpSession session) {
        requirePermission(realmId, session, T10Permissions.REALM_SECURITY, "Emergency second factor renewal");
        // First: the caller loses the session that names them.
        AdminAuditLogger.record(session, realmId, "security.secondFactorEmergency", "realm");
        return Otp.demandRenewalOfRealm(realmId);
    }

    /**
     * The same on every realm of the installation, from its default realm.
     *
     * @return how many accounts it reached
     * @throws IllegalArgumentException the session does not manage the installation's realms
     */
    public static int emergencySecondFactorRenewalEverywhere(HttpSession session) {
        String realmId = Realms.getDefaultRealmId();
        requirePermission(realmId, session, T10Permissions.INSTALLATION_REALMS, "Second factor renewal of the installation");
        AdminAuditLogger.record(session, realmId, "security.secondFactorEmergency", "installation");
        return Otp.demandRenewalEverywhere();
    }

    /** Which lockout was lifted, for the log: its kind and its identity — never the address typed. */
    private static String whose(String realmId, String key) {
        String[] parts = key.split(":", 3);
        String subject = parts[2];
        if (subject.indexOf('@') >= 0) {
            subject = Accounts.idUserForRescue(realmId, subject).map(UserId::idUser).orElse("unknown address");
        }
        return "kind=" + parts[0] + ", idUser=" + subject;
    }

    /**
     * Refuses an action on an account stronger than its author: one that holds, on this realm, a permission
     * of T10 (t10.…) the author does not. The realm's own permissions are left out: managing accounts is not
     * doing their work, and an administrator need not hold everything the people they manage do.
     */
    private static void requireNotStronger(String realmId, String idUser, HttpSession session, String action) {
        Set<String> theirs = new HashSet<>(Permissions.of(realmId, idUser));
        theirs.removeIf(permission -> !permission.startsWith(T10Permissions.PREFIX));
        theirs.removeAll(Permissions.of(realmId, ApiSupport.securityContext(realmId, session).getUserId()));
        if (!theirs.isEmpty()) {
            LogAPI.warnFor("T10", "Admin", "[T10] Action refused on " + realmId + " (" + action + ") for idUser [" + idUser
                    + "]: the account holds " + theirs + ", its author does not.");
            throw new StrongerAccountException("[T10] " + action + " refused: this account holds permissions its "
                    + "author does not.");
        }
    }

    private static void requirePermission(String realmId, HttpSession session, String permission, String action) {
        if (!Permissions.has(realmId, session, permission)) {
            LogAPI.warnFor("T10", "Admin", "[T10] Action refused on " + realmId + " (" + action + "): permission " + permission + " missing.");
            throw new IllegalArgumentException("[T10] " + action + " requires the permission " + permission + " on this realm.");
        }
    }

    /**
     * Replaces this account's shipped roles on this realm (Role), its realm's own roles kept — see
     * updateRoleIds for who may.
     *
     * @throws IllegalArgumentException as updateRoleIds
     */
    public static void updateRoles(String realmId, String idUser, Set<Role> roles, HttpSession session) {
        Set<String> requested = new LinkedHashSet<>();
        Roles.getRoleIds(realmId, idUser).stream().filter(id -> Role.of(id).isEmpty()).forEach(requested::add);
        if (roles != null) {
            roles.stream().filter(role -> role != null && role != Role.GUEST).map(Role::id).forEach(requested::add);
        }
        updateRoleIds(realmId, idUser, requested, session);
    }

    /**
     * Replaces every role of this account on this realm, for whoever holds t10.comptes.roles there —
     * and, for each role granted or taken, every permission it gives (no escalation,
     * docs/PLAN-PERMISSIONS.md). A role this realm no longer knows gives nothing: anyone allowed to
     * change roles may take it away.
     *
     * @throws IllegalArgumentException the session may not change roles here, grants a role it does
     * not hold as much as, or names a role this realm does not know
     */
    public static void updateRoleIds(String realmId, String idUser, Collection<String> roleIds, HttpSession session) {
        requirePermission(realmId, session, T10Permissions.ACCOUNTS_ROLES, "Changing an account's roles");
        Set<String> requested = new LinkedHashSet<>();
        if (roleIds != null) {
            roleIds.stream().filter(id -> id != null && !id.isBlank()).map(String::trim).forEach(requested::add);
        }
        Set<String> current = Roles.getRoleIds(realmId, idUser);
        var catalog = RoleCatalogs.forRealm(realmId);
        for (String roleId : requested) {
            if (!current.contains(roleId) && !catalog.isKnownRole(roleId)) {
                throw new IllegalArgumentException("[T10] Role [" + roleId + "] unknown on realm " + realmId + ".");
            }
        }
        Set<String> granted = new LinkedHashSet<>(requested);
        granted.removeAll(current);
        for (String roleId : granted) {
            if (!Permissions.canGrant(realmId, session, roleId)) {
                LogAPI.warnFor("T10", "Admin", "[T10] Role change refused on " + realmId + " for idUser [" + idUser + "]: role ["
                        + roleId + "] gives permissions the actor does not hold.");
                throw new IllegalArgumentException("[T10] Role [" + roleId + "] can only be granted by an account "
                        + "holding every permission it gives, on this realm.");
            }
        }
        // A role the actor could not grant is not taken by omission either: a form offering only
        // what its user may grant must not demote whoever holds more (an exploitant saved by an
        // administrator keeps t10.exploitant).
        for (String roleId : current) {
            if (!requested.contains(roleId) && !Permissions.canGrant(realmId, session, roleId)) {
                requested.add(roleId);
            }
        }
        if (requested.equals(current)) {
            return;
        }
        Roles.setRoleIds(realmId, idUser, requested);
        AdminAuditLogger.record(session, realmId, "user.roleChange",
                "idUser=" + idUser + ", roles=" + Roles.getRoleIds(realmId, idUser));
    }

    /**
     * Lifts a lockout the brute-force guard holds (the security monitor), for whoever manages the
     * accounts of this realm.
     *
     * @throws IllegalArgumentException the session lacks t10.comptes.gerer on this realm, or the lockout is
     * another realm's
     */
    public static void unlockLockout(String realmId, String key, HttpSession session) {
        requirePermission(realmId, session, T10Permissions.ACCOUNTS_MANAGE, "Lifting a lockout");
        if (!realmId.equals(BruteForceGuard.realmOf(key))) {
            throw new IllegalArgumentException("[T10] This lockout is not one of realm " + realmId + ".");
        }
        BruteForceGuard.recordSuccess(key);
        AdminAuditLogger.record(session, realmId, "security.unlock", whose(realmId, key));
    }
}
