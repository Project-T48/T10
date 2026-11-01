package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.HandOffStep;
import jakarta.servlet.http.HttpSession;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * What a login leaves to hand over or to ask before the application is used: rescue keys to note,
 * a password to replace, an export or erasure ready, a registration step owed. T10 shows it on its own page — the arrival
 * view, CompleteAccountView — rather than on whatever page the login leads to, which may be the
 * host's and cannot be relied on to show it. Marked at the login, it holds every navigation of the
 * session until it is done.
 */
public final class Arrival {

    private Arrival() {
    }

    /** Called by the login that opened this realm, once its waiting orders are marked. */
    static void noteAtLogin(String realmId, String idUser, HttpSession session) {
        boolean due = ApiSupport.isPasswordExpired(session, realmId)
                || !ApiSupport.ordersReady(session, realmId).isEmpty()
                || AppContext.get().getRegistrationStepService().hasUnansweredStep(realmId, idUser);
        ApiSupport.markArrivalDue(session, realmId, due);
    }

    /** Whether this realm's arrival is still to be gone through by this session. */
    public static boolean isDue(String realmId, HttpSession session) {
        if (!ApiSupport.isArrivalDue(session, realmId)) {
            return false;
        }
        if (!Auth.isAuthenticated(realmId, session)) {
            // Logged out meanwhile ("Se déconnecter et partir"): nothing is owed any more.
            ApiSupport.markArrivalDue(session, realmId, false);
            ApiSupport.markPasswordExpired(session, realmId, false);
            return false;
        }
        return true;
    }

    /**
     * The realm whose arrival this session owes — the first of {@code preferred} that owes one,
     * then any other it is logged into; empty when none.
     */
    public static Optional<String> dueRealm(HttpSession session, List<String> preferred) {
        Set<String> candidates = new LinkedHashSet<>(preferred);
        candidates.addAll(Auth.getAuthenticatedRealms(session));
        return candidates.stream().filter(realmId -> realmId != null && isDue(realmId, session)).findFirst();
    }

    /**
     * The browser step this realm's arrival needs, for a session without a browser (T10-rest): the
     * password first, then the orders; empty when nothing is owed.
     */
    public static Optional<HandOffStep> dueStep(String realmId, HttpSession session) {
        if (!isDue(realmId, session)) {
            return Optional.empty();
        }
        if (ApiSupport.isPasswordExpired(session, realmId)) {
            return Optional.of(HandOffStep.PASSWORD_ROTATION);
        }
        return Optional.of(ApiSupport.ordersReady(session, realmId).isEmpty()
                ? HandOffStep.REGISTRATION_STEPS : HandOffStep.PENDING_ORDERS);
    }

    /** Gone through: the application is free to be used. */
    public static void done(String realmId, HttpSession session) {
        ApiSupport.markArrivalDue(session, realmId, false);
        // Gone through for a REST client (HandOff#lend): its session is free too.
        HandOff.arrivalDone(realmId, session);
    }
}
