package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Admin;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.enums.BlockDuration;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.UserSearchResult;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.CheckboxGroupRow;
import com.projectt48.vaadinUi.components.form.row.CheckboxRow;
import com.projectt48.vaadinUi.components.form.row.SelectRow;
import com.projectt48.vaadinUi.components.popup.Popup;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.checkbox.CheckboxGroup;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.server.VaadinSession;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;

/**
 * Popup content opened per selected user (see UserManagement#openDetail) — roles (CheckboxGroup)
 * and admin block (duration Select + global-scope toggle).
 */
public class UserAdminDetail extends Composite<VerticalLayout> {

    public UserAdminDetail(AppConfig realmConfig, UserSearchResult user, Popup popup) {
        String realmId = realmConfig.getRealmId();
        VaadinSession session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComponent formContainer = new FormComponent();

        formContainer.add(new Rules().createTitle(user.email() + " (" + user.idUser() + ")"));

        // ===== Roles =====
        CheckboxGroup<Role> roleGroup = new CheckboxGroup<>();
        // DEV is offered only to someone who holds it on this realm
        List<Role> offered = Admin.canGrantDevRole(realmId, session)
                ? List.of(Role.USER, Role.ADMIN, Role.DEV)
                : List.of(Role.USER, Role.ADMIN);
        roleGroup.setItems(offered);
        roleGroup.setItemLabelGenerator(Enum::name);
        // Only what is offered can be pre-selected: a value outside the item list would either be
        // dropped or refused by the component.
        roleGroup.setValue(Roles.getRoles(realmId, user.idUser()).stream()
                .filter(offered::contains)
                .collect(Collectors.toSet()));
        formContainer.add(new CheckboxGroupRow<>(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementRolesLabel", session), roleGroup));

        Button saveRolesButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10ButtonSave", session));
        saveRolesButton.addClickListener(e -> {
            Set<Role> selected = roleGroup.getValue();
            try {
                // Through the session-aware API, not Roles.setRoles: it is what enforces "only a
                // DEV grants DEV", and what preserves the target's DEV when the actor has none.
                Admin.updateRoles(realmId, user.idUser(), selected, session);
            } catch (IllegalArgumentException refused) {
                new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementDevRoleRefused", session), SnackBar.Type.ERROR).show();
                return;
            }
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "user.roleChange",
                    "idUser=" + user.idUser() + ", roles=" + Roles.getRoles(realmId, user.idUser()));
            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarMAJreussite", session), SnackBar.Type.SUCCESS).show();
        });
        formContainer.add(new ButtonRow(buttonBlue, saveRolesButton));

        formContainer.add(new Rules().createRuleGuideLine());

        // ===== Block =====
        Select<BlockDuration> durationSelect = new Select<>();
        durationSelect.setItems(BlockDuration.values());
        durationSelect.setItemLabelGenerator(d -> Prefs.translate(realmId, I18nName.account.getValue(), d.getLabelKey(), session));
        durationSelect.setValue(BlockDuration.UNBLOCK);
        formContainer.add(new SelectRow<>(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementBlockDurationLabel", session), durationSelect).setLabelPosition(LabelPosition.ASIDE));

        // Offered only to a session holding ADMIN on every realm of the account: a global block
        // reaches all of them.
        boolean globalOffered = Admin.canBlockGlobally(user.idUser(), session);
        Checkbox globalCheckbox = new Checkbox();
        if (globalOffered) {
            formContainer.add(new CheckboxRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementBlockGlobalLabel", session), Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementBlockGlobalHelp", session), globalCheckbox).setLabelPosition(LabelPosition.ASIDE));
        }

        Button saveBlockButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10ButtonSave", session));
        saveBlockButton.addClickListener(e -> {
            String scopeRealm = (globalOffered && globalCheckbox.getValue()) ? null : realmId;
            BlockDuration selected = durationSelect.getValue();
            String admin = AdminAuditLogger.currentAdminIdUser();
            try {
                if (selected == null || selected == BlockDuration.UNBLOCK) {
                    Admin.unblockAccount(scopeRealm, user.idUser(), session);
                    AdminAuditLogger.log(admin, realmId, "user.unblock",
                            "idUser=" + user.idUser() + ", scope=" + (scopeRealm == null ? "global" : scopeRealm));
                } else {
                    Admin.blockAccount(scopeRealm, user.idUser(), admin, selected.getMillis(), session);
                    AdminAuditLogger.log(admin, realmId, "user.block",
                            "idUser=" + user.idUser() + ", scope=" + (scopeRealm == null ? "global" : scopeRealm) + ", duration=" + selected.name());
                }
            } catch (IllegalArgumentException refused) {
                // The session lost a realm's ADMIN since this popup opened, or the account gained a
                // realm.
                new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementBlockRefused", session), SnackBar.Type.ERROR).show();
                return;
            }
            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarMAJreussite", session), SnackBar.Type.SUCCESS).show();
            popup.close();
        });
        formContainer.add(new ButtonRow(buttonBlue, saveBlockButton));

        getContent().add(formContainer);
    }
}
