package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Admin;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.vaadinUi.components.feedback.EmptyState;
import com.projectt48.vaadinUi.components.gridtable.GridTable;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.server.VaadinSession;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;

/**
 * The registrations filed on the administered realm: those waiting for a decision, and the refusals
 * still holding an address out of it. Every action goes through Admin, which checks again that this
 * session administers that realm and that the request was filed there.
 */
public class AccountRequestAdmin extends Composite<VerticalLayout> {

    private static final DateTimeFormatter WHEN = DateTimeFormatter
            .ofLocalizedDateTime(FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault());

    private final AppConfig config;
    private final VaadinSession session;
    private final GridTable<AccountRequest> pendingTable = new GridTable<>();
    private final GridTable<AccountRequest> refusedTable = new GridTable<>();

    public AccountRequestAdmin(AppConfig config) {
        this.config = config;
        this.session = VaadinSession.getCurrent();
        getContent().setPadding(false);
        getContent().setMargin(false);

        // A width per column: the default gives every one of them 150px, and cuts the address.
        String emailWidth = "220px";
        String usernameWidth = "150px";
        String contextWidth = "210px";
        String filedWidth = "140px";
        String remainingWidth = "110px";

        Rules intro = new Rules();
        intro.add(intro.createRuleLabelLeft(translate("T10AdminRequestsIntro")));

        pendingTable.addDynamicColumn(translate("T10AdminRequestsColumnEmail"), AccountRequest::email, emailWidth);
        pendingTable.addDynamicColumn(translate("T10AccountRequestsColumnUsername"), AccountRequest::usernameRequested, usernameWidth);
        pendingTable.addDynamicColumn(translate("T10AccountRequestsColumnContext"), this::contextOf, contextWidth);
        pendingTable.addDynamicColumn(translate("T10AdminRequestsColumnFiled"), request -> WHEN.format(Instant.ofEpochMilli(request.createdAt())), filedWidth);
        pendingTable.addDynamicColumn(translate("T10AccountRequestsColumnRemaining"), this::remainingOf, remainingWidth);
        pendingTable.addDynamicColumn(translate("T10AdminRequestsColumnAlsoAwaiting"), this::alsoAwaitingOf, usernameWidth);
        pendingTable.addComponentColumn(translate("T10AdminRequestsColumnActions"), this::pendingActions);
        pendingTable.setEmptyState(EmptyState.builder(translate("T10AdminRequestsPendingEmptyTitle"))
                .message(translate("T10AdminRequestsPendingEmptyMessage"))
                .compact(true)
                .build());

        refusedTable.addDynamicColumn(translate("T10AdminRequestsColumnEmail"), AccountRequest::email, emailWidth);
        refusedTable.addDynamicColumn(translate("T10AccountRequestsColumnUsername"), AccountRequest::usernameRequested, usernameWidth);
        refusedTable.addDynamicColumn(translate("T10AdminRequestsColumnFiled"), request -> WHEN.format(Instant.ofEpochMilli(request.createdAt())), filedWidth);
        refusedTable.addComponentColumn(translate("T10AdminRequestsColumnActions"), this::refusedActions);
        refusedTable.setEmptyState(EmptyState.builder(translate("T10AdminRequestsRefusedEmptyTitle"))
                .compact(true)
                .build());

        Rules pendingTitle = new Rules();
        pendingTitle.add(pendingTitle.createTitle(translate("T10AdminRequestsPendingTitle")));
        Rules refusedTitle = new Rules();
        refusedTitle.add(refusedTitle.createTitle(translate("T10AdminRequestsRefusedTitle")));
        getContent().add(intro, pendingTitle, pendingTable, refusedTitle, refusedTable);
        refresh();
    }

    /** Reads both lists again — after every action, and whenever the tab is shown. */
    private void refresh() {
        String realmId = this.config.getRealmId();
        try {
            pendingTable.setItems(Admin.listAccountRequests(realmId, this.session));
            refusedTable.setItems(Admin.listRefusedAccountRequests(realmId, this.session));
        } catch (IllegalArgumentException refused) {
            // The role was withdrawn since the panel opened: nothing of this realm is shown any more.
            pendingTable.setItems(List.of());
            refusedTable.setItems(List.of());
            new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
        }
    }

    private String contextOf(AccountRequest request) {
        return request.browserContext() != null ? request.browserContext() : "";
    }

    /**
     * The other agreement still awaited, if any: the owner of the address, when it already belonged
     * to an account — the request then needs both, whichever comes first.
     */
    private String alsoAwaitingOf(AccountRequest request) {
        return request.awaitsUser() ? translate("T10AdminRequestsAwaitingOwner") : "—";
    }

    /** How long is left before the request is deleted unanswered. */
    private String remainingOf(AccountRequest request) {
        long left = request.expiresAt() - System.currentTimeMillis();
        if (left <= 0) {
            return translate("T10AccountRequestsRemainingNone");
        }
        long hours = left / 3_600_000L;
        return hours >= 1 ? hours + " h" : Math.max(1, left / 60_000L) + " min";
    }

    private Div pendingActions(AccountRequest request) {
        Button validate = new Button(translate("T10AdminRequestsValidate"), event -> validate(request));
        Button refuse = new Button(translate("T10AdminRequestsRefuse"), event -> refuse(request));
        return new Div(validate, refuse);
    }

    private Div refusedActions(AccountRequest request) {
        return new Div(new Button(translate("T10AdminRequestsReopen"), event -> reopen(request)));
    }

    private void validate(AccountRequest request) {
        boolean created;
        try {
            created = Admin.validateAccountRequest(this.config.getRealmId(), request.email(), request.idRequest(),
                    this.session).isPresent();
        } catch (IllegalArgumentException refused) {
            new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
            refresh();
            return;
        }
        if (!created && KillSwitch.isEngaged()) {
            new SnackBar(translate("T10SnackbarSystemDisabled"), SnackBar.Type.ERROR).show();
            return;
        }
        audit("account.request.validate", request);
        // No account yet: the owner of the address has still to agree.
        new SnackBar(translate(created ? "T10AdminRequestsValidated" : "T10AdminRequestsWaitingOwner"),
                SnackBar.Type.SUCCESS).show();
        refresh();
    }

    private void refuse(AccountRequest request) {
        try {
            Admin.rejectAccountRequest(this.config.getRealmId(), request.email(), request.idRequest(), this.session);
        } catch (IllegalArgumentException refused) {
            new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
            refresh();
            return;
        }
        audit("account.request.refuse", request);
        new SnackBar(translate("T10AdminRequestsRefused"), SnackBar.Type.SUCCESS).show();
        refresh();
    }

    private void reopen(AccountRequest request) {
        try {
            Admin.reopenAccountRequest(this.config.getRealmId(), request.email(), request.idRequest(), this.session);
        } catch (IllegalArgumentException refused) {
            new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
            refresh();
            return;
        }
        audit("account.request.reopen", request);
        new SnackBar(translate("T10AdminRequestsReopened"), SnackBar.Type.SUCCESS).show();
        refresh();
    }

    /** The request by its id, not its address: the audit log is read by every administrator of the realm. */
    private void audit(String action, AccountRequest request) {
        AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), this.config.getRealmId(), action,
                "idRequest=" + request.idRequest());
    }

    private String translate(String key) {
        return Prefs.translate(this.config.getRealmId(), I18nName.account.getValue(), key, this.session);
    }
}
