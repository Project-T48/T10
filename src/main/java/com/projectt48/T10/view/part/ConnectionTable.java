package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Connections;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.enums.BlockDuration;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.interfaces.IdentityProofRefusedException;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.ConnectionInfo;
import com.projectt48.T10.view.LoginView;
import com.projectt48.T10.view.popupContent.EnterRescueKeyForOperation;
import com.projectt48.vaadinUi.components.feedback.EmptyState;
import com.projectt48.vaadinUi.components.feedback.StatusBadge;
import com.projectt48.vaadinUi.components.feedback.Tone;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.gridtable.GridTable;
import com.projectt48.vaadinUi.components.popup.Popup;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.projectt48.vaadinUi.utils.FontAwesomeIcon;
import com.projectt48.vaadinUi.utils.FontAwesomeStyle;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.server.VaadinSession;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.function.Consumer;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonRed;

/**
 * Mon compte → Connexions: the browsers and devices logged into this realm with this account, each
 * one cut for a rescue key, and the emergency lock (api.Connections).
 */
public class ConnectionTable extends Composite<VerticalLayout> {

    private final String realmId;
    private final String idUser;
    private final VaadinSession session;
    private final DateTimeFormatter dateFormat;
    private final GridTable<ConnectionInfo> grid = new GridTable<>();

    public ConnectionTable(AppConfig realmConfig, String idUser) {
        this.realmId = realmConfig.getRealmId();
        this.idUser = idUser;
        this.session = VaadinSession.getCurrent();
        this.dateFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
                .withLocale(Prefs.getLocale(session))
                .withZone(ZoneId.systemDefault());

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComponent form = new FormComponent();

        form.add(new Rules().createTitle(translate("T10ConnectionsTitle")));
        form.add(new Rules().createRuleLabelLeft(translate("T10ConnectionsHelp")));
        form.add(new ButtonRow(buttonBlue, new Button(translate("T10ButtonRefresh"), event -> refresh())));
        buildGrid();
        form.add(grid);

        form.add(new Rules().createRuleGuideLine());
        addEmergencyLock(form);

        getContent().add(form);
        refresh();
    }

    private void buildGrid() {
        grid.addDynamicColumn(translate("T10ConnectionsColumnDevice"),
                connection -> connection.browser() == null ? translate("T10ConnectionsUnknownDevice") : connection.browser());
        grid.addDynamicColumn(translate("T10ConnectionsColumnOpened"), connection -> date(connection.openedAt()));
        grid.addDynamicColumn(translate("T10ConnectionsColumnLastActivity"), connection -> date(connection.lastActivityAt()));
        grid.addComponentColumn(translate("T10ConnectionsColumnState"), this::state);
        grid.addComponentColumn(translate("T10ConnectionsColumnAction"), this::cutButton);
        grid.setEmptyState(EmptyState.builder(translate("T10ConnectionsEmpty"))
                .icon(FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "link-slash"))
                .compact(true)
                .build());
    }

    private void refresh() {
        grid.setItems(Connections.list(realmId, session));
    }

    private Component state(ConnectionInfo connection) {
        return connection.current()
                ? new StatusBadge(translate("T10ConnectionsCurrent"), Tone.SUCCESS)
                : new Span("");
    }

    /** None on this session's own line: leaving is the logout's job. */
    private Component cutButton(ConnectionInfo connection) {
        if (connection.current()) {
            return new Span("—");
        }
        Button cut = new Button(translate("T10ConnectionsCut"));
        cut.addClickListener(event -> askKeyThen(translate("T10ConnectionsKeyAsked"), key -> {
            boolean done;
            try {
                done = Connections.close(realmId, connection.connectionId(), key, VaadinSession.getCurrent());
            } catch (IdentityProofRefusedException refused) {
                new SnackBar(translate("T10RestoryKeyNoValid"), SnackBar.Type.ERROR).show();
                return;
            }
            // Gone meanwhile is the outcome asked for too — and no key was spent on it.
            new SnackBar(translate(done ? "T10ConnectionsCutDone" : "T10ConnectionsCutGone"), SnackBar.Type.SUCCESS).show();
            refresh();
        }));
        return cut;
    }

    /** Its duration is the developer's (AppConfig#withEmergencyLock), said before anything is asked. */
    private void addEmergencyLock(FormComponent form) {
        BlockDuration duration = Connections.emergencyLockDuration(realmId);
        form.add(new Rules().createTitle(translate("T10EmergencyLockTitle")));
        form.add(new Rules().createRuleLabelLeft(translate("T10EmergencyLockHelp") + " "
                + translate(duration.getLabelKey()) + ". " + translate("T10EmergencyLockHelpEnd")));
        form.add(new ButtonRow(buttonRed, new Button(translate("T10EmergencyLockButton"), event -> confirmEmergencyLock())));
    }

    private void confirmEmergencyLock() {
        ConfirmDialog dialog = new ConfirmDialog();
        dialog.setHeader(translate("T10EmergencyLockConfirmTitle"));
        dialog.setText(translate("T10EmergencyLockConfirmText"));
        dialog.setConfirmText(translate("T10ButtonConfirm"));
        dialog.setConfirmButtonTheme("error primary");
        dialog.setCancelText(translate("T10ButtonCancel"));
        dialog.setCancelable(true);
        dialog.addConfirmListener(event -> askKeyThen(translate("T10EmergencyLockKeyAsked"), key -> {
            try {
                Connections.emergencyLock(realmId, key, VaadinSession.getCurrent());
            } catch (IdentityProofRefusedException refused) {
                new SnackBar(translate("T10RestoryKeyNoValid"), SnackBar.Type.ERROR).show();
                return;
            }
            // This session is out too: off to the realm's login page, which says why.
            Realms.setRequestedRealm(realmId, VaadinSession.getCurrent());
            UI.getCurrent().navigate(LoginView.class);
        }));
        dialog.open();
    }

    /** Asks for one rescue key — checked, not yet spent — then goes on. */
    private void askKeyThen(String headerText, Consumer<String> next) {
        Popup popup = new Popup(null, false, RandomText.generate(Length.idShort));
        popup.add(new EnterRescueKeyForOperation(realmId, idUser,
                key -> {
                    popup.close();
                    next.accept(key);
                },
                popup::close, popup, headerText));
        popup.open();
    }

    private String date(long epochMillis) {
        return epochMillis <= 0 ? "—" : dateFormat.format(Instant.ofEpochMilli(epochMillis));
    }

    private String translate(String key) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, session);
    }
}
