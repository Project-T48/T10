package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.security.BruteForceGuard;
import com.projectt48.T10.security.IpRateLimiter;
import com.projectt48.vaadinUi.utils.FontAwesomeIcon;
import com.projectt48.vaadinUi.utils.FontAwesomeStyle;
import com.projectt48.vaadinUi.components.feedback.EmptyState;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.gridtable.GridTable;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.server.VaadinSession;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;

/**
 * Read-only (plus a per-key manual unlock) view into the two in-memory protections that previously
 * had no admin-facing window at all: BruteForceGuard's per-account lockouts and IpRateLimiter's
 * per-IP rate windows.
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
        FormComponent formContainer = new FormComponent();

        formContainer.add(new Rules().createTitle(translate("T10SecurityMonitorTitle")));

        Button refreshButton = new Button(translate("T10ButtonRefresh"));
        refreshButton.addClickListener(e -> refresh());
        formContainer.add(new ButtonRow(buttonBlue, refreshButton));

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
        // Empty is the healthy state here, and should read as one.
        lockoutGrid.setEmptyState(EmptyState.builder(translate("T10SecurityMonitorLockoutsEmpty"))
                .icon(FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "lock-open"))
                .compact(true)
                .build());
    }

    private void buildRateLimitGrid() {
        rateLimitGrid.addDynamicColumn(translate("T10SecurityMonitorColumnKey"), IpRateLimiter.ActiveWindow::key);
        rateLimitGrid.addDynamicColumn(translate("T10SecurityMonitorColumnCount"), IpRateLimiter.ActiveWindow::count);
        rateLimitGrid.setEmptyState(EmptyState.builder(translate("T10SecurityMonitorRateLimitEmpty"))
                .icon(FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "gauge-high"))
                .compact(true)
                .build());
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

    /** This realm's lockouts and rate windows only. */
    private void refresh() {
        lockoutGrid.setItems(BruteForceGuard.listActiveLockouts(realmId));
        rateLimitGrid.setItems(IpRateLimiter.listActiveWindows(realmId));
    }

    private String translate(String key) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, session);
    }
}
