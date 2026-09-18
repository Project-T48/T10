package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Admin;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Captcha;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.T10Version;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.server.VaadinSession;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Admin panel landing page — a static overview (realm/user counts, this realm's captcha status,
 * this realm's last 5 audit entries) instead of jumping straight into an edit form.
 */
public class AdminDashboard extends Composite<VerticalLayout> {

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    public AdminDashboard(AppConfig realmConfig) {
        String realmId = realmConfig.getRealmId();
        VaadinSession session = VaadinSession.getCurrent();
        Rules rules = new Rules();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComposant formContainer = new FormComposant();
        formContainer.add(rules.createTitle(Prefs.translate(realmId, I18nName.account.getValue(), "T10AdminDashboardTitle", session)));

        int realmCount = Auth.getAuthenticatedRealms(session).size();
        int userCount = Admin.countUsers(realmId);
        AppConfig effectiveCaptcha = Captcha.resolveConfig(realmConfig.getRealmId()).orElse(realmConfig);

        CardContainer statsCard = new CardContainer();
        statsCard.createCard95(
                rules.createRuleLabelLeft(Prefs.translate(realmId, I18nName.account.getValue(), "T10AdminDashboardRealmCount", session)),
                rules.createBoldSpan(String.valueOf(realmCount)),
                rules.createRuleLabelLeft(Prefs.translate(realmId, I18nName.account.getValue(), "T10AdminDashboardUserCount", session)),
                rules.createBoldSpan(String.valueOf(userCount)),
                rules.createRuleLabelLeft(Prefs.translate(realmId, I18nName.account.getValue(), "T10AdminDashboardCaptchaStatus", session)),
                rules.createBoldSpan(effectiveCaptcha.getCaptchaProvider().name()),
                // Which build is running: without it an admin cannot tell whether a published
                // advisory concerns this installation (see T10Version).
                rules.createRuleLabelLeft(Prefs.translate(realmId, I18nName.account.getValue(), "T10AdminDashboardVersion", session)),
                rules.createBoldSpan(T10Version.version()),
                rules.createRuleLabelLeft(Prefs.translate(realmId, I18nName.account.getValue(), "T10AdminDashboardSystemStatus", session)),
                rules.createBoldSpan(systemStatus(realmId, session))
        );
        rules.createRuleCenter(statsCard);
        formContainer.add(statsCard);

        formContainer.add(rules.createRuleGuideLine());
        formContainer.add(rules.createTitle(Prefs.translate(realmId, I18nName.account.getValue(), "T10AdminDashboardRecentAudit", session)));

        // This realm's, like the audit log screen (AuditLogViewer): the last entries of the whole
        // installation showed an administrator what was being done on every other realm.
        List<AdminAuditLogger.Entry> entries = new ArrayList<>(AdminAuditLogger.readForRealm(realmId,
                Roles.hasRoleOnAnyAuthenticatedRealm(session, Role.DEV)));
        Collections.reverse(entries);
        int shown = 0;
        for (AdminAuditLogger.Entry entry : entries) {
            if (shown >= 5) {
                break;
            }
            CardContainer entryCard = new CardContainer();
            entryCard.createCard95(
                    rules.createRuleLabelLeft(FORMATTER.format(Instant.ofEpochMilli(entry.timestampEpochMs()))),
                    rules.createBoldSpan(entry.action() + " — " + entry.details())
            );
            formContainer.add(entryCard);
            shown++;
        }

        getContent().add(formContainer);
    }

    /**
     * "Active", or the disabled marker followed by the operator's own reason. This is the one
     * screen the reason belongs on: reaching it already requires an authenticated administrator,
     * and an admin looking at an installation that refuses every login needs to know it was a
     * deliberate act and what it is waiting on — not deduce it from a log file.
     */
    private static String systemStatus(String realmId, VaadinSession session) {
        if (!KillSwitch.isEngaged()) {
            return Prefs.translate(realmId, I18nName.account.getValue(), "T10AdminDashboardSystemActive", session);
        }
        return Prefs.translate(realmId, I18nName.account.getValue(), "T10AdminDashboardSystemDisabled", session)
                + " — " + KillSwitch.reason();
    }
}
