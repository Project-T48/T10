package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.AppLifecycleObserver;
import com.projectt48.T10.db.DbMove;
import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.db.DbStructure;
import com.projectt48.T10.db.DbStructureStore;
import com.projectt48.T10.db.InstallationIdentity;
import com.projectt48.T10.db.StructureBoot;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.vaadinUi.components.feedback.Tone;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.server.VaadinSession;

import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Where T10's three databases are at this start, and who decided it (docs/PLAN-STRUCTURE-BASES.md) —
 * read only: the structure changes from the structure screen, at the next restart.
 */
public class DbSystemView extends Composite<VerticalLayout> {

    private final String realmId;
    private final VaadinSession session;
    private final DbPlaceText text;

    public DbSystemView() {
        this.realmId = AppContext.get().getDefaultRealmId();
        this.session = VaadinSession.getCurrent();
        this.text = new DbPlaceText(this::translate);

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComponent form = new FormComponent();
        Rules rules = new Rules();
        form.add(rules.createTitle(translate("T10TitleAdminDashboardDataBaseSystem")));
        form.add(rules.createRuleLabelLeft(translate("T10DbSystemHelp")));

        StructureBoot boot = AppLifecycleObserver.structure();
        DbStructure structure = boot.structure();
        T10Databases databases = AppContext.get().getDatabases();

        Optional<String> installation = installation(databases);
        form.add(DbPlaceText.callout(Tone.INFO, translate("T10DbSystemInstallation"),
                installation.orElseGet(() -> translate("T10DbSystemNoInstallation"))));

        for (DbStore store : T10Databases.STORES) {
            form.add(DbPlaceText.callout(Tone.NEUTRAL, text.label(store),
                    text.describe(store, structure.get(store), databases.get(store))));
        }

        for (StructureBoot.HostDifference difference : boot.hostDifferences()) {
            String what = difference.givesItsOwnPool()
                    ? translate("T10DbSystemHostGivesPool")
                    : translate("T10DbSystemHostDescribes") + " " + text.shortTarget(difference.store(),
                    difference.declared().config());
            form.add(DbPlaceText.callout(Tone.WARNING, translate("T10DbSystemHostDiffersTitle"),
                    text.label(difference.store()) + " : " + what + ".\n" + translate("T10DbSystemHostIgnored")));
        }

        Optional<DbMove> pending = DbStructureStore.pendingMove();
        pending.ifPresent(move -> form.add(DbPlaceText.callout(Tone.INFO, translate("T10DbSystemMovePendingTitle"),
                move.moved().stream().map(text::label).collect(Collectors.joining(", ")) + "\n"
                        + translate("T10DbSystemMovePending"))));
        DbStructureStore.lastMoveRefusal().ifPresent(reason -> form.add(DbPlaceText.callout(Tone.ERROR,
                translate("T10DbSystemMoveRefusedTitle"), reason)));

        getContent().add(form);
    }

    /** The installation the databases carry — empty when it cannot be read now. */
    private static Optional<String> installation(T10Databases databases) {
        try {
            return InstallationIdentity.current(databases);
        } catch (RuntimeException unreachable) {
            return Optional.empty();
        }
    }

    private String translate(String key) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, session);
    }
}
