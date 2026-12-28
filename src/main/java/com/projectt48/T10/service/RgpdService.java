package com.projectt48.T10.service;

import com.projectt48.T10.api.Connections;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.RgpdCategory;
import com.projectt48.T10.mail.AddressRule;
import com.projectt48.T10.internal.ApiTokenExport;
import com.projectt48.T10.internal.RgpdAccountRequest;
import com.projectt48.T10.internal.RgpdActivity;
import com.projectt48.T10.internal.RgpdRealmData;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public class RgpdService {

    /**
     * Every category, on every realm idUser is linked to — the historical behaviour, kept as the
     * default so an existing caller keeps getting a complete export.
     */
    public static List<RgpdRealmData> getUserInfoAllRealm(String idUser) {
        return getUserInfoAllRealm(idUser, RgpdCategory.all());
    }

    /** The requested categories, on every realm idUser is linked to. */
    public static List<RgpdRealmData> getUserInfoAllRealm(String idUser, Set<RgpdCategory> categories) {
        if (idUser == null || idUser.isEmpty()) return Collections.emptyList();
        return getUserInfo(idUser, AppContext.get().getUserService().realmIds(idUser), categories);
    }

    /**
     * The requested categories, on the realms of {@code realmIds} idUser is linked to.
     *
     * @param categories null or empty is treated as "everything"
     */
    public static List<RgpdRealmData> getUserInfo(String idUser, Collection<String> realmIds, Set<RgpdCategory> categories) {
        if (idUser == null || idUser.isEmpty() || realmIds == null) return Collections.emptyList();

        Set<RgpdCategory> included = (categories == null || categories.isEmpty())
                ? RgpdCategory.all()
                : Set.copyOf(categories);
        Set<RgpdCategory> omitted = EnumSet.allOf(RgpdCategory.class);
        omitted.removeAll(included);

        List<RgpdRealmData> rgpdList = new ArrayList<>();
        UserService userService = AppContext.get().getUserService();
        KeyService keyService = AppContext.get().getKeyService();
        RoleService roleService = AppContext.get().getRoleService();
        UserSettingService userSettingService = AppContext.get().getUserSettingService();
        for (String realmId : userService.realmIds(idUser)) {
            if (!realmIds.contains(realmId)) {
                continue;
            }
            // One branch per category, and it decides both things at once: whether the work runs,
            // and whether the field is set.
            RgpdRealmData.Builder entry = RgpdRealmData.builder(idUser, realmId, included, omitted);

            if (included.contains(RgpdCategory.IDENTITY)) {
                entry.identity(userService.email(idUser), userService.username(realmId, idUser),
                        AppContext.get().getOidcLinkService().list(realmId, idUser));
                entry.address(AddressRule.isConfirmed(realmId, idUser), accountRequests(realmId, idUser));
            }
            if (included.contains(RgpdCategory.AUTHENTICATION)) {
                entry.authentication(userService.level(realmId, idUser),
                        userService.algo(realmId, idUser),
                        userService.isUseOtp(realmId, idUser));
                entry.passkeys(AppContext.get().getWebAuthnService().listForExport(realmId, idUser));
            }
            if (included.contains(RgpdCategory.ROLES)) {
                entry.roles(roleService.getRoleIds(realmId, idUser));
            }
            if (included.contains(RgpdCategory.RESCUE_KEYS)) {
                entry.rescueKeyCount(keyService.getCountKey(idUser, realmId));
            }
            if (included.contains(RgpdCategory.API_TOKENS)) {
                entry.apiTokens(AppContext.get().getApiTokenService().list(realmId, idUser).stream()
                        .map(ApiTokenExport::from)
                        .toList());
            }
            if (included.contains(RgpdCategory.ACTIVITY)) {
                entry.activity(activity(realmId, idUser));
            }
            if (included.contains(RgpdCategory.PREFERENCES)) {
                entry.preferences(userSettingService.getUserSetting(idUser));
            }

            rgpdList.add(entry.build());
        }
        return rgpdList;
    }

    private static List<RgpdAccountRequest> accountRequests(String realmId, String idUser) {
        String email = AppContext.get().getUserService().email(idUser);
        return AppContext.get().getAccountVerifiedService().getAllRecordsNoBlobForEmail(email).stream()
                .filter(request -> request.realmId().equals(realmId))
                .map(request -> new RgpdAccountRequest(request.idRequest(), request.usernameRequested(),
                        request.browserContext(), String.valueOf(request.requestApprovalUser()),
                        String.valueOf(request.requestApprovalAdmin()), request.createdAt()))
                .toList();
    }

    private static RgpdActivity activity(String realmId, String idUser) {
        return new RgpdActivity(
                Connections.listFor(realmId, idUser).stream()
                        .map(open -> new RgpdActivity.Connection(open.openedAt(), open.lastActivityAt(), open.browser(),
                                open.channel()))
                        .toList(),
                AppContext.get().getDeviceTokenService().list(idUser, realmId),
                AppContext.get().getUserService().accountBlob(realmId, idUser).deviceCount(),
                AppContext.get().getUserBlockService().active(idUser, realmId).stream()
                        .map(block -> new RgpdActivity.Block(block.idRealm() == null, block.timestampStart(),
                                block.isPermanent() ? null : block.timestampEnd()))
                        .toList());
    }

    public static void deleteRealm(String realmId, String idUser) {
        AppContext.get().getWebAuthnService().deleteAllCredentials(realmId, idUser);
        // Same reason passkeys go first: ApiTokenService#verify resolves a token from its own table
        // and never consults confUserRealm, so a token left behind would keep authenticating after
        // the account it belongs to is gone.
        AppContext.get().getApiTokenService().deleteAllForUser(idUser, realmId);
        // Same again: a renewal token resolves its lineage from its own table.
        AppContext.get().getSessionRenewalService().deleteAll(idUser, realmId);
        // Same again: a provider identity left linked would still name this account at its next
        // return.
        AppContext.get().getOidcLinkService().forget(realmId, idUser);
        AppContext.get().getDeviceTokenService().deleteAll(idUser, realmId);
        AppContext.get().getKeyService().deleteAllKeys(idUser, realmId);
        AppContext.get().getRoleService().deleteRoles(realmId, idUser);
        // What this account had finished of the realm's registration steps.
        AppContext.get().getRegistrationStepService().forget(realmId, idUser);
        AppContext.get().getPendingOrderService().forget(realmId, idUser);
        AppContext.get().getUserService().deleteAccount(realmId, idUser);
        // This realm's blocks, once nothing opens the account any more: deleted first, a failure on
        // the way would have left a blocked account unblocked.
        AppContext.get().getUserBlockService().deleteForRealm(idUser, realmId);
        // Sessions still open on this account, elsewhere, close at their next request
        // (SessionRules).
        AppContext.get().getUserBlockService().accountRemoved();
    }

    /** Every realm idUser is linked to, then the identity. */
    public static void deleteAllRealmsAndUser(String idUser) {
        deleteRealmsAndUser(idUser, AppContext.get().getUserService().realmIds(idUser));
    }

    /**
     * Deletes idUser's data on the realms of {@code realmIds} it is linked to, then — only once no
     * realm link remains — its blocks, global identity and preferences.
     */
    public static void deleteRealmsAndUser(String idUser, Collection<String> realmIds) {
        if (idUser == null || idUser.isEmpty() || realmIds == null) return;

        UserService userService = AppContext.get().getUserService();
        for (String realmId : userService.realmIds(idUser)) {
            if (realmIds.contains(realmId)) {
                deleteRealm(realmId, idUser);
            }
        }
        if (userService.realmIds(idUser).isEmpty()) {
            AppContext.get().getUserBlockService().deleteAll(idUser);
            deleteUser(idUser);
        }
    }

    /**
     * Erases idUser entirely: global identity (confUser) deleted only if the allRealm nullity check
     * passes — i.e. only once no realm link remains (see UserService#deleteGlobalIdentity) — then
     * their global UserSettingService (theme/language), since nothing will reference this idUser
     * again once its identity is gone.
     */
    private static boolean deleteUser(String idUser) {
        // Read while the identity is still there: the account requests filed on this address are
        // keyed on the address, and nothing would lead to them once it is gone.
        String email = AppContext.get().getUserService().email(idUser);
        boolean identityDeleted = AppContext.get().getUserService().deleteGlobalIdentity(idUser);
        if (identityDeleted) {
            AppContext.get().getUserSettingService().deleteUserSetting(idUser);
            // Including the ones kept as a trace: an erasure erases, and an archive naming an
            // address is data about the person who held it.
            AppContext.get().getAccountVerifiedService().deleteAllVerificationRequestsForEmail(email);
            // Every realm's record of the steps this identity had finished
            AppContext.get().getRegistrationStepService().forgetEverywhere(idUser);
            AppContext.get().getPendingOrderService().forgetEverywhere(idUser);
            AppContext.get().getOidcLinkService().forgetEverywhere(idUser);
        }
        return identityDeleted;
    }
}
