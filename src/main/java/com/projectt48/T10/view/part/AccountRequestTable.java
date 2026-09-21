package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.functions.IdUtil;
import com.projectt48.T10.interfaces.IdentityProofRefusedException;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.ConsumedRequest;
import com.projectt48.T10.view.popupContent.DisplaySecureKey;
import com.projectt48.T10.view.popupContent.EnterRescueKeyForOperation;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.gridtable.GridTable;
import com.projectt48.vaadinUi.vaadinComposant.popup.Popup;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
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

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonGreen;

/**
 * What this identity holds, and what somebody has asked for on its address: the accounts on each
 * realm, and the registrations filed with this address elsewhere.
 * <p>
 * The requests are this person's to settle and nobody else's — a registration on an address that is
 * already an identity does not join it, it files a request that appears here (see
 * AccountVerifiedService). Each waiting row offers three orders:
 * <ul>
 *   <li><b>Valider</b> — creates the account as asked, with the identifier and password the
 *       registration was filed with. The identifier is a column, so what is being agreed to is
 *       readable before agreeing to it;</li>
 *   <li><b>Invalider</b> — refuses, for good;</li>
 *   <li><b>Plus d'information</b> — refuses <i>first</i>, then shows the detail in a popup where the
 *       refusal can still be turned into an account. Anything that interrupts leaves the refusal:
 *       see {@link ConsumedRequest}.</li>
 * </ul>
 * One rescue key per order, whichever it is — a refusal included, and the reading of a detail
 * included, which refuses on its own. What happens inside the detail popup afterwards costs nothing:
 * the order was paid when it was given. Emptying somebody's keys by filing requests at them is not a
 * way in, because a fresh set is always one re-authentication away
 * ({@link com.projectt48.T10.api.RescueKeys#regenerateRescueKeys(String, String, String, boolean,
 * com.vaadin.flow.server.VaadinSession)}).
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
     * One line: an account this identity holds on a realm, or a request filed on its address.
     *
     * @param request the request, or {@code null} for an account that already exists
     */
    public record Line(String realmId, String realmName, String username, AccountRequest request) {

        boolean isRequest() {
            return request != null;
        }

        boolean isPending() {
            return request != null && request.isPending();
        }
    }

    private static final DateTimeFormatter WHEN = DateTimeFormatter
            .ofLocalizedDateTime(FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault());

    private final AppConfig realmConfig;
    private final String idUser;
    private final VaadinSession session;
    private final GridTable<Line> table = new GridTable<>();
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
        // the same width fit none of them: the header "Identifiant demandé" and the value "Firefox ·
        // Windows · fr-FR" were both cut off by an ellipsis, in a table whose whole job is to let
        // somebody recognise their own registration before deciding on it.
        // Widths in locals, not inline: a quoted string sitting after a translate(...) argument
        // reads to TranslationConsistencyTest's scanner as a translation key that does not exist.
        String realmWidth = "150px";
        String statusWidth = "160px";
        String usernameWidth = "150px";
        String contextWidth = "230px";
        String remainingWidth = "130px";
        table.addDynamicColumn(translate("T10AccountRequestsColumnRealm"), Line::realmName, realmWidth);
        table.addDynamicColumn(translate("T10AccountRequestsColumnStatus"), this::statusOf, statusWidth);
        table.addDynamicColumn(translate("T10AccountRequestsColumnUsername"), Line::username, usernameWidth);
        table.addDynamicColumn(translate("T10AccountRequestsColumnContext"), this::contextOf, contextWidth);
        table.addDynamicColumn(translate("T10AccountRequestsColumnRemaining"), this::remainingOf, remainingWidth);
        table.addComponentColumn(translate("T10AccountRequestsColumnOrder"), this::orderCell);

        getContent().add(rule, table, remainingKeys);
        refresh();
    }

    /** Reads the accounts and the requests again — called when an order has changed something. */
    public final void refresh() {
        List<Line> lines = new ArrayList<>();
        // Every realm this identity holds an account on, not only those THIS session is logged into:
        // the point of the table is to show what exists next to what is being asked for, and an
        // account on a realm nobody logged into today exists just as much.
        for (String realmId : AppContext.get().getUserService().realmIds(this.idUser)) {
            lines.add(new Line(realmId, realmNameOf(realmId), Accounts.getUsername(realmId, this.idUser), null));
        }
        for (AccountRequest request : Accounts.myAccountRequests(this.realmConfig.getRealmId(), this.session)) {
            lines.add(new Line(request.realmId(), realmNameOf(request.realmId()),
                    request.usernameRequested(), request));
        }
        table.setItems(lines);
        remainingKeys.setText(translate("T10AccountRequestsKeysLeft") + " "
                + RescueKeys.countRemainingRescueKeys(this.realmConfig.getRealmId(), this.idUser));
    }

    /** The realm's name, falling back to its id for one the registry no longer knows. */
    private String realmNameOf(String realmId) {
        return Realms.getRealmConfig(realmId).map(AppConfig::getAppName).orElse(realmId);
    }

    // ===== Columns =====

    private String statusOf(Line line) {
        if (!line.isRequest()) {
            return translate("T10AccountRequestsStatusAccount");
        }
        return switch (line.request().status()) {
            case noVerified -> translate("T10AccountRequestsStatusPending");
            case verified -> translate("T10AccountRequestsStatusValidated");
            case rejected -> translate("T10AccountRequestsStatusRefused");
            case reopened -> translate("T10AccountRequestsStatusReopened");
        };
    }

    private String contextOf(Line line) {
        if (!line.isRequest() || line.request().browserContext() == null) {
            return "";
        }
        return line.request().browserContext();
    }

    /**
     * How long is left before a waiting request is deleted. Blank for everything else: an account
     * does not expire, and a settled request is kept (see AccountVerifiedService).
     */
    private String remainingOf(Line line) {
        if (!line.isPending()) {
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
        // A refused row has one thing left to decide, and it is the opposite of the other three:
        // letting that address register here again. Nothing else lifts a refusal — not the sweep,
        // not the delay, not an administrator.
        if (line.isRequest() && line.request().isRejected()) {
            Button reopen = new Button(translate("T10AccountRequestsOrderReopen"));
            reopen.addClickListener(event -> askKeyThen(key -> reopen(line, key)));
            cell.add(reopen);
            return cell;
        }
        if (!line.isPending()) {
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
     * One rescue key per order, whichever it is — including a refusal, and including the reading of a
     * detail, which refuses on its own. What happens inside the detail popup afterwards costs
     * nothing: the order was paid when it was given.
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
            new SnackBar(translate("T10SnackbarConfEditError"), SnackBar.Type.ERROR).show();
            return;
        }
        accountCreated(line.realmId(), created.get());
    }

    /**
     * The detail of a request — and its refusal, written before this screen opens. Two views: what
     * was asked for, then, if the answer is to create the account after all with credentials of this
     * person's own choosing, the creation form.
     */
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

        Popup popup = new Popup(null, false, IdUtil.generate(Length.idShort));
        Rules rule = new Rules();
        FormComposant detail = new FormComposant();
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
            created.ifPresent(idUser -> accountCreated(consumed.realmId(), idUser));
        });

        // Fictitious by design: the refusal is already written. The button is there so somebody can
        // say "no" and see it acknowledged, rather than hunt for a way out.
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

        detail.add(new ButtonRow(buttonGreen, validate, false));
        detail.add(new ButtonRow(buttonBlue, refuseAndCreate, false));
        detail.add(new ButtonRow(buttonBlue, refuse, false));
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

    /**
     * The second view: this person's own account on that realm, with credentials they choose. No key
     * asked either — the order that opened the detail paid for settling this request, whichever way
     * it ends.
     */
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
                    } catch (IllegalArgumentException refused) {
                        new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
                        return;
                    }
                    popup.close();
                    if (created.isEmpty()) {
                        new SnackBar(translate("T10SnackbarConfEditError"), SnackBar.Type.ERROR).show();
                        return;
                    }
                    accountCreated(target.getRealmId(), created.get());
                })));
        return container;
    }

    /**
     * Asks for one rescue key, then runs the order. One key per request: what creates an account
     * spends one, and the screen says how many are left (see the class javadoc).
     * <p>
     * The same component as everywhere else a rescue key is typed — one box per character — so that
     * a key looks the same whichever screen asks for it, and the sentence saying what this one buys
     * goes in the popup's header rather than above the field.
     */
    private void askKeyThen(java.util.function.Consumer<String> order) {
        Popup popup = new Popup(null, false, IdUtil.generate(Length.idShort));
        popup.add(new EnterRescueKeyForOperation(this.realmConfig.getRealmId(), this.idUser,
                key -> {
                    popup.close();
                    order.accept(key);
                },
                popup::close, popup, translate("T10AccountRequestsKeyAsked")));
        popup.open();
    }

    /** The new account's rescue keys, shown once, exactly as a registration shows them. */
    private void accountCreated(String realmId, String createdIdUser) {
        new SnackBar(translate("T10AccountRequestsDone"), SnackBar.Type.SUCCESS).show();
        refresh();

        List<String> keys = RescueKeys.regenerateRescueKeys(realmId, createdIdUser, false);
        Popup popup = new Popup(null, false, IdUtil.generate(Length.idShort));
        popup.add(new DisplaySecureKey(realmId, keys, popup));
        boolean[] left = {false};
        Runnable toLogin = () -> {
            if (left[0]) {
                return;
            }
            left[0] = true;
            // The new account is not logged into: its realm's login page is where it is used.
            Realms.setRequestedRealm(realmId, this.session);
            UI.getCurrent().navigate("login");
        };
        popup.setPopupStateListener(new Popup.PopupStateListener() {
            @Override
            public void onOpen() {
            }

            @Override
            public void onCloseByButton() {
                toLogin.run();
            }

            @Override
            public void onClose() {
                toLogin.run();
            }
        });
        popup.open();
    }

    private String email() {
        // The identity's address: not on PublicUserInfo, which is the realm-side view of an account.
        return AppContext.get().getUserService().email(this.idUser);
    }

    private static String nonNull(String value) {
        return value == null ? "—" : value;
    }

    private String translate(String key) {
        return Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), key, this.session);
    }
}
