package com.projectt48.T10.view.part;

import com.projectt48.T10.db.LostSecretRepair;
import com.projectt48.T10.db.LostSecrets;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.db.VaultReference;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.vaadinUi.components.feedback.Tone;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.form.row.ToggleButtonRow;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The secrets the vault lost (LostSecrets), on « Système actuel des bases »: what names one, grouped
 * by kind, and the developer's choice to have T10 repair them (LostSecretRepair).
 */
class LostSecretsPart extends Composite<VerticalLayout> {

    /** Beyond this many rows of one kind, a count. */
    private static final int SHOWN = 20;

    private final String realmId;
    private final String adminIdUser;
    private final Function<String, String> translate;
    private final Supplier<T10Databases> databases;

    LostSecretsPart(String realmId, String adminIdUser, Function<String, String> translate,
                    Supplier<T10Databases> databases) {
        this.realmId = realmId;
        this.adminIdUser = adminIdUser;
        this.translate = translate;
        this.databases = databases;
        getContent().setPadding(false);
        getContent().setMargin(false);
        show();
    }

    private void show() {
        getContent().removeAll();
        FormComponent form = new FormComponent(LabelPosition.ASIDE);
        Rules rules = new Rules();
        form.add(rules.createTitle(translate.apply("T10LostSecretsTitle")));
        form.add(rules.createRuleLabelLeft(translate.apply("T10LostSecretsHelp")));

        Checkbox repair = new Checkbox();
        repair.setValue(LostSecretRepair.enabled());
        repair.addValueChangeListener(event -> {
            if (!event.isFromClient()) {
                return;
            }
            try {
                LostSecretRepair.set(event.getValue());
            } catch (IllegalStateException notSaved) {
                new SnackBar(notSaved.getMessage(), SnackBar.Type.ERROR).show();
                repair.setValue(event.getOldValue());
                return;
            }
            AdminAuditLogger.log(adminIdUser, realmId, "vault.lost.repair", event.getValue() ? "on" : "off");
            new SnackBar(translate.apply(event.getValue() ? "T10LostSecretsRepairOn" : "T10LostSecretsRepairOff"),
                    SnackBar.Type.SUCCESS).show();
        });
        form.add(new ToggleButtonRow(translate.apply("T10LostSecretsRepairLabel"),
                translate.apply("T10LostSecretsRepairHelp"), repair));

        List<LostSecrets.Found> found;
        try {
            found = LostSecrets.scan(databases.get());
        } catch (RuntimeException unreadable) {
            form.add(DbPlaceText.callout(Tone.ERROR, null, translate.apply("T10LostSecretsUnreadable")));
            getContent().add(form);
            return;
        }
        if (found.isEmpty()) {
            form.add(DbPlaceText.callout(Tone.SUCCESS, null, translate.apply("T10LostSecretsNone")));
        }
        // One callout per kind and state: thousands of rows read as a count, not a wall.
        Map<String, List<LostSecrets.Found>> groups = found.stream().collect(Collectors.groupingBy(
                one -> one.reference().table() + "." + one.reference().column() + "." + one.marked(),
                LinkedHashMap::new, Collectors.toList()));
        for (List<LostSecrets.Found> group : groups.values()) {
            LostSecrets.Found first = group.getFirst();
            form.add(DbPlaceText.callout(first.marked() ? Tone.WARNING : Tone.ERROR,
                    translate.apply(labelKey(first.reference())) + " (" + group.size() + ")",
                    rows(group) + "\n" + translate.apply(stateKey(first))));
        }
        getContent().add(form);
    }

    private String rows(List<LostSecrets.Found> group) {
        String shown = group.stream().limit(SHOWN)
                .map(one -> one.realmId() + (one.who() != null ? " — " + one.who() : ""))
                .collect(Collectors.joining("\n"));
        return group.size() > SHOWN
                ? shown + "\n" + translate.apply("T10LostSecretsMore").replace("{0}", String.valueOf(group.size() - SHOWN))
                : shown;
    }

    private static String stateKey(LostSecrets.Found one) {
        if (one.marked()) {
            return "T10LostSecretMarked";
        }
        return one.reference().onLost() == VaultReference.OnLost.MARK ? "T10LostSecretWillMark" : "T10LostSecretWillDelete";
    }

    private static String labelKey(VaultReference reference) {
        return switch (reference.table() + "." + reference.column()) {
            case "confUserRealm.password" -> "T10LostSecretPassword";
            case "confUserRealm.twoFactorSecret" -> "T10LostSecretTwoFactor";
            case "userKey.valueKey" -> "T10LostSecretRescueKey";
            case "userDeviceToken.tokenHash" -> "T10LostSecretDevice";
            case "userApiToken.secretHash" -> "T10LostSecretApiToken";
            case "confOidcProvider.clientSecret" -> "T10LostSecretOidc";
            case "confCaptchaConfig.captchaSecretKey" -> "T10LostSecretCaptcha";
            default -> "T10LostSecretRequest";
        };
    }
}
