package com.projectt48.T10.records;

import com.vaadin.flow.component.Component;

/**
 * One step a realm asks of an account beyond the account itself — a view, whether the account is
 * unusable without it, and optionally the name it carries in the breadcrumb.
 *
 * @param view the component to show
 * @param required whether the account is unusable until this step is done; an optional step is
 *                 offered once, and may be skipped
 * @param bundle the translation file of the host holding {@code titleKey} — a key of
 *               {@code AppConfig#withTranslationFiles}, as {@code Prefs.translate} takes it; null with no title
 * @param titleKey the key of the breadcrumb's label in that file; null for the view's class name
 */
public record RegistrationStep(Class<? extends Component> view, boolean required, String bundle, String titleKey) {

    public RegistrationStep {
        if (view == null) {
            throw new IllegalArgumentException("[T10] A registration step must name its view.");
        }
        if ((bundle == null || bundle.isBlank()) != (titleKey == null || titleKey.isBlank())) {
            throw new IllegalArgumentException("[T10] The title of a registration step needs both a translation file and a key.");
        }
        if (bundle != null && bundle.isBlank()) {
            bundle = null;
            titleKey = null;
        }
    }

    /** Untitled: the breadcrumb shows the view's class name. */
    public RegistrationStep(Class<? extends Component> view, boolean required) {
        this(view, required, null, null);
    }

    /** A required step, which is what declaring one usually means. */
    public static RegistrationStep required(Class<? extends Component> view) {
        return new RegistrationStep(view, true);
    }

    /** A step offered once, that costs nothing to skip. */
    public static RegistrationStep optional(Class<? extends Component> view) {
        return new RegistrationStep(view, false);
    }

    /**
     * The same step, named in the breadcrumb by a key of the host's own translations, so that it
     * follows the visitor's language: {@code RegistrationStep.required(ProfilStep.class).titled("hostTexts", "ProfilStepTitle")}.
     */
    public RegistrationStep titled(String bundle, String titleKey) {
        return new RegistrationStep(view, required, bundle, titleKey);
    }

    /** Whether the host named this step, or the breadcrumb falls back on the class name. */
    public boolean hasTitle() {
        return titleKey != null;
    }

    /** What identifies this step in the database — see the migration on renaming the class. */
    public String id() {
        return view.getName();
    }
}
