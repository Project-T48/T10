package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.interfaces.AccountAwaitingValidationException;
import com.projectt48.T10.interfaces.IdentityProofRefusedException;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.ConsumedRequest;
import com.projectt48.T10.security.KillSwitch;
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
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.server.VaadinSession;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonGreen;

/**
 * What this identity holds, and what somebody has asked for on its address: the accounts on each
 * realm, and the registrations filed with this address elsewhere.
 */
public class AccountRequestTable extends Composite<VerticalLayout> {

    /** What a row offers, in the order the select lists them. */
    public enum Order {
        VALIDATE("T10AccountRequestsOrderValidate"),
        REFUSE("T10AccountRequestsOrderRefuse"),
        DETAILS("T10AccountRequestsOrderDetails");

        private final String labelKey;

        Order(String labelKey) {
            this.labelKey = labelKey;
        }
    }

    /**
     * One line of either table: an account this identity holds on a realm, or a request filed on
     * its address.
     *
     * @param request null in the accounts table, never in the requests table
     */
    public record Line(String realmId, String realmName, String username, AccountRequest request) {
    }

    private static final DateTimeFormatter WHEN = DateTimeFormatter
            .ofLocalizedDateTime(FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault());

    private final AppConfig realmConfig;
    private final String idUser;
    private final VaadinSession session;
    // Two tables, because they answer two questions: what this identity holds, and what somebody
    // asks to hold with it.
    private final GridTable<Line> accountsTable = new GridTable<>();
    private final GridTable<Line> requestsTable = new GridTable<>();
    private final Div remainingKeys = new Div();

    public AccountRequestTable(AppConfig realmConfig, String idUser) {
        this.realmConfig = realmConfig;
        this.idUser = idUser;
        this.session = VaadinSession.getCurrent();
        getContent().setPadding(false);
        getContent().setMargin(false);

        Rules rule = new Rules();
        rule.add(rule.createRuleLabelLeft(translate("T10AccountRequestsIntro")));

        // A width per column, because the default is 150px for every one of them and six columns of
        // the same width fit none of them: the header "Identifiant demandé" and the value "Firefox
        // · Windows · fr-FR" were both cut off by an ellipsis, in a table whose whole job is to let
        // somebody recognise their own registration before deciding on it. The status is a badge,
        // which sizes its own column.
        String realmWidth = "150px";
        String usernameWidth = "150px";
        String contextWidth = "230px";
        String remainingWidth = "130px";
        accountsTable.addDynamicColumn(translate("T10AccountRequestsColumnRealm"), Line::realmName, realmWidth);
        accountsTable.addDynamicColumn(translate("T10AccountRequestsColumnUsername"), Line::username);

        requestsTable.addDynamicColumn(translate("T10AccountRequestsColumnRealm"), Line::realmName, realmWidth);
        requestsTable.addComponentColumn(translate("T10AccountRequestsColumnStatus"), this::statusBadge);
        requestsTable.addDynamicColumn(translate("T10AccountRequestsColumnUsername"), Line::username, usernameWidth);
        requestsTable.addDynamicColumn(translate("T10AccountRequestsColumnContext"), this::contextOf, contextWidth);
        requestsTable.addDynamicColumn(translate("T10AccountRequestsColumnRemaining"), this::remainingOf, remainingWidth);
        requestsTable.addComponentColumn(translate("T10AccountRequestsColumnOrder"), this::orderCell);
        // The usual case: nobody has asked for anything with this address.
        requestsTable.setEmptyState(EmptyState.builder(translate("T10AccountRequestsEmptyTitle"))
                .message(translate("T10AccountRequestsEmptyMessage"))
                .compact(true)
                .build());

        Rules accountsTitle = new Rules();
        accountsTitle.add(accountsTitle.createTitle(translate("T10AccountRequestsAccountsTitle")));
        Rules requestsTitle = new Rules();
        requestsTitle.add(requestsTitle.createTitle(translate("T10AccountRequestsRequestsTitle")));
        getContent().add(rule, accountsTitle, accountsTable, requestsTitle, requestsTable, remainingKeys);
        refresh();
    }

