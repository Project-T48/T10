package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Admin;
import com.projectt48.T10.api.Connections;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.UserSearchResult;
import com.projectt48.vaadinUi.utils.FontAwesomeIcon;
import com.projectt48.vaadinUi.utils.FontAwesomeStyle;
import com.projectt48.vaadinUi.components.feedback.EmptyState;
import com.projectt48.vaadinUi.components.feedback.StatusBadge;
import com.projectt48.vaadinUi.components.feedback.Tone;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.CheckboxRow;
import com.projectt48.vaadinUi.components.form.row.TextFieldRow;
import com.projectt48.vaadinUi.components.gridtable.GridTable;
import com.projectt48.vaadinUi.components.popup.Popup;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.server.VaadinSession;

import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;

/**
 * Admin user-management screen: search box (email/idUser/username) + a bounded, GridTable-paginated
 * result list.
 */
public class UserManagement extends Composite<VerticalLayout> {

    private static final int SEARCH_LIMIT = 200;

    private final AppConfig realmConfig;
    private final String realmId;
    private final GridTable<UserSearchResult> grid = new GridTable<>();
    private final TextField searchField = new TextField();
    private final Checkbox blockedOnlyCheckbox = new Checkbox();

    public UserManagement(AppConfig realmConfig) {
        this.realmConfig = realmConfig;
        this.realmId = realmConfig.getRealmId();
        VaadinSession session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComponent formContainer = new FormComponent(LabelPosition.ASIDE);

        formContainer.add(new Rules().createTitle(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementTitle", session)));

        searchField.setWidthFull();
        searchField.setPlaceholder(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementSearchPlaceholder", session));
        formContainer.add(new TextFieldRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementSearchLabel", session), searchField));

        formContainer.add(new CheckboxRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementBlockedOnlyLabel", session), blockedOnlyCheckbox));

        Button searchButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10ButtonSearch", session));
        searchButton.addClickListener(e -> {
            if (refresh() == 0) {
                new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementNoResult", VaadinSession.getCurrent()), SnackBar.Type.SUCCESS).show();
            }
        });
        formContainer.add(new ButtonRow(buttonBlue, searchButton));

        buildGrid();
        formContainer.add(grid);

        getContent().add(formContainer);
        refresh();
    }

    private void buildGrid() {
        VaadinSession session = VaadinSession.getCurrent();
        grid.addDynamicColumn(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementColumnIdUser", session), UserSearchResult::idUser);
        grid.addDynamicColumn(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementColumnEmail", session), UserSearchResult::email);
        grid.addDynamicColumn(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementColumnUsername", session), UserSearchResult::username);
        grid.addDynamicColumn(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementColumnRoles", session), u -> rolesLabel(u.idUser()));
        grid.addComponentColumn(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementColumnBlockStatus", session), u -> blockStatus(u.idUser()));
        grid.addComponentColumn(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementColumnAction", session), this::manageButton);
        grid.setEmptyState(EmptyState.builder(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementNoResult", session))
                .icon(FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "user-slash"))
                .compact(true)
                .build());
    }

    private String rolesLabel(String idUser) {
        Set<Role> roles = Roles.getRoles(realmId, idUser);
        return roles.isEmpty() ? Role.GUEST.name() : roles.stream().map(Enum::name).collect(Collectors.joining(", "));
    }

    /**
     * A badge for a blocked account — permanent or until a date, and said apart when its holder set
     * it, the emergency lock (lifted the same way: Gérer → Débloquer) —, a dash for any other.
     */
    private Component blockStatus(String idUser) {
        VaadinSession session = VaadinSession.getCurrent();
        return Admin.getActiveBlock(realmId, idUser)
                .<Component>map(b -> {
                    boolean emergency = Connections.isEmergencyLock(idUser, b);
                    String label = Prefs.translate(realmId, I18nName.account.getValue(), b.isPermanent()
                            ? (emergency ? "T10UserManagementEmergencyLockPermanent" : "T10UserManagementBlockedPermanent")
                            : (emergency ? "T10UserManagementEmergencyLockUntil" : "T10UserManagementBlockedUntil"), session);
                    return b.isPermanent()
                            ? new StatusBadge(label, Tone.ERROR)
                            : new StatusBadge(label + " " + new Date(b.timestampEnd()), Tone.WARNING);
                })
                .orElseGet(() -> new Span("—"));
    }

    private Button manageButton(UserSearchResult user) {
        Button button = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10UserManagementManageAction", VaadinSession.getCurrent()));
        button.addClickListener(e -> openDetail(user));
        return button;
    }

    private void openDetail(UserSearchResult user) {
        Popup popup = new Popup(false, RandomText.generate(Length.idShort));
        popup.add(new UserAdminDetail(realmConfig, user, popup));
        popup.open();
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
    }

    /** @return how many accounts are listed */
    private int refresh() {
        // Exclude the acting admin from their own user-management list
        String currentAdminIdUser = AdminAuditLogger.currentAdminIdUser();
        List<UserSearchResult> results = Admin.searchUsers(realmId, currentAdminIdUser, searchField.getValue(), SEARCH_LIMIT);
        if (blockedOnlyCheckbox.getValue()) {
            results = results.stream()
                    .filter(u -> Admin.getActiveBlock(realmId, u.idUser()).isPresent())
                    .collect(Collectors.toList());
        }
        grid.setItems(results);
        return results.size();
    }
}
