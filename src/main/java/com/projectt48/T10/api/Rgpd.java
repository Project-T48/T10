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

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;


public final class Rgpd {
    private Rgpd() {
        // groupe statique, non instanciable
    }

    public static String getDataRGPJ(ExportFormat format, String realmId, String idUser, String keyVerify) {
        return getDataRGPJ(format, realmId, idUser, keyVerify, RgpdCategory.all());
    }


    public static String getDataRGPJ(ExportFormat format, String realmId, String idUser, String keyVerify,
                                     Set<RgpdCategory> categories) {
        if (realmId == null || realmId.isBlank()) return "";
        return export(format, realmId, idUser, keyVerify, categories, Set.of(realmId));
    }


    public static String getDataRGPJ(ExportFormat format, String realmId, String idUser, String keyVerify,
                                     Set<RgpdCategory> categories, HttpSession session) {
        if (realmId == null || realmId.isBlank() || idUser == null || idUser.isBlank()) return "";
        return export(format, realmId, idUser, keyVerify, categories, realmsCovered(realmId, idUser, session));
    }


    private static String export(ExportFormat format, String realmId, String idUser, String keyVerify,
                                 Set<RgpdCategory> categories, Set<String> realms) {
        if (idUser == null || idUser.isBlank()
                || keyVerify == null || keyVerify.isBlank()) return "";

        if (!AppContext.get().getKeyService().verifyRescueKey(idUser, realmId, keyVerify, true)) {
            return "";
        }
        List<RGPD> entries = com.projectt48.T10.Service.Rgpd.getUserInfo(idUser, realms, categories);

        return ModelUnify.exportList(
                ParameterExport.builder(entries)
                        .format(format)
                        .includeXmlDeclaration(true)
                        .xmlKeyStyle(XmlKeyStyle.ELEMENT_NAME)
                        .build());
    }

    public static void deleteRealmData(String realmId, String idUser, String keyVerify, HttpSession session) {
        if (realmId == null || realmId.isBlank()
                || idUser == null || idUser.isBlank()
                || keyVerify == null || keyVerify.isBlank()) return;

        if (AppContext.get().getKeyService().verifyRescueKey(idUser, realmId, keyVerify, true)) {
            Auth.logout(realmId, session);
            com.projectt48.T10.Service.Rgpd.deleteRealm(realmId, idUser);

        }
    }

    public static void deleteAllRealmData(String realmId, String idUser, String keyVerify, HttpSession session) {
        if (realmId == null || realmId.isBlank()
                || idUser == null || idUser.isBlank()
                || keyVerify == null || keyVerify.isBlank()) return;

        if (AppContext.get().getKeyService().verifyRescueKey(idUser, realmId, keyVerify, true)) {
            // Decided before logging out: the logouts are what would change the answer.
            Set<String> realms = realmsCovered(realmId, idUser, session);
            if (session != null) {
                for (String realm : realms) {
                    Auth.logout(realm, session);
                }
            }
            com.projectt48.T10.Service.Rgpd.deleteRealmsAndUser(idUser, realms);
        }
    }

    static Set<String> realmsCovered(String realmId, String idUser, HttpSession session) {
        Set<String> realms = new LinkedHashSet<>();
        realms.add(realmId);
        if (session != null) {
            for (String authenticated : Auth.getAuthenticatedRealms(session)) {
                if (idUser.equals(ApiSupport.securityContext(authenticated, session).getUserId())) {
                    realms.add(authenticated);
                }
            }
        }
        return realms;
    }

    public static String getDataRGPJ(ExportFormat format, String realmId, String idUser, String keyVerify,
                                     Set<RgpdCategory> categories, VaadinSession session) {
        return getDataRGPJ(format, realmId, idUser, keyVerify, categories, VaadinSessionBridge.toHttpSession(session));
    }

    public static void deleteRealmData(String realmId, String idUser, String keyVerify, VaadinSession session) {
        deleteRealmData(realmId, idUser, keyVerify, VaadinSessionBridge.toHttpSession(session));
    }

    public static void deleteAllRealmData(String realmId, String idUser, String keyVerify, VaadinSession session) {
        deleteAllRealmData(realmId, idUser, keyVerify, VaadinSessionBridge.toHttpSession(session));
    }
}
