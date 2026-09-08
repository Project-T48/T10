package com.projectt48.T10.api;

import com.projectt48.T10.Service.WebAuthnService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.RgpdCategory;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.records.RGPD;
import com.projectt48.modelUnify.api.ModelUnify;
import com.projectt48.modelUnify.enums.XmlKeyStyle;
import com.projectt48.modelUnify.enums.ExportFormat;
import com.projectt48.modelUnify.models.ParameterExport;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.List;
import java.util.Set;

import static com.projectt48.T10.Service.Rgpd.getUserInfoAllRealm;

// =====================================================================
public final class Rgpd {
    private Rgpd() {
        // groupe statique, non instanciable
    }


    /**
     * The complete export — every category. Delegates to the selective form below.
     */
    public static String getDataRGPJ(ExportFormat format, String realmId, String idUser, String keyVerify) {
        return getDataRGPJ(format, realmId, idUser, keyVerify, RgpdCategory.all());
    }


    /**
     * The export, narrowed to the requested categories.
     * <p>
     * Selection serves data minimisation: a document going to a third party has no reason to carry
     * everything one the account holder reads themselves would. <b>The result says what it left
     * out</b> — every entry names both its included and omitted categories (see
     * {@link com.projectt48.T10.records.RGPD}), because a partial export that does not declare
     * itself partial reads exactly like a complete one.
     * <p>
     * Consumes a rescue key on success, exactly as the complete form does: narrowing what is
     * exported does not lower what it costs to prove who is asking.
     *
     * @param categories null or empty means everything — an empty export is a document with no
     *                   purpose, and far more likely a caller mistake than an intent
     * @return the exported document, or "" if the rescue key was refused or an argument was blank
     */
    public static String getDataRGPJ(ExportFormat format, String realmId, String idUser, String keyVerify,
                                     Set<RgpdCategory> categories) {
        if (realmId == null || realmId.isBlank()
                || idUser == null || idUser.isBlank()
                || keyVerify == null || keyVerify.isBlank()) return "";

        if (AppContext.get().getKeyService().verifyRescueKey(idUser, realmId, keyVerify, true)) {
            List<RGPD> userInfoAllRealm = getUserInfoAllRealm(idUser, categories);

            return ModelUnify.exportList(
                    ParameterExport.builder(userInfoAllRealm)
                            .format(format)
                            .includeXmlDeclaration(true)
                            .xmlKeyStyle(XmlKeyStyle.ELEMENT_NAME)
                            .build());
        } else {
            return "";
        }

    }


    /**
     * Deletes ALL of idUser's data on this realm — passkeys, rescue keys, roles, then the
     * realm link itself (username/password/2FA, including its GlobalEncryptCipher vault entry —
     * see UserDataBase#deleteRealmLink). Does NOT delete idUser's global identity (confUser —
     * they may still be linked to other realms) nor their UserSetting (theme/language are
     * global across all their realms, not realm-scoped — see UserSetting#deleteUserSetting;
     * call it yourself if this was their last realm and you want those gone too).
     * <p>
     * Order matters and is NOT arbitrary: passkeys are removed FIRST because
     * {@link WebAuthnService#finishAuthentication} authenticates purely from
     * userWebAuthnCredential — it never checks confUserRealm — so a passkey deleted AFTER the
     * password link would otherwise still let someone log in through it even though the
     * "account" looks gone. Rescue keys and roles follow (independent of each other). The realm
     * link — the actual login path, and the only one of the four with a physically separate
     * vault entry to clean up first — is deleted last, once every other way in has already been
     * closed.
     * <p>
     * Each step runs on its own connection/transaction (no cross-table atomicity): if a step
     * throws, earlier steps have already committed and later ones haven't run — the exception
     * propagates as-is so the caller knows the deletion is incomplete rather than silently
     * partial.
     */
    public static void deleteRealmData(String realmId, String idUser, String keyVerify, HttpSession session) {
        if (realmId == null || realmId.isBlank()
                || idUser == null || idUser.isBlank()
                || keyVerify == null || keyVerify.isBlank()) return;

        if (AppContext.get().getKeyService().verifyRescueKey(idUser, realmId, keyVerify, true)) {
            Auth.logout(realmId, session);
            // Pleinement qualifie : le groupe Rgpd masque le service du meme nom.
            com.projectt48.T10.Service.Rgpd.deleteRealm(realmId, idUser);

        }
    }


    public static void deleteAllRealmData(String realmId, String idUser, String keyVerify, HttpSession session) {
        if (realmId == null || realmId.isBlank()
                || idUser == null || idUser.isBlank()
                || keyVerify == null || keyVerify.isBlank()) return;

        if (AppContext.get().getKeyService().verifyRescueKey(idUser, realmId, keyVerify, true)) {
            Auth.logoutAll(session);
            com.projectt48.T10.Service.Rgpd.deleteAllReamlAndUser(idUser);
        }
    }

    // ----- Surcharges VaadinSession -----
    // Le pont vers HttpSession est le seul travail : l'implementation vit dans la
    // surcharge HttpSession ci-dessus. Adjacentes par construction, pour qu'ajouter
    // une methode a session rende sa jumelle evidente.

    public static void deleteRealmData(String realmId, String idUser, String keyVerify, VaadinSession session) {
        deleteRealmData(realmId, idUser, keyVerify, VaadinSessionBridge.toHttpSession(session));
    }

    public static void deleteAllRealmData(String realmId, String idUser, String keyVerify, VaadinSession session) {
        deleteAllRealmData(realmId, idUser, keyVerify, VaadinSessionBridge.toHttpSession(session));
    }
}
