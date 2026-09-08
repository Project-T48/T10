package com.projectt48.T10.Service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.RgpdCategory;
import com.projectt48.T10.records.ApiTokenExport;
import com.projectt48.T10.records.RGPD;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public class Rgpd {


    /**
     * Every category — the historical behaviour, kept as the default so an existing caller keeps
     * getting a complete export.
     */
    public static List<RGPD> getUserInfoAllRealm(String idUser) {
        return getUserInfoAllRealm(idUser, RgpdCategory.all());
    }

    /**
     * The requested categories only. A category left out yields null (or an empty list) on its
     * fields, and is named in every entry's {@code omittedCategories} — the document says what it
     * does not contain, rather than leaving the reader to guess whether a blank means "none held"
     * or "not exported".
     * <p>
     * Work is skipped for omitted categories, not merely blanked afterwards: an export narrowed to
     * identity should not go and count someone's rescue keys.
     *
     * @param categories null or empty is treated as "everything" — an export of nothing would be a
     *                   document with no purpose, and is far more likely a caller mistake
     */
    public static List<RGPD> getUserInfoAllRealm(String idUser, Set<RgpdCategory> categories) {
        if (idUser == null || idUser.isEmpty()) return Collections.emptyList();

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
        List<String> idRealms = userService.realmIds(idUser);
        for (String realmId : idRealms) {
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
        AppContext.get().getUserService().deleteAccount(realmId, idUser);
    }

    public static void deleteAllReamlAndUser(String idUser) {
        List<String> idRealms = AppContext.get().getUserService().realmIds(idUser);

        for (String realmId : idRealms) {
            deleteRealm(realmId, idUser);
        }
        AppContext.get().getUserBlockService().deleteAll(idUser);
        deleteUser(idUser);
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
        boolean identityDeleted = AppContext.get().getUserService().deleteGlobalIdentity(idUser);
        if (identityDeleted) {
            AppContext.get().getUserSettingService().deleteUserSetting(idUser);
        }
        return identityDeleted;
    }
}
