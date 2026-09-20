package com.projectt48.T10.records;

import com.vaadin.flow.component.Component;

/**
 * One step a realm asks of an account beyond the account itself — a view, and whether the account
 * is unusable without it.
 * <p>
 * This is <b>metadata, not a component</b>, and that is what makes the whole thing work: T10 can
 * ask a realm what it requires without building anything, so the question is answerable in a
 * servlet and costs nothing on a request. The view is built only when it is actually shown, and
 * only then does it need a Vaadin context.
 *
 * @param view     the component to show — a no-argument constructor, implementing
 *                 {@link com.projectt48.T10.interfaces.RegistrationStepView}. It is also what
 *                 identifies the step in the database, so renaming that class re-asks its step:
 *                 nothing else can say whether the old question and the new one are the same
 * @param required whether the account is unusable until this step is done. True is the useful
 *                 case — a step nobody has to finish is what let incomplete accounts pile up
 */
public record RegistrationStep(Class<? extends Component> view, boolean required) {

    public RegistrationStep {
        if (view == null) {
            throw new IllegalArgumentException("[T10] Une étape d'inscription doit nommer sa vue.");
        }
    }

    /** A required step, which is what declaring one usually means. */
    public static RegistrationStep required(Class<? extends Component> view) {
        return new RegistrationStep(view, true);
    }

    /** A step offered once, that costs nothing to skip. */
    public static RegistrationStep optional(Class<? extends Component> view) {
        return new RegistrationStep(view, false);
    }

    /** What identifies this step in the database — see the migration on renaming the class. */
    public String id() {
        return view.getName();
    }
}
