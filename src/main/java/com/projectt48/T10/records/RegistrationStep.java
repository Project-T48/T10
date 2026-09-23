package com.projectt48.T10.records;

import com.vaadin.flow.component.Component;

/**
 * One step a realm asks of an account beyond the account itself — a view, and whether the account
 * is unusable without it.
 *
 * @param view the component to show
 * @param required whether the account is unusable until this step is done.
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
