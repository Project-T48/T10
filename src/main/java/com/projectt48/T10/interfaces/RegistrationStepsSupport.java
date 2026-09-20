package com.projectt48.T10.interfaces;

import com.projectt48.T10.records.RegistrationStep;

import java.util.List;

/**
 * What a realm asks for on top of the account T10 knows how to build — declared on the realm's own
 * class, with everything else it declares.
 * <p>
 * Registration has three stages, and this is the third:
 * <ol>
 *   <li><b>le compte minimaliste</b> — an identity, credentials, a link to the realm. T10 builds
 *       it, and nothing of the host's is in it;</li>
 *   <li><b>la validation</b> — whoever is entitled says yes: the owner of the address, an
 *       administrator, or nobody when the realm asks for none. Until then there is no account at
 *       all, only a sealed document (see AccountVerifiedService) — which is why stages 1 and 2 need
 *       nothing recorded here, the account's very existence tells them apart;</li>
 *   <li><b>les champs supplémentaires</b> — these.</li>
 * </ol>
 *
 * <h2>What changed, and why it is a list of steps rather than one factory</h2>
 * {@link AccountCreationSupport} returned a component, which had two faults this fixes together.
 * <p>
 * A component can only be <b>offered</b>, never required: finding out whether a realm had a step
 * meant building one, which needs a Vaadin context and costs far too much on every request. What
 * comes back here is metadata — a class and a boolean — so T10 can ask on any request and in a
 * servlet, and therefore enforce the answer.
 * <p>
 * And it was reachable from one screen. The login page called it; the three other ways an account
 * comes into being did not — arriving through an identity provider, validating an account request,
 * giving one's own identity an account on one more realm. Those accounts existed, could log in, and
 * were missing exactly what the host had declared it needed. Declared by the realm, a step belongs
 * to the realm and not to the page that happened to create the account.
 *
 * <h2>Writing one</h2>
 * <pre>{@code
 * public final class Alpha implements FullRealmDefinition {
 *     @Override
 *     public List<RegistrationStep> registrationSteps() {
 *         return List.of(
 *                 RegistrationStep.required(ProfileStep.class),
 *                 RegistrationStep.optional(NewsletterStep.class));
 *     }
 * }
 * }</pre>
 */
public interface RegistrationStepsSupport {

    /**
     * The steps this realm asks for, <b>in the order they are shown</b>. Empty by default: a realm
     * that says nothing asks for nothing, and its accounts are complete the moment they exist.
     * <p>
     * A list rather than a set, because the order is part of what is being declared — asking for a
     * profile before a newsletter is not the same screen sequence as the other way round. A view
     * named twice is one step: it is the same question, and it is what identifies the step in the
     * database.
     * <p>
     * <b>Called often and cheaply</b> — on requests, from filters, from servlets. It must return a
     * constant: reading a database or a file here would put that read on every request, and a set
     * of steps that changes while the application runs would leave accounts complete one minute and
     * not the next.
     * <p>
     * <b>Adding a required step to a live realm</b> makes every existing account of that realm
     * incomplete until they go through it. That is the rule doing what it says, not an accident:
     * the host has just declared that its accounts need something they do not have.
     */
    default List<RegistrationStep> registrationSteps() {
        return List.of();
    }
}
