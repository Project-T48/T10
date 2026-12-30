package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.mail.AddressRule;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.http.HttpSession;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * What a login leaves to hand over or to ask before the application is used: rescue keys to note,
 * a password to replace, a second factor to set up again, an address to confirm, an export or erasure
 * ready, a registration step owed. T10 shows it on its own page — the arrival view, CompleteAccountView — rather than on whatever page the login leads to, which may be the
 * host's and cannot be relied on to show it.
 *
 * <p>Owed, the realm is signed into but not usable: the session's state is
 * {@code ARRIVAL_DUE}, which {@link Auth#isAuthenticated} answers no to and no door of the application
 * lets through — T10's filter, T10-rest, the login's own result ({@code AuthResult.ArrivalRequired}).
 * An application that issues its own token on a successful login therefore cannot issue one to an
 * account that still owes something, however it is written. Only the arrival's pages and the
 * logout accept such a session, until {@link #done}.
 */
public final class Arrival {

    private Arrival() {
    }

    /**
     * Whether the login being opened leaves something owed — read from what it marked in the session
     * (a password that has to go, the orders it may collect) and from the account's steps. A question
     * that cannot be answered counts as owed: the arrival then finds nothing and lets the session on.
     */
    static boolean owedAtLogin(String realmId, String idUser, HttpSession session) {
        try {
            return ApiSupport.isPasswordExpired(session, realmId)
                    || ApiSupport.isSecondFactorDue(session, realmId)
                    || AddressConfirmation.isMarked(realmId, session)
                    || !ApiSupport.ordersReady(session, realmId).isEmpty()
                    || AppContext.get().getRegistrationStepService().hasUnansweredStep(realmId, idUser);
        } catch (RuntimeException failure) {
            LogAPI.warnFor("T10", "Arrival", "[T10] What the login of " + idUser + " owes on " + realmId
                    + " could not be read (" + failure.getMessage() + "): held at the arrival.");
            return true;
        }
    }

    /**
     * What an account owes before a request without a session may go through (HTTP Basic): nothing of
     * it can be gone through there, so anything owed refuses it — orders waiting, a step unanswered.
     */
    static Optional<HandOffStep> owedWithoutSession(String realmId, String idUser) {
        try {
            if (!AppContext.get().getPendingOrderService().waitingFor(realmId, idUser).isEmpty()) {
                return Optional.of(HandOffStep.PENDING_ORDERS);
            }
            if (AddressRule.holds(realmId, idUser)) {
                return Optional.of(HandOffStep.CONFIRM_ADDRESS);
            }
            return AppContext.get().getRegistrationStepService().hasUnansweredStep(realmId, idUser)
                    ? Optional.of(HandOffStep.REGISTRATION_STEPS) : Optional.empty();
        } catch (RuntimeException failure) {
            LogAPI.warnFor("T10", "Arrival", "[T10] What " + idUser + " owes on " + realmId + " could not be read ("
                    + failure.getMessage() + "): the request is refused.");
            return Optional.of(HandOffStep.REGISTRATION_STEPS);
        }
    }

    /** Whether this realm's arrival is still to be gone through by this session. */
    public static boolean isDue(String realmId, HttpSession session) {
        return session != null
                && ApiSupport.securityContext(realmId, session).getStatus() == SecurityContext.AuthStatus.ARRIVAL_DUE;
    }

    /**
     * The realm whose arrival this session owes — the first of {@code preferred} that owes one,
     * then any other it is signed into; empty when none.
     */
    public static Optional<String> dueRealm(HttpSession session, List<String> preferred) {
        Set<String> candidates = new LinkedHashSet<>(preferred);
        SecurityContext.getSignedInRealms(session).forEach(config -> candidates.add(config.getRealmId()));
        return candidates.stream().filter(realmId -> realmId != null && isDue(realmId, session)).findFirst();
    }

    /**
     * The browser step this realm's arrival needs, for a session without a browser (T10-rest): the
     * password first, then the second factor, the address, the orders; empty when nothing is owed.
     */
    public static Optional<HandOffStep> dueStep(String realmId, HttpSession session) {
        if (!isDue(realmId, session)) {
            return Optional.empty();
        }
        return Optional.of(firstOwed(realmId, session));
    }

    /**
     * The export and erasures this session's arrival offers now: ready at its login, still waiting,
     * and not yet offered — once per connection, until {@link Orders#takeOffer}. The same answer for
     * T10's arrival page and for a REST client going through its orders itself.
     */
    public static List<PendingOrderType> offeredOrders(String realmId, HttpSession session) {
        if (!Orders.hasOffer(realmId, session)) {
            return List.of();
        }
        return Stream.of(PendingOrderType.exportData, PendingOrderType.eraseAccount, PendingOrderType.eraseIdentity)
                .filter(type -> Orders.isReady(realmId, type, session))
                .toList();
    }

    /** Whether rescue keys wait to be handed over at this session's arrival (Orders#keysToNote). */
    public static boolean keysReady(String realmId, HttpSession session) {
        return Orders.isReady(realmId, PendingOrderType.resetKey, session)
                || Orders.isReady(realmId, PendingOrderType.addKey, session);
    }

    /** What a session held at its arrival is told it owes first. */
    static HandOffStep firstOwed(String realmId, HttpSession session) {
        if (ApiSupport.isPasswordExpired(session, realmId)) {
            return HandOffStep.PASSWORD_ROTATION;
        }
        if (Otp.isRenewalDue(realmId, session)) {
            return HandOffStep.SECOND_FACTOR_RENEWAL;
        }
        if (AddressConfirmation.isOwed(realmId, session)) {
            return HandOffStep.CONFIRM_ADDRESS;
        }
        return ApiSupport.ordersReady(session, realmId).isEmpty()
                ? HandOffStep.REGISTRATION_STEPS : HandOffStep.PENDING_ORDERS;
    }

    /**
     * Gone through: the realm becomes usable, the application is free to be used.
     *
     * @throws IllegalStateException the password or the second factor has still to be replaced, or the
     * address to be confirmed
     */
    public static void done(String realmId, HttpSession session) {
        if (isDue(realmId, session) && ApiSupport.isPasswordExpired(session, realmId)) {
            throw new IllegalStateException("[T10] Arrival on " + realmId + " not over: the password of the account "
                    + "is still to be replaced.");
        }
        if (Otp.isRenewalDue(realmId, session)) {
            throw new IllegalStateException("[T10] Arrival on " + realmId + " not over: the second factor of the "
                    + "account is still to be set up again (Otp#renew).");
        }
        if (AddressConfirmation.isOwed(realmId, session)) {
            throw new IllegalStateException("[T10] Arrival on " + realmId + " not over: the address of the account "
                    + "is not confirmed yet (AddressConfirmation).");
        }
        ApiSupport.securityContext(realmId, session).completeArrival(session);
        // Gone through for a REST client (HandOff#lend): its session is free too.
        HandOff.arrivalDone(realmId, session);
    }
}