    /** Reads the accounts and the requests again — called when an order has changed something. */
    public final void refresh() {
        List<Line> accounts = new ArrayList<>();
        // Every realm this identity holds an account on, not only those THIS session is logged
        // into: the point of the table is to show what exists next to what is being asked for, and
        // an account on a realm nobody logged into today exists just as much.
        for (String realmId : AppContext.get().getUserService().realmIds(this.idUser)) {
            accounts.add(new Line(realmId, realmNameOf(realmId), Accounts.getUsername(realmId, this.idUser), null));
        }
        List<Line> requests = new ArrayList<>();
        for (AccountRequest request : Accounts.myAccountRequests(this.realmConfig.getRealmId(), this.session)) {
            requests.add(new Line(request.realmId(), realmNameOf(request.realmId()),
                    request.usernameRequested(), request));
        }
        accountsTable.setItems(accounts);
        requestsTable.setItems(requests);
        remainingKeys.setText(translate("T10AccountRequestsKeysLeft") + " "
                + RescueKeys.countRemainingRescueKeys(this.realmConfig.getRealmId(), this.idUser));
    }

    /** The realm's name, falling back to its id for one the registry no longer knows. */
    private String realmNameOf(String realmId) {
        return Realms.getRealmConfig(realmId).map(AppConfig::getAppName).orElse(realmId);
    }

    // ===== Columns =====

    /**
     * The request's state, naming who it waits for or who refused it: the word, with a colour that
     * only repeats it.
     */
    private StatusBadge statusBadge(Line line) {
        AccountRequest request = line.request();
        StatusAccountInVerify status = request.status();
        String label = switch (status) {
            case noVerified -> translate(request.awaitsUser() && request.awaitsAdmin() ? "T10AccountRequestsStatusAwaitingBoth"
                    : request.awaitsUser() ? "T10AccountRequestsStatusAwaitingYou" : "T10AccountRequestsStatusAwaitingAdmin");
            case verified -> translate("T10AccountRequestsStatusValidated");
            case rejected -> translate(request.refusedByAdmin() ? "T10AccountRequestsStatusRefusedByAdmin"
                    : "T10AccountRequestsStatusRefusedByYou");
            case reopened -> translate("T10AccountRequestsStatusReopened");
        };
        Tone tone = switch (status) {
            // Waiting on this person's decision — or only on the realm's, nothing for them to do.
            case noVerified -> request.awaitsUser() ? Tone.WARNING : Tone.INFO;
            case verified -> Tone.SUCCESS;
            // Holds the address out of that realm until lifted.
            case rejected -> Tone.ERROR;
            // A trace: the refusal no longer blocks anything.
            case reopened -> Tone.NEUTRAL;
        };
        return new StatusBadge(label, tone);
    }

    private String contextOf(Line line) {
        if (line.request().browserContext() == null) {
            return "";
        }
        return line.request().browserContext();
    }

    /** How long is left before a waiting request is deleted. */
    private String remainingOf(Line line) {
        if (!line.request().isPending()) {
            return "";
        }
        long left = line.request().expiresAt() - System.currentTimeMillis();
        if (left <= 0) {
            return translate("T10AccountRequestsRemainingNone");
        }
        long hours = left / 3_600_000L;
        return (hours >= 1)
                ? hours + " h"
                : Math.max(1, left / 60_000L) + " min";
    }

    /** The order cell: a choice and a button, on the rows that still have something to decide. */
    private Div orderCell(Line line) {
        Div cell = new Div();
        // A row this person refused has one thing left to decide, and it is the opposite of the
        // other three: letting that address register here again. A refusal the realm wrote is the
        // realm's to lift.
        if (line.request().refusedByUser()) {
            Button reopen = new Button(translate("T10AccountRequestsOrderReopen"));
            reopen.addClickListener(event -> askKeyThen(key -> reopen(line, key)));
            cell.add(reopen);
            return cell;
        }
        // Settled, or waiting for the realm alone: nothing here is this person's to decide.
        if (!line.request().awaitsUser()) {
            return cell;
        }
        Select<Order> order = new Select<>();
        order.setItems(Order.values());
        order.setItemLabelGenerator(value -> translate(value.labelKey));
        order.setValue(Order.DETAILS);

        Button run = new Button(translate("T10AccountRequestsRunOrder"));
        run.addClickListener(event -> runOrder(line, order.getValue()));

        cell.add(order, run);
        return cell;
    }

    // ===== Orders =====

