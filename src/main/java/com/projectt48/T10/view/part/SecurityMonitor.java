package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.security.BruteForceGuard;
import com.projectt48.T10.security.IpRateLimiter;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.gridtable.GridTable;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.server.VaadinSession;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;

/**
 * Read-only (plus a per-key manual unlock) view into the two in-memory protections that
 * previously had no admin-facing window at all: BruteForceGuard's per-account lockouts and
 * IpRateLimiter's per-IP rate windows. Answers "why can't this user log in right now?" without
 * needing a debugger or log-diving.
 * <p>
 * IpRateLimiter's rows can only ever show an HMAC digest, never the IP itself — that's the
 * feature's whole point (see IpRateLimiter's class javadoc). This view can show that some
 * anonymous source is close to being throttled, never which one.
 */
public class SecurityMonitor extends Composite<VerticalLayout> {

    private final String realmId;
    private final VaadinSession session;
    private final GridTable<BruteForceGuard.ActiveLockout> lockoutGrid = new GridTable<>();
    private final GridTable<IpRateLimiter.ActiveWindow> rateLimitGrid = new GridTable<>();

    public SecurityMonitor(AppConfig realmConfig) {
        this.realmId = realmConfig.getRealmId();
        this.session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComposant formContainer = new FormComposant();

        formContainer.add(new Rules().createTitle(translate("T10SecurityMonitorTitle")));

        Button refreshButton = new Button(translate("T10ButtonRefresh"));
        refreshButton.addClickListener(e -> refresh());
        formContainer.add(new ButtonRow(buttonBlue, refreshButton, false));

        formContainer.add(new Rules().createRuleGuideLine());
        formContainer.add(new Rules().createTitle(translate("T10SecurityMonitorLockoutsTitle")));
        buildLockoutGrid();
        formContainer.add(lockoutGrid);

        formContainer.add(new Rules().createRuleGuideLine());
        formContainer.add(new Rules().createTitle(translate("T10SecurityMonitorRateLimitTitle")));
        formContainer.add(new Rules().createRuleLabelLeft(translate("T10SecurityMonitorRateLimitCaps")
                + " " + IpRateLimiter.getStrictCap() + " / " + IpRateLimiter.getRelaxedCap()));
        buildRateLimitGrid();
        formContainer.add(rateLimitGrid);

        getContent().add(formContainer);
        refresh();
    }

    private void buildLockoutGrid() {
        lockoutGrid.addDynamicColumn(translate("T10SecurityMonitorColumnKey"), BruteForceGuard.ActiveLockout::key);
        lockoutGrid.addDynamicColumn(translate("T10SecurityMonitorColumnFailureCount"), BruteForceGuard.ActiveLockout::failureCount);
        lockoutGrid.addDynamicColumn(translate("T10SecurityMonitorColumnRetryAfter"), l -> l.retryAfterSeconds() + "s");
        lockoutGrid.addComponentColumn(translate("T10SecurityMonitorColumnAction"), this::unlockButton);
    }

    private void buildRateLimitGrid() {
        rateLimitGrid.addDynamicColumn(translate("T10SecurityMonitorColumnKey"), IpRateLimiter.ActiveWindow::key);
        rateLimitGrid.addDynamicColumn(translate("T10SecurityMonitorColumnCount"), IpRateLimiter.ActiveWindow::count);
    }

    private Button unlockButton(BruteForceGuard.ActiveLockout lockout) {
        Button button = new Button(translate("T10SecurityMonitorUnlockAction"));
        button.addClickListener(e -> {
            BruteForceGuard.recordSuccess(lockout.key());
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "security.unlock", "key=" + lockout.key());
            new SnackBar(translate("T10SnackbarMAJreussite"), SnackBar.Type.SUCCESS).show();
            refresh();
        });
        return button;
    }

    /**
     * This realm's lockouts and rate windows only. The keys carry their realm (BruteForceGuard#realmOf),
     * and the whole lists gave an administrator of one realm the addresses under attack on every other
     * realm — with the button to unlock them.
     */
    private void refresh() {
        lockoutGrid.setItems(BruteForceGuard.listActiveLockouts(realmId));
        rateLimitGrid.setItems(IpRateLimiter.listActiveWindows(realmId));
    }

    private String translate(String key) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, session);
    }
}
