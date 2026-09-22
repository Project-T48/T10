package com.projectt48.T10.Service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.RgpdCategory;
import com.projectt48.T10.records.ApiTokenExport;
import com.projectt48.T10.records.RGPD;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public class Rgpd {


    /**
     * Every category, on every realm idUser is linked to — the historical behaviour, kept as the
     * default so an existing caller keeps getting a complete export.
     */
    public static List<RGPD> getUserInfoAllRealm(String idUser) {
        return getUserInfoAllRealm(idUser, RgpdCategory.all());
    }

    /**
     * The requested categories, on every realm idUser is linked to. A request made for a person goes
     * through {@link #getUserInfo} instead, with the realms that person has shown to hold (see
     * api.Rgpd#realmsCovered).
     */
    public static List<RGPD> getUserInfoAllRealm(String idUser, Set<RgpdCategory> categories) {
        if (idUser == null || idUser.isEmpty()) return Collections.emptyList();
        return getUserInfo(idUser, AppContext.get().getUserService().realmIds(idUser), categories);
    }

    /**
     * The requested categories, on the realms of {@code realmIds} idUser is linked to. A category left
     * out yields null (or an empty list) on its fields, and is named in every entry's
     * {@code omittedCategories} — the document says what it does not contain, rather than leaving the
     * reader to guess whether a blank means "none held" or "not exported".
     * <p>
     * Work is skipped for omitted categories, not merely blanked afterwards: an export narrowed to
     * identity should not go and count someone's rescue keys.
     *
     * @param categories null or empty is treated as "everything" — an export of nothing would be a
     *                   document with no purpose, and is far more likely a caller mistake
     */
    public static List<RGPD> getUserInfo(String idUser, Collection<String> realmIds, Set<RgpdCategory> categories) {
        if (idUser == null || idUser.isEmpty() || realmIds == null) return Collections.emptyList();

        Set<RgpdCategory> included = (categories == null || categories.isEmpty())
                ? RgpdCategory.all()
                : Set.copyOf(categories);
        Set<RgpdCategory> omitted = EnumSet.allOf(RgpdCategory.class);
        omitted.removeAll(included);

        List<RGPD> rgpdList = new ArrayList<>();
        User userService = AppContext.get().getUserService();
        Key keyService = AppContext.get().getKeyService();
        RoleService roleService = AppContext.get().getRoleService();
        UserSetting userSettingService = AppContext.get().getUserSettingService();
        for (String realmId : userService.realmIds(idUser)) {
            if (!realmIds.contains(realmId)) {
                continue;
            }
            // One branch per category, and it decides both things at once: whether the work runs,
            // and whether the field is set. An omitted category is a branch not taken — no explicit
            // null anywhere, so there is no way to null the wrong field.
            RGPD.Builder entry = RGPD.builder(idUser, realmId, included, omitted);

            if (included.contains(RgpdCategory.IDENTITY)) {
                entry.identity(userService.email(idUser), userService.username(realmId, idUser));
            }
            if (included.contains(RgpdCategory.AUTHENTICATION)) {
                entry.authentication(userService.level(realmId, idUser),
                        userService.algo(realmId, idUser),
                        userService.isUseOtp(realmId, idUser));
            }
            if (included.contains(RgpdCategory.ROLES)) {
                entry.roles(roleService.getRoles(realmId, idUser));
            }
            if (included.contains(RgpdCategory.RESCUE_KEYS)) {
                entry.rescueKeyCount(keyService.getCountKey(idUser, realmId));
            }
            if (included.contains(RgpdCategory.API_TOKENS)) {
                entry.apiTokens(AppContext.get().getApiTokenService().list(realmId, idUser).stream()
                        .map(ApiTokenExport::from)
                        .toList());
            }
            if (included.contains(RgpdCategory.PREFERENCES)) {
                entry.preferences(userSettingService.getUserSetting(idUser));
            }

            rgpdList.add(entry.build());
        }
        return rgpdList;
    }

    public static void deleteRealm(String realmId, String idUser) {
        AppContext.get().getWebAuthnService().deleteAllCredentials(realmId, idUser);
        // Same reason passkeys go first: ApiTokenService#verify resolves a token from its own table
        // and never consults confUserRealm, so a token left behind would keep authenticating after
        // the account it belongs to is gone. Deleted, not revoked — the rows are the account's data.
        AppContext.get().getApiTokenService().deleteAllForUser(idUser, realmId);
        AppContext.get().getDeviceTokenService().deleteAll(idUser, realmId);
        AppContext.get().getKeyService().deleteAllKeys(idUser, realmId);
        AppContext.get().getRoleService().deleteRoles(realmId, idUser);
        // What this account had finished of the realm's registration steps. An address that comes
        // back is a new account and answers them again — keeping the rows would let somebody skip
        // what the realm asks by having once held an account here.
        AppContext.get().getRegistrationSteps().forget(realmId, idUser);
        AppContext.get().getPendingOrders().forget(realmId, idUser);
        AppContext.get().getUserService().deleteAccount(realmId, idUser);
        // This realm's blocks, once nothing opens the account any more: deleted first, a failure on the
        // way would have left a blocked account unblocked. A global block stays with the identity.
        AppContext.get().getUserBlockService().deleteForRealm(idUser, realmId);
        // Sessions still open on this account, elsewhere, close at their next request (SessionRules).
        AppContext.get().getUserBlockService().accountRemoved();
    }

    /**
     * Every realm idUser is linked to, then the identity. For code erasing a whole identity on its own
     * authority; a person's own request goes through api.Rgpd#deleteAllRealmData, which covers only the
     * realms they have shown to hold.
     */
    public static void deleteAllReamlAndUser(String idUser) {
        deleteRealmsAndUser(idUser, AppContext.get().getUserService().realmIds(idUser));
    }

    /**
     * Deletes idUser's data on the realms of {@code realmIds} it is linked to, then — only once no realm
     * link remains — its blocks, global identity and preferences. An identity still linked to a realm
     * left out keeps all three.
     */
    public static void deleteRealmsAndUser(String idUser, Collection<String> realmIds) {
        if (idUser == null || idUser.isEmpty() || realmIds == null) return;

        User userService = AppContext.get().getUserService();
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
     * Erases idUser entirely: global identity (confUser) deleted only if the allRealm nullity
     * check passes — i.e. only once no realm link remains (see User#deleteGlobalIdentity) —
     * then their global UserSetting (theme/language), since nothing will reference this idUser
     * again once its identity is gone. Returns false without deleting the settings if the
     * identity check refused (realms still exist — delete them first, e.g. via
     * Rgpd#deleteAllRealmData per realm).
     */
    private static boolean deleteUser(String idUser) {
        // Read while the identity is still there: the account requests filed on this address are
        // keyed on the address, and nothing would lead to them once it is gone.
        String email = AppContext.get().getUserService().email(idUser);
        boolean identityDeleted = AppContext.get().getUserService().deleteGlobalIdentity(idUser);
        if (identityDeleted) {
            AppContext.get().getUserSettingService().deleteUserSetting(idUser);
            // Including the ones kept as a trace: an erasure erases, and an archive naming an address
            // is data about the person who held it.
            AppContext.get().getUserVerifiedService().deleteAllVerificationRequestsForEmail(email);
            // Every realm's record of the steps this identity had finished — deleteRealm took the
            // ones of realms it was linked to, this takes whatever a realm since unregistered left.
            AppContext.get().getRegistrationSteps().forgetEverywhere(idUser);
            AppContext.get().getPendingOrders().forgetEverywhere(idUser);
        }
        return identityDeleted;
    }
}