    /**
     * One rescue key per order, whichever it is — including a refusal, and including the reading of
     * a detail, which refuses on its own.
     */
    private void runOrder(Line line, Order order) {
        if (order == null) {
            return;
        }
        askKeyThen(key -> {
            switch (order) {
                case DETAILS -> showDetails(line, key);
                case REFUSE -> refuse(line, key);
                case VALIDATE -> validate(line, key);
            }
        });
    }

    /** Lifts a refusal this identity wrote — the address may register on that realm again. */
    private void reopen(Line line, String rescueKey) {
        try {
            Accounts.reopenRefusedRequest(this.realmConfig.getRealmId(), line.request().idRequest(),
                    rescueKey, this.session);
        } catch (IdentityProofRefusedException refused) {
            new SnackBar(translate("T10AccountRequestsKeyRefused"), SnackBar.Type.ERROR).show();
            return;
        } catch (IllegalArgumentException refused) {
            new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
            refresh();
            return;
        }
        new SnackBar(translate("T10AccountRequestsReopenDone"), SnackBar.Type.SUCCESS).show();
        refresh();
    }

    private void refuse(Line line, String rescueKey) {
        try {
            Accounts.refuseAccountRequest(this.realmConfig.getRealmId(), line.request().idRequest(),
                    rescueKey, this.session);
        } catch (IdentityProofRefusedException refused) {
            new SnackBar(translate("T10AccountRequestsKeyRefused"), SnackBar.Type.ERROR).show();
            return;
        } catch (IllegalArgumentException refused) {
            new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
            return;
        }
        new SnackBar(translate("T10AccountRequestsRefusedDone"), SnackBar.Type.SUCCESS).show();
        refresh();
    }

    private void validate(Line line, String rescueKey) {
        Optional<String> created;
        try {
            created = Accounts.approveAccountRequest(this.realmConfig.getRealmId(),
                    line.request().idRequest(), rescueKey, this.session);
        } catch (IdentityProofRefusedException refused) {
            new SnackBar(translate("T10AccountRequestsKeyRefused"), SnackBar.Type.ERROR).show();
            return;
        } catch (IllegalArgumentException refused) {
            new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
            refresh();
            return;
        }
        if (created.isEmpty()) {
            agreementRecorded();
            return;
        }
        accountCreated(line.realmId());
    }

    /**
     * No account yet after this person agreed: the realm validates its sign-ups and has still to
     * agree — or the installation is switched off, which says so instead.
     */
    private void agreementRecorded() {
        if (KillSwitch.isEngaged()) {
            new SnackBar(translate("T10SnackbarSystemDisabled"), SnackBar.Type.ERROR).show();
        } else {
            new SnackBar(translate("T10AccountRequestsWaitingAdmin"), SnackBar.Type.SUCCESS).show();
        }
        refresh();
    }

