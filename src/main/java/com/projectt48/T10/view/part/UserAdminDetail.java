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
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.CheckboxGroupRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.CheckboxRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.SelectRow;
import com.projectt48.vaadinUi.vaadinComposant.popup.Popup;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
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

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;

/**
 * Popup content opened per selected user (see UserManagement#openDetail) — roles (CheckboxGroup)
 * and admin block (duration Select + global-scope toggle). Mirrors OidcConnector's role as
 * WidgetOidc's popup content: takes the Popup instance itself so it can close() after save.
 */
public class UserAdminDetail extends Composite<VerticalLayout> {

    public UserAdminDetail(AppConfig realmConfig, UserSearchResult user, Popup popup) {
        String realmId = realmConfig.getRealmId();
        VaadinSession session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComposant formContainer = new FormComposant();

        formContainer.add(new Rules().createTitle(user.email() + " (" + user.idUser() + ")"));

        // ===== Roles =====
        CheckboxGroup<Role> roleGroup = new CheckboxGroup<>();
        // DEV is offered only to someone who holds it on this realm — Admin#updateRoles refuses the
        // change anyway, and preserves the target's DEV either way, so this is what keeps an ordinary
        // administrator from meeting a checkbox that cannot work.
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
        formContainer.add(new CheckboxGroupRow<>(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementRolesLabel", session), roleGroup, false));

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
        formContainer.add(new ButtonRow(buttonBlue, saveRolesButton, false));

        formContainer.add(new Rules().createRuleGuideLine());

        // ===== Block =====
        Select<BlockDuration> durationSelect = new Select<>();
        durationSelect.setItems(BlockDuration.values());
        durationSelect.setItemLabelGenerator(d -> Prefs.translate(realmId, I18nName.account.getValue(), d.getLabelKey(), session));
        durationSelect.setValue(BlockDuration.UNBLOCK);
        formContainer.add(new SelectRow<>(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementBlockDurationLabel", session), durationSelect, true));

        // Offered only to a session holding ADMIN on every realm of the account: a global block reaches
        // all of them. Admin#blockAccount refuses it otherwise anyway.
        boolean globalOffered = Admin.canBlockGlobally(user.idUser(), session);
        Checkbox globalCheckbox = new Checkbox();
        if (globalOffered) {
            formContainer.add(new CheckboxRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementBlockGlobalLabel", session), Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementBlockGlobalHelp", session), globalCheckbox, true));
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
                // The session lost a realm's ADMIN since this popup opened, or the account gained a realm.
                new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementBlockRefused", session), SnackBar.Type.ERROR).show();
                return;
            }
            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarMAJreussite", session), SnackBar.Type.SUCCESS).show();
            popup.close();
        });
        formContainer.add(new ButtonRow(buttonBlue, saveBlockButton, false));

        getContent().add(formContainer);
    }
}
