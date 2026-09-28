package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.vaadinUi.utils.FontAwesomeIcon;
import com.projectt48.vaadinUi.utils.FontAwesomeStyle;
import com.projectt48.vaadinUi.components.feedback.EmptyState;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.gridtable.GridTable;
import com.projectt48.vaadinUi.components.popup.Popup;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.server.VaadinSession;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Read-only viewer for AdminAuditLogger — most-recent-first, capped at MAX_ENTRIES for one page
 * render (the log file itself stays unbounded append-only, this only bounds what one load
 * displays).
 */
public class AuditLogViewer extends Composite<VerticalLayout> {

    private static final int MAX_ENTRIES = 500;
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private final String realmId;

    public AuditLogViewer(AppConfig realmConfig) {
        this.realmId = realmConfig.getRealmId();
        VaadinSession session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComponent formContainer = new FormComponent();
        formContainer.add(new Rules().createTitle(Prefs.translate(realmId, I18nName.account.getValue(), "T10AuditLogTitle", session)));

        List<AdminAuditLogger.Entry> entries = new ArrayList<>(AdminAuditLogger.readForRealm(realmId,
                Roles.hasRoleOnAnyAuthenticatedRealm(session, Role.DEV)));
        Collections.reverse(entries);
        if (entries.size() > MAX_ENTRIES) {
            entries = entries.subList(0, MAX_ENTRIES);
        }

        GridTable<AdminAuditLogger.Entry> grid = new GridTable<>();
        grid.addDynamicColumn(Prefs.translate(realmId, I18nName.account.getValue(), "T10AuditLogColumnTimestamp", session),
                e -> FORMATTER.format(Instant.ofEpochMilli(e.timestampEpochMs())));
        grid.addDynamicColumn(Prefs.translate(realmId, I18nName.account.getValue(), "T10AuditLogColumnAdmin", session), AdminAuditLogger.Entry::adminIdUser);
        grid.addDynamicColumn(Prefs.translate(realmId, I18nName.account.getValue(), "T10AuditLogColumnRealm", session), AdminAuditLogger.Entry::realmId);
        grid.addDynamicColumn(Prefs.translate(realmId, I18nName.account.getValue(), "T10AuditLogColumnAction", session), AdminAuditLogger.Entry::action);
        grid.addDynamicColumn(Prefs.translate(realmId, I18nName.account.getValue(), "T10AuditLogColumnDetails", session), AdminAuditLogger.Entry::details);
        grid.addComponentColumn(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementColumnAction", session), this::detailButton);
        grid.setEmptyState(EmptyState.builder(Prefs.translate(realmId, I18nName.account.getValue(), "T10AuditLogEmpty", session))
                .icon(FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "clipboard-list"))
                .compact(true)
                .build());
        grid.setItems(entries);

        formContainer.add(grid);
        getContent().add(formContainer);
    }

    /**
     * A grid column truncates long values (mainly {@code details}) to keep rows readable — this
     * button is the escape hatch to read one entry in full, without widening every row for the rare
     * long one.
     */
    private Button detailButton(AdminAuditLogger.Entry entry) {
        Button button = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10AuditLogViewDetail", VaadinSession.getCurrent()));
        button.addClickListener(e -> openDetail(entry));
        return button;
    }

    private void openDetail(AdminAuditLogger.Entry entry) {
        VaadinSession session = VaadinSession.getCurrent();
        Popup popup = new Popup(false, RandomText.generate(Length.idShort));
        VerticalLayout content = new VerticalLayout();
        content.setPadding(false);
        Rules rules = new Rules();
        FormComponent detailForm = new FormComponent();
        detailForm.add(rules.createTitle(Prefs.translate(realmId, I18nName.account.getValue(), "T10AuditLogDetailTitle", session)));
        detailForm.add(
                rules.createRuleLabelLeft(Prefs.translate(realmId, I18nName.account.getValue(), "T10AuditLogColumnTimestamp", session)),
                rules.createBoldSpan(FORMATTER.format(Instant.ofEpochMilli(entry.timestampEpochMs()))),
                rules.createRuleLabelLeft(Prefs.translate(realmId, I18nName.account.getValue(), "T10AuditLogColumnAdmin", session)),
                rules.createBoldSpan(entry.adminIdUser()),
                rules.createRuleLabelLeft(Prefs.translate(realmId, I18nName.account.getValue(), "T10AuditLogColumnRealm", session)),
                rules.createBoldSpan(entry.realmId() != null ? entry.realmId() : "—"),
                rules.createRuleLabelLeft(Prefs.translate(realmId, I18nName.account.getValue(), "T10AuditLogColumnAction", session)),
                rules.createBoldSpan(entry.action()),
                rules.createRuleLabelLeft(Prefs.translate(realmId, I18nName.account.getValue(), "T10AuditLogColumnDetails", session)),
                rules.createBoldSpan(entry.details())
        );
        content.add(detailForm);
        popup.add(content);
        popup.open();
    }
}