    /** The detail of a request — and its refusal, written before this screen opens. */
    private void showDetails(Line line, String rescueKey) {
        ConsumedRequest consumed;
        try {
            consumed = Accounts.consumeAccountRequestDetails(this.realmConfig.getRealmId(),
                    line.request().idRequest(), rescueKey, this.session);
        } catch (IdentityProofRefusedException refused) {
            new SnackBar(translate("T10AccountRequestsKeyRefused"), SnackBar.Type.ERROR).show();
            return;
        } catch (IllegalArgumentException refused) {
            new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
            refresh();
            return;
        }
        // The row is refused from here on: the table says so even if this popup is never answered.
        refresh();

        Popup popup = new Popup(null, false, RandomText.generate(Length.idShort));
        Rules rule = new Rules();
        FormComponent detail = new FormComponent();
        detail.add(rule.createRuleLabelLeft(translate("T10AccountRequestsDetailIntro")));
        detail.add(rule.createRuleLabelLeft(translate("T10AccountRequestsColumnRealm") + " : " + line.realmName()));
        detail.add(rule.createRuleLabelLeft(translate("T10AccountRequestsColumnUsername") + " : "
                + nonNull(line.request().usernameRequested())));
        detail.add(rule.createRuleLabelLeft(translate("T10AccountRequestsColumnContext") + " : "
                + nonNull(line.request().browserContext())));
        detail.add(rule.createRuleLabelLeft(translate("T10AccountRequestsFiledOn") + " "
                + WHEN.format(Instant.ofEpochMilli(line.request().createdAt()))));
        detail.add(rule.createRuleGuideLine());
        detail.add(new Span(translate("T10AccountRequestsDetailRefusedAlready")));

        // No key asked here: the order that opened this detail already spent one.
        Button validate = new Button(translate("T10AccountRequestsOrderValidate"));
        validate.addClickListener(event -> {
            Optional<String> created;
            try {
                created = Accounts.approveConsumedAccountRequest(this.realmConfig.getRealmId(), consumed, this.session);
            } catch (IllegalArgumentException refused) {
                new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
                return;
            }
            popup.close();
            if (created.isEmpty()) {
                agreementRecorded();
                return;
            }
            accountCreated(consumed.realmId());
        });

        // Fictitious by design: the refusal is already written.
        Button refuse = new Button(translate("T10AccountRequestsOrderRefuse"));
        refuse.addClickListener(event -> {
            Accounts.dismissConsumedAccountRequest(consumed);
            popup.close();
            new SnackBar(translate("T10AccountRequestsRefusedDone"), SnackBar.Type.SUCCESS).show();
            refresh();
        });

        Button refuseAndCreate = new Button(translate("T10AccountRequestsOrderRefuseAndCreate"));
        refuseAndCreate.addClickListener(event -> {
            Accounts.dismissConsumedAccountRequest(consumed);
            popup.removeAll();
            popup.add(createOwnAccountView(popup, consumed));
        });

        detail.add(new ButtonRow(buttonGreen, validate));
        detail.add(new ButtonRow(buttonBlue, refuseAndCreate));
        detail.add(new ButtonRow(buttonBlue, refuse));
        popup.add(detail);
        popup.setPopupStateListener(new Popup.PopupStateListener() {
            @Override
            public void onOpen() {
            }

            @Override
            public void onCloseByButton() {
                refresh();
            }

            @Override
            public void onClose() {
                refresh();
            }
        });
        popup.open();
    }

    /** The second view: this person's own account on that realm, with credentials they choose. */
    private Div createOwnAccountView(Popup popup, ConsumedRequest consumed) {
        Div container = new Div();
        Rules rule = new Rules();
        container.add(rule.createRuleLabelLeft(translate("T10AccountRequestsCreateOwnIntro")));
        Realms.getRealmConfig(consumed.realmId()).ifPresent(target ->
                container.add(new AccountCreateForm(target, email(), false, registration -> {
                    Optional<String> created;
                    try {
                        created = Accounts.createAccountForConsumedRequest(consumed, registration.getUsername(),
                                registration.getPassword(), this.realmConfig.getRealmId(), this.session);
                    } catch (AccountAwaitingValidationException waitsForTheRealm) {
                        // A realm that validates its sign-ups: filed with this person's agreement.
                        popup.close();
                        new SnackBar(translate("T10AccountRequestsFiledForAdmin"), SnackBar.Type.SUCCESS).show();
                        refresh();
                        return;
                    } catch (IllegalArgumentException refused) {
                        new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
                        return;
                    }
                    popup.close();
                    if (created.isEmpty()) {
                        new SnackBar(translate("T10SnackbarConfEditError"), SnackBar.Type.ERROR).show();
                        return;
                    }
                    accountCreated(target.getRealmId());
                })));
        return container;
    }

    /** Asks for one rescue key, then runs the order. */
    private void askKeyThen(java.util.function.Consumer<String> order) {
        Popup popup = new Popup(null, false, RandomText.generate(Length.idShort));
        popup.add(new EnterRescueKeyForOperation(this.realmConfig.getRealmId(), this.idUser,
                key -> {
                    popup.close();
                    order.accept(key);
                },
                popup::close, popup, translate("T10AccountRequestsKeyAsked")));
        popup.open();
    }

    /**
     * Off to the new account's own login: its keys are handed over at its first connection there,
     * like any account's, not here in another realm's session.
     */
    private void accountCreated(String realmId) {
        new SnackBar(translate("T10AccountRequestsDone"), SnackBar.Type.SUCCESS).show();
        Realms.setRequestedRealm(realmId, this.session);
        UI.getCurrent().navigate("login");
    }

    private String email() {
        // The identity's address: not on PublicUserInfo, which is the realm-side view of an
        // account.
        return AppContext.get().getUserService().email(this.idUser);
    }

    private static String nonNull(String value) {
        return value == null ? "—" : value;
    }

    private String translate(String key) {
        return Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), key, this.session);
    }
}
