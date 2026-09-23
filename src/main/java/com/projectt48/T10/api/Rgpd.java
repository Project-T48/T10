package com.projectt48.T10.api;

import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.enums.RgpdCategory;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.records.RGPD;
import com.projectt48.modelUnify.api.ModelUnify;
import com.projectt48.modelUnify.enums.ExportFormat;
import com.projectt48.modelUnify.enums.XmlKeyStyle;
import com.projectt48.modelUnify.models.ParameterExport;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Export and erasure of a person's data, each paid for by a reconnection: ask with {@link Orders},
 * then call these from the next session. The application is asked first and must agree
 * ({@link Events#onDataExportRequested}, {@link Events#onAccountErasureRequested}); if it refuses,
 * nothing is exported or erased and the order waits for the next connection.
 */
public final class Rgpd {

    private Rgpd() {
    }

    /** T10's half of the export, empty when no export order is ready or the application refused. */
    public static Optional<String> export(ExportFormat format, String realmId, Set<RgpdCategory> categories,
                                          HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Export des données");
        if (!Orders.isReady(realmId, PendingOrderType.exportData, session)
                || !ApiSupport.hostAgrees(realmId, idUser, PendingOrderType.exportData)) {
            return Optional.empty();
        }
        List<RGPD> entries = com.projectt48.T10.Service.Rgpd.getUserInfo(idUser,
                realmsCovered(realmId, idUser, session), categories);
        String content = ModelUnify.exportList(ParameterExport.builder(entries)
                .format(format)
                .includeXmlDeclaration(true)
                .xmlKeyStyle(XmlKeyStyle.ELEMENT_NAME)
                .build());
        done(realmId, idUser, PendingOrderType.exportData, session);
        return Optional.of(content);
    }

    public static Optional<String> export(ExportFormat format, String realmId, Set<RgpdCategory> categories,
                                          VaadinSession session) {
        return export(format, realmId, categories, VaadinSessionBridge.toHttpSession(session));
    }

    /** Erases this realm's account. False when not ready or the application refused: nothing erased. */
    public static boolean eraseAccount(String realmId, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Suppression du compte");
        if (!Orders.isReady(realmId, PendingOrderType.eraseAccount, session)
                || !ApiSupport.hostAgrees(realmId, idUser, PendingOrderType.eraseAccount)) {
            return false;
        }
        ApiSupport.forgetOrderReady(session, realmId, PendingOrderType.eraseAccount);
        Auth.logout(realmId, session);
        // Takes the order row with it.
        com.projectt48.T10.Service.Rgpd.deleteRealm(realmId, idUser);
        return true;
    }

    public static boolean eraseAccount(String realmId, VaadinSession session) {
        return eraseAccount(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * Erases every account this session holds for the identity, and the identity if none is left.
     * Anchored on {@code realmId}; the application is asked for each realm before T10 erases any.
     */
    public static boolean eraseIdentity(String realmId, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Suppression de l'identité");
        if (!Orders.isReady(realmId, PendingOrderType.eraseIdentity, session)) {
            return false;
        }
        // Decided before logging out: the logouts would change the answer.
        Set<String> realms = realmsCovered(realmId, idUser, session);
        for (String realm : realms) {
            if (!ApiSupport.hostAgrees(realm, idUser, PendingOrderType.eraseAccount)) {
                return false;
            }
        }
        ApiSupport.forgetOrderReady(session, realmId, PendingOrderType.eraseIdentity);
        for (String realm : realms) {
            Auth.logout(realm, session);
        }
        com.projectt48.T10.Service.Rgpd.deleteRealmsAndUser(idUser, realms);
        return true;
    }

    public static boolean eraseIdentity(String realmId, VaadinSession session) {
        return eraseIdentity(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /** The realm asked from, plus every realm this session holds as the same identity. */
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

    private static void done(String realmId, String idUser, PendingOrderType type, HttpSession session) {
        com.projectt48.T10.context.AppContext.get().getPendingOrders().consume(realmId, idUser, type);
        ApiSupport.forgetOrderReady(session, realmId, type);
    }
}
