package com.projectt48.T10.view.part;

import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.db.DbStructure;
import com.projectt48.T10.db.LeftDatabases;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.vaadinUi.components.feedback.Tone;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.OtpFieldRow;
import com.projectt48.vaadinUi.components.otpfield.OtpField;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonGrey;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonRed;

/**
 * The databases moves left behind (LeftDatabases), on « Système actuel des bases »: each as it is
 * found now, and their deletion — all together, for one rescue key. Nothing shown when none is left.
 */
class LeftDatabasesPart extends Composite<VerticalLayout> {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.systemDefault());

    private final String realmId;
    private final String adminIdUser;
    private final DbPlaceText text;
    private final Function<String, String> translate;
    private final Supplier<DbStructure> structure;

    LeftDatabasesPart(String realmId, String adminIdUser, DbPlaceText text, Function<String, String> translate,
                      Supplier<DbStructure> structure) {
        this.realmId = realmId;
        this.adminIdUser = adminIdUser;
        this.text = text;
        this.translate = translate;
        this.structure = structure;
        getContent().setPadding(false);
        getContent().setMargin(false);
        show(null);
    }

    /** The list as found now, under what the last action said. */
    private void show(FormComponent said) {
        getContent().removeAll();
        if (LeftDatabases.listed().isEmpty() && said == null) {
            return;
        }
        FormComponent form = new FormComponent();
        Rules rules = new Rules();
        form.add(rules.createTitle(translate.apply("T10DbLeftTitle")));
        if (said != null) {
            form.add(said);
        }
        List<LeftDatabases.Checked> checked = LeftDatabases.check(structure.get());
        if (checked.isEmpty()) {
            getContent().add(form);
            return;
        }
        form.add(rules.createRuleLabelLeft(translate.apply("T10DbLeftHelp")));
        boolean blocked = false;
        for (LeftDatabases.Checked one : checked) {
            blocked |= one.state() == LeftDatabases.State.CHANGED || one.state() == LeftDatabases.State.UNREACHABLE;
            form.add(DbPlaceText.callout(tone(one.state()), text.label(one.left().store()), describe(one)));
            if (one.state() == LeftDatabases.State.CHANGED || one.state() == LeftDatabases.State.UNREACHABLE) {
                form.add(new ButtonRow(buttonGrey, new Button(translate.apply("T10DbLeftForget"), event -> {
                    LeftDatabases.forget(one.left().id());
                    AdminAuditLogger.log(adminIdUser, realmId, "db.left.forget",
                            one.left().storeName() + " — " + one.left().place());
                    show(null);
                })));
            }
        }
        if (blocked) {
            form.add(DbPlaceText.callout(Tone.WARNING, null, translate.apply("T10DbLeftBlocked")));
        } else {
            form.add(keyAsked());
        }
        getContent().add(form);
    }

    private String describe(LeftDatabases.Checked one) {
        String where = one.left().place().isSupplied()
                ? translate.apply("T10DbLeftSupplied")
                : text.shortTarget(one.left().store(), one.left().place().config());
        return where + "\n" + translate.apply("T10DbLeftAt") + " " + WHEN.format(Instant.ofEpochMilli(one.left().leftAt()))
                + "\n" + translate.apply(switch (one.state()) {
                    case READY -> "T10DbLeftReady";
                    case GONE -> "T10DbLeftGone";
                    case IN_USE -> "T10DbLeftInUse";
                    case CHANGED -> "T10DbLeftChanged";
                    case UNREACHABLE -> "T10DbLeftUnreachable";
                    case MANUAL -> "T10DbLeftManual";
                }) + (one.detail().isEmpty() || one.state() == LeftDatabases.State.READY ? "" : " (" + one.detail() + ")");
    }

    private static Tone tone(LeftDatabases.State state) {
        return switch (state) {
            case READY -> Tone.INFO;
            case CHANGED, UNREACHABLE -> Tone.ERROR;
            case MANUAL -> Tone.WARNING;
            default -> Tone.NEUTRAL;
        };
    }

    /** One rescue key, checked, then the one button that deletes them all. */
    private Div keyAsked() {
        Div holder = new Div();
        holder.setWidthFull();
        FormComponent box = new FormComponent();
        box.add(new Rules().createRuleLabelLeft(translate.apply("T10DbLeftKeyAsked")));
        OtpField key = new OtpField(RescueKeys.getRescueKeyLength(), 1, true);
        box.add(new OtpFieldRow(null, key));
        holder.add(box);
        key.onComplete(code -> {
            try {
                if (RescueKeys.verifyRescueKey(realmId, adminIdUser, code, false)) {
                    FormComponent confirm = new FormComponent();
                    confirm.add(new Rules().createRuleLabelLeft(translate.apply("T10DbLeftConfirm")));
                    confirm.add(new ButtonRow(buttonRed, new Button(translate.apply("T10DbLeftDeleteButton"),
                            event -> deleteAll(code))));
                    holder.removeAll();
                    holder.add(confirm);
                    return;
                }
                key.clearAndFocus();
                new SnackBar(translate.apply("T10RestoryKeyNoValid"), SnackBar.Type.ERROR).show();
            } catch (TooManyAttemptsException e) {
                key.clearAndFocus();
                new SnackBar(translate.apply("T10SnackbarTooManyAttempts") + " (" + e.getRetryAfterSeconds() + "s)",
                        SnackBar.Type.ERROR).show();
            }
        });
        return holder;
    }

    /** The key spent, then everything that may go, gone — what could not, said. */
    private void deleteAll(String key) {
        boolean spent;
        try {
            spent = RescueKeys.verifyRescueKey(realmId, adminIdUser, key, true);
        } catch (TooManyAttemptsException e) {
            spent = false;
        }
        if (!spent) {
            new SnackBar(translate.apply("T10DataBaseVaultKeyRefused"), SnackBar.Type.ERROR).show();
            show(null);
            return;
        }
        LeftDatabases.Outcome outcome = LeftDatabases.deleteAll(structure.get());
        FormComponent said = new FormComponent();
        if (outcome.refused()) {
            said.add(DbPlaceText.callout(Tone.ERROR, translate.apply("T10DbLeftRefused"), lines(outcome.blocking())));
        } else {
            said.add(DbPlaceText.callout(Tone.SUCCESS, translate.apply("T10DbLeftDone"),
                    outcome.deleted().isEmpty() ? "—" : lines(outcome.deleted())));
            if (!outcome.failed().isEmpty()) {
                said.add(DbPlaceText.callout(Tone.ERROR, translate.apply("T10DbLeftFailed"), lines(outcome.failed())));
            }
        }
        AdminAuditLogger.log(adminIdUser, realmId, outcome.refused() ? "db.left.refused" : "db.left.delete",
                "deleted=" + outcome.deleted().size() + ", failed=" + outcome.failed().size()
                        + ", forgotten=" + outcome.forgotten().size() + ", blocking=" + outcome.blocking().size());
        show(said);
    }

    private String lines(List<LeftDatabases.Checked> checked) {
        return checked.stream()
                .map(one -> text.label(one.left().store()) + " — " + (one.left().place().isSupplied()
                        ? translate.apply("T10DbLeftSupplied")
                        : text.shortTarget(one.left().store(), one.left().place().config()))
                        + (one.detail().isEmpty() ? "" : " : " + one.detail()))
                .collect(Collectors.joining("\n"));
    }
}
