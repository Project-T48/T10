package com.projectt48.T10.view;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.projectt48.T10.api.*;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.enums.RgpdCategory;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.*;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.IdentityProofRefusedException;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.T10.records.*;
import com.projectt48.T10.view.part.OtpDisablePartOne;
import com.projectt48.T10.view.popupContent.DisplayApiToken;
import com.projectt48.T10.view.popupContent.DisplaySecureKey;
import com.projectt48.T10.view.popupContent.EnterRescueKeyForOperation;
import com.projectt48.T10.view.popupContent.OtpGenerate;
import com.projectt48.modelUnify.enums.ExportFormat;
import com.projectt48.vaadinUi.utils.T48Theme;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.*;
import com.projectt48.vaadinUi.vaadinComposant.playcircleanimation.PlayCircleAnimation;
import com.projectt48.vaadinUi.vaadinComposant.popup.Popup;
import com.projectt48.vaadinUi.utils.FontAwesomeIcon;
import com.projectt48.vaadinUi.utils.FontAwesomeStyle;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.tablayout.TabLayout;
import com.projectt48.T10.view.part.AccountRequestTable;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.checkbox.CheckboxGroup;
import com.vaadin.flow.component.html.Anchor;
import com.vaadin.flow.component.icon.VaadinIcon;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.HasDynamicTitle;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.server.streams.DownloadHandler;
import com.vaadin.flow.server.streams.DownloadResponse;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.*;

/** User profile and account security management view. */
@Route("resumeAccount")
@AccountRealm(bindsRealm = false, requiredRoleForNoPublicAccess = Role.USER, anyRealm = true)
public class resumeAccount extends Composite<VerticalLayout> implements BeforeEnterObserver, HasDynamicTitle {

    private final FormComposant globalPart = new FormComposant();
    private final FormComposant selectPart = new FormComposant();
    private AppConfig realmConfig;
    private String idUser;
    private boolean darkTheme;
    private Rules rule;

    public resumeAccount() {
        getContent().setPadding(false);
        getContent().setMargin(false);
        getContent().removeAll();
    }

    @Override
    public void beforeEnter(BeforeEnterEvent event) {
        VaadinSession session = event.getUI().getSession();

        this.realmConfig = Realms.getCurrentRealmConfig(session);
        if (!Auth.isAuthenticated(this.realmConfig.getRealmId(), session)) {
            Forward.to(event, loginView.class);
            return;
        }
        this.idUser = Accounts.getCurrentUser(this.realmConfig.getRealmId(), session)
                .map(PublicUserInfo::idUser)
                .orElse(null);
        this.darkTheme = Prefs.isDarkTheme(session);
        T48Theme.apply(this.darkTheme);
        // Counted at the login, said once, wherever the person lands first (see Auth)
        int waiting = Auth.consumePendingAccountRequestsNotice(session);
        if (waiting > 0) {
            new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(),
                    "T10AccountRequestsWaitingNotice", session) + " (" + waiting + ")",
                    SnackBar.Type.SUCCESS).show();
        }
        new PlayCircleAnimation(
                this,
                PlayCircleAnimation.getAnimationStyleByTheme(this.darkTheme),
                this::globalPart
        );
    }

    private void switchRealm(AppConfig newConfig) {
        if (newConfig == null) return;

        VaadinSession session = VaadinSession.getCurrent();

        // Not authenticated on the new realm: redirect to its login.
        if (!Auth.isAuthenticated(newConfig.getRealmId(), session)) {
            Realms.setRequestedRealm(newConfig.getRealmId(), session);
            getUI().ifPresent(ui -> ui.navigate(loginView.class));
            return;
        }

        this.realmConfig = newConfig;
        // Same reason as above: nothing else here changes route, so without this a reload of this
        // same page would fall back to the realm that was current before the switch.
        Realms.setRequestedRealm(newConfig.getRealmId(), session);

        this.idUser = Accounts.getCurrentUser(newConfig.getRealmId(), session)
                .map(PublicUserInfo::idUser)
                .orElse(null);
        this.darkTheme = Prefs.isDarkTheme(session);
        T48Theme.apply(this.darkTheme);
        selectContent();
    }

    private void globalPart() {
        globalPart.clear();
        rule = new Rules();

        CardContainer globalTitleCard = new CardContainer();
        globalTitleCard.createCardParticularDev(rule.createTitle(
                Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10KeyTitleGlobalPart", VaadinSession.getCurrent())
        ));
        rule.createRuleCenter(globalTitleCard);
        rule.createRuleGuideLine();

        Checkbox toggleTheme = new Checkbox();
        toggleTheme.setValue(darkTheme);

        toggleTheme.addValueChangeListener(e -> {
            Prefs.updatePreferences(idUser, e.getValue(), Prefs.getLocale(VaadinSession.getCurrent()));
            T48Theme.toggle();
            new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarMAJreussite", VaadinSession.getCurrent()), SnackBar.Type.SUCCESS).show();
        });

        globalPart.add(new ToggleButtonRow(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SettingTheme", VaadinSession.getCurrent()), toggleTheme, true));

        // Three tabs rather than one long column: this page had grown to hold the identity, the
        // theme, the data, the keys, the tokens, the passkeys
        FontAwesomeIcon accountIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "user");
        FontAwesomeIcon realmsIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "layer-group");
        FontAwesomeIcon securityIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "shield-halved");
        TabLayout tabs = new TabLayout(TabLayout.Orientation.HORIZONTAL, false);
        tabs.addTab(translate("T10TabAccount"), accountIcon, true, () -> globalPart);
        tabs.addTab(translate("T10TabRealms"), realmsIcon, false,
                () -> new AccountRequestTable(this.realmConfig, this.idUser));
        tabs.addTab(translate("T10TabSecurity"), securityIcon, true, this::realmTabContent);
        rule.createRuleCenter(tabs);

        getContent().add(ViewHeaderFooter.mainContent(this.realmConfig, rule));
    }

    /**
     * The tab of the realm being looked at: which one, and everything that belongs to the account
     * there (see selectContent) — identifier, password, second factor, rescue keys, tokens,
     * passkeys.
     */
    private Component realmTabContent() {
        Div content = new Div();
        content.setWidthFull();
        Rules tabRule = new Rules();

        // The realms this account is authenticated on (see Auth#getAuthenticatedRealms), resolved
        // to their config via Realms#getRealmConfig.
        Select<AppConfig> select = new Select<>();
        select.setItems(Auth.getAuthenticatedRealms(VaadinSession.getCurrent()).stream()
                .map(Realms::getRealmConfig)
                .flatMap(Optional::stream)
                .toList());
        select.setItemLabelGenerator(AppConfig::getAppName);
        select.setValue(this.realmConfig);
        select.addValueChangeListener(e -> {
            AppConfig selected = e.getValue();
            if (selected != null && !selected.getRealmId().equals(this.realmConfig.getRealmId())) {
                switchRealm(selected);
            }
        });
        content.add(new CardContainer().createCard70(
                new SelectRow<AppConfig>(translate("T10SelectRealmLabel"), translate("T10SelectRealmHelp"),
                        select, true)));
        content.add(tabRule.createRuleGuideLine());

        CardContainer realmTitleCard = new CardContainer();
        realmTitleCard.createCardParticularDev(tabRule.createTitle(translate("T10KeyTitleRealmPart")));
        content.add(realmTitleCard);
        selectContent();
        content.add(selectPart);
        return content;
    }

    private void selectContent() {
        selectPart.clear();
        if (this.idUser == null) {
            return;
        }
        // --- 1. Username field ---
        TextField usernameField = new TextField();
        usernameField.setValue(Accounts.getUsername(this.realmConfig.getRealmId(), this.idUser));
        usernameField.setId("username");
        usernameField.setWidthFull();
        usernameField.setRequired(true);

        Button userNameButton = new Button(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10ValidateButton", VaadinSession.getCurrent()));
        userNameButton.addClickListener(e -> {
            String newUsername = usernameField.getValue();
            if (newUsername.isBlank()
                    || newUsername.equals(Accounts.getUsername(this.realmConfig.getRealmId(), this.idUser))) {
                return;
            }
            // Checked before a key is asked for: a name already taken costs nothing to find out.
            if (Accounts.existsByUsername(this.realmConfig.getRealmId(), newUsername)) {
                new SnackBar(translate("T10SnackbarConfEditError"), SnackBar.Type.ERROR).show();
                return;
            }
            askKeyThen(key -> {
                try {
                    boolean done = Accounts.updateUsername(this.realmConfig.getRealmId(), newUsername, key,
                            VaadinSession.getCurrent());
                    new SnackBar(translate(done ? "T10SnackbarMAJreussite" : "T10SnackbarConfEditError"),
                            done ? SnackBar.Type.SUCCESS : SnackBar.Type.ERROR).show();
                } catch (IdentityProofRefusedException refused) {
                    keyRefused();
                } catch (IllegalArgumentException refused) {
                    new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
                }
            });
        });

        selectPart.createMultiColumnRow(true,
                new TextFieldRow(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10ChangeUsernameLabel", VaadinSession.getCurrent()), usernameField, true),
                new ButtonRow(buttonBlue, userNameButton, false)
        );

        // --- 1bis. Language selection ---
        // Combines locales explicitly declared by the realm (LocaleSupport) with those discovered
        // from present "account" translation files (i18n.discoverAvailableLocales).
        Select<Locale> localeSelect = new Select<>();
        localeSelect.setItems(i18n.getAvailableLocalesForRealm(this.realmConfig));
        localeSelect.setItemLabelGenerator(locale -> locale.getDisplayLanguage(locale));
        localeSelect.setValue(Prefs.getLocale(VaadinSession.getCurrent()));

        localeSelect.addValueChangeListener(e -> {
            if (!e.isFromClient() || e.getValue() == null) return;
            Prefs.updatePreferences(idUser, resumeAccount.this.darkTheme, e.getValue());
            new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarMAJreussite", VaadinSession.getCurrent()), SnackBar.Type.SUCCESS).show();
            UI.getCurrent().getPage().reload();
        });

        selectPart.add(new SelectRow<>(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SettingLanguage", VaadinSession.getCurrent()), localeSelect, true));

        // --- 2. Enable/disable 2FA (OTP) ---
        boolean is2FaActive = Otp.isUseOtp(this.realmConfig.getRealmId(), this.idUser);

        Checkbox toggleOtp = new Checkbox();
        toggleOtp.setValue(is2FaActive);

        toggleOtp.addValueChangeListener(e -> {
            if (e.isFromClient()) {
                if (Boolean.TRUE.equals(e.getValue())) {
                    Popup popupContainer = new Popup(null, false, RandomText.generate(Length.idShort));

                    OtpGenerate contentForm = new OtpGenerate(
                            this.realmConfig,
                            Accounts.getUsername(this.realmConfig.getRealmId(), this.idUser),
                            secret -> {
                                if (Otp.updateTwoFactorSecret(this.realmConfig.getRealmId(), this.idUser, secret)) {
                                    new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarMAJreussite", VaadinSession.getCurrent()), SnackBar.Type.SUCCESS).show();
                                    popupContainer.close();
                                } else {
                                    toggleOtp.setValue(false);
                                    new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarConfEditError", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                                }
                            }, popupContainer
                    );

                    popupContainer.setPopupStateListener(new Popup.PopupStateListener() {
                        @Override
                        public void onOpen() {
                        }

                        @Override
                        public void onCloseByButton() {
                            toggleOtp.setValue(false);
                        }

                        @Override
                        public void onClose() {
                            if (!Otp.isUseOtp(realmConfig.getRealmId(), resumeAccount.this.idUser)) {
                                toggleOtp.setValue(false);
                            }
                        }
                    });
                    popupContainer.add(contentForm);
                    popupContainer.open();

                } else {
                    toggleOtp.setValue(true);

                    Popup popupContainer = new Popup(null, false, RandomText.generate(Length.idShort));

                    OtpDisablePartOne disableForm = new OtpDisablePartOne(this.realmConfig, this.idUser, false, false, () -> {
                        toggleOtp.setValue(false);
                        popupContainer.close();
                    }, popupContainer);

                    popupContainer.add(disableForm);
                    popupContainer.open();
                }
            }
        });

        selectPart.add(new ToggleButtonRow(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountCreateOtp", VaadinSession.getCurrent()), Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountCreateOtpHelp", VaadinSession.getCurrent()), toggleOtp, true));
        selectPart.add(rule.createRuleGuideLine());

        // Asking for keys is an order (see addOrderSection): what stays here is how many are left.
        TextField numberOfKey = new TextField();
        numberOfKey.setValue(remainingKeys());
        numberOfKey.setId("numberOfKey");
        numberOfKey.setWidthFull();
        numberOfKey.setReadOnly(true);
        selectPart.add(new TextFieldRow(translate("T10KeyRemainingLabel"), numberOfKey, true));
        selectPart.add(rule.createRuleGuideLine());

        // --- 4. Passkeys (WebAuthn) ---
        addPasskeySection();

        selectPart.add(rule.createRuleGuideLine());

        // --- 5. API tokens ---
        addApiTokenSection();

        selectPart.add(rule.createRuleGuideLine());

        addOrderSection(numberOfKey);
    }

    /**
     * What waits for the next connection to this realm, one toggle per order: on asks, off
     * withdraws, before or after that reconnection.
     */
    private void addOrderSection(TextField numberOfKey) {
        String realmId = this.realmConfig.getRealmId();
        selectPart.add(rule.createTitle(translate("T10OrderTitle")));

        Map<PendingOrderType, Checkbox> toggles = new EnumMap<>(PendingOrderType.class);
        Map<PendingOrderType, Component> actions = new EnumMap<>(PendingOrderType.class);
        Runnable refresh = () -> {
            Set<PendingOrderType> waiting = Orders.waiting(realmId, VaadinSession.getCurrent());
            boolean erasureWaiting = waiting.stream().anyMatch(PendingOrderType::isErasure);
            toggles.forEach((type, toggle) -> {
                toggle.setValue(waiting.contains(type));
                // What would be refused or change nothing is shown here rather than answered later:
                // nothing beside an erasure, no top-up beside a reset.
                boolean useless = type == PendingOrderType.addKey && waiting.contains(PendingOrderType.resetKey);
                toggle.setEnabled(type.isErasure() || !erasureWaiting && !useless);
            });
            actions.forEach((type, action) ->
                    action.setVisible(Orders.isReady(realmId, type, VaadinSession.getCurrent())));
        };

        for (PendingOrderType type : PendingOrderType.values()) {
            Checkbox toggle = new Checkbox();
            toggle.addValueChangeListener(event -> {
                if (!event.isFromClient()) {
                    return;
                }
                if (event.getValue()) {
                    boolean placed = Orders.ask(realmId, type, VaadinSession.getCurrent());
                    new SnackBar(translate(placed ? "T10OrderPlaced" : "T10OrderRefusedErasurePending"),
                            placed ? SnackBar.Type.SUCCESS : SnackBar.Type.ERROR).show();
                } else if (Orders.withdraw(realmId, type, VaadinSession.getCurrent())) {
                    new SnackBar(translate("T10OrderWithdrawn"), SnackBar.Type.SUCCESS).show();
                }
                refresh.run();
            });
            toggles.put(type, toggle);
            selectPart.add(new ToggleButtonRow(translate(orderLabel(type)), translate(orderHelp(type)), toggle, false));

            Component action = orderAction(type, numberOfKey, refresh);
            actions.put(type, action);
            selectPart.add(action);
        }
        refresh.run();
    }

    private static String orderLabel(PendingOrderType type) {
        return switch (type) {
            case resetKey -> "T10OrderResetKey";
            case addKey -> "T10OrderAddKey";
            case exportData -> "T10OrderExportData";
            case eraseAccount -> "T10OrderEraseAccount";
            case eraseIdentity -> "T10OrderEraseIdentity";
        };
    }

    private static String orderHelp(PendingOrderType type) {
        return switch (type) {
            case resetKey -> "T10OrderResetKeyHelp";
            case addKey -> "T10OrderAddKeyHelp";
            case exportData -> "T10OrderExportDataHelp";
            case eraseAccount -> "T10OrderEraseAccountHelp";
            case eraseIdentity -> "T10OrderEraseIdentityHelp";
        };
    }

    /** Carrying out an order this session may carry out; hidden until it may. */
    private Component orderAction(PendingOrderType type, TextField numberOfKey, Runnable refresh) {
        String realmId = this.realmConfig.getRealmId();
        return switch (type) {
            case resetKey, addKey -> {
                Button collect = new Button(translate("T10KeyButtonCollect"));
                collect.addClickListener(e -> showCollectedKeys(numberOfKey, refresh));
                yield new ButtonRow(buttonGreen, collect, false);
            }
            case exportData -> exportAction(refresh);
            case eraseAccount, eraseIdentity -> {
                Button confirm = new Button(translate("T10DeleteConfirmButton"));
                confirm.addClickListener(e -> {
                    boolean erased = type == PendingOrderType.eraseIdentity
                            ? Rgpd.eraseIdentity(realmId, VaadinSession.getCurrent())
                            : Rgpd.eraseAccount(realmId, VaadinSession.getCurrent());
                    if (!erased) {
                        new SnackBar(translate("T10OrderRefusedByApp"), SnackBar.Type.ERROR).show();
                        return;
                    }
                    new SnackBar(translate("T10SnackbarMAJreussite"), SnackBar.Type.SUCCESS).show();
                    UI.getCurrent().navigate("/");
                });
                yield new ButtonRow(buttonRed, confirm, false);
            }
        };
    }

    /** The categories and format are chosen when the export is collected, not when it is asked. */
    private Component exportAction(Runnable refresh) {
        String realmId = this.realmConfig.getRealmId();
        FormComposant exportPart = new FormComposant();

        // BRUT is not a document format, and PROPERTIES (new in modelUnify 3.0.0) flattens nested
        // structures into dotted keys: neither renders a GDPR export faithfully.
        List<ExportFormat> exportFormats = new ArrayList<>(List.of(ExportFormat.values()));
        exportFormats.remove(ExportFormat.BRUT);
        exportFormats.remove(ExportFormat.PROPERTIES);
        Select<ExportFormat> selectFormat = new Select<>();
        selectFormat.setItems(exportFormats);
        selectFormat.setItemLabelGenerator(Enum::name);
        selectFormat.setValue(ExportFormat.JSON);

        // Everything ticked by default: the complete export stays the path of least effort, and
        // narrowing is the deliberate act
        CheckboxGroup<RgpdCategory> categoryGroup = new CheckboxGroup<>();
        categoryGroup.setItems(RgpdCategory.values());
        categoryGroup.setItemLabelGenerator(category -> translate(category.getLabelKey()));
        categoryGroup.setValue(RgpdCategory.all());

        Anchor downloadLink = new Anchor();
        downloadLink.getElement().setAttribute("download", true);
        Button downloadButton = new Button(translate("T10KeyButtonDownload"), VaadinIcon.DOWNLOAD.create());
        downloadLink.add(downloadButton);
        downloadLink.setVisible(false);
        downloadButton.addClickListener(v -> {
            downloadLink.removeHref();
            exportPart.setVisible(false);
        });

        Button collect = new Button(translate("T10RgpdExportCollectButton"));
        collect.addClickListener(event -> {
            Optional<String> fileContent = Rgpd.export(selectFormat.getValue(), realmId,
                    categoryGroup.getValue(), VaadinSession.getCurrent());
            if (fileContent.isEmpty()) {
                new SnackBar(translate("T10OrderRefusedByApp"), SnackBar.Type.ERROR).show();
                return;
            }
            byte[] fileBytes = fileContent.get().getBytes(StandardCharsets.UTF_8);
            DownloadHandler txtHandler = DownloadHandler.fromInputStream(e ->
                    new DownloadResponse(
                            new ByteArrayInputStream(fileBytes),
                            "T10-rgpd." + selectFormat.getValue().name().toLowerCase(),
                            "text/plain",
                            fileBytes.length
                    ));
            new SnackBar(translate("T10SnackbarMAJreussite"), SnackBar.Type.SUCCESS).show();
            // Carried out: its toggle goes off, and the file stays offered until it is downloaded.
            refresh.run();
            exportPart.setVisible(true);
            downloadLink.setHref(txtHandler);
            downloadLink.setVisible(true);
            collect.setEnabled(false);
        });

        exportPart.add(new CheckboxGroupRow<>(translate("T10RgpdCategoriesLabel"), categoryGroup, false));
        exportPart.createMultiColumnRow(true, new SelectRow<>(null, selectFormat, false),
                new ButtonRow(buttonGreen, collect, false),
                new AnchorRow(downloadLink, false));
        return exportPart;
    }

    private String remainingKeys() {
        return RescueKeys.countRemainingRescueKeys(this.realmConfig.getRealmId(), this.idUser)
                + " / " + RescueKeys.getRescueKeyLength();
    }

    /** Issue, list and revoke API tokens for this account on this realm. */
    private void addApiTokenSection() {
        String realmId = this.realmConfig.getRealmId();
        VaadinSession session = VaadinSession.getCurrent();

        selectPart.add(rule.createTitle(translate("T10ApiTokenTitle")));

        TextField labelField = new TextField();
        labelField.setWidthFull();
        labelField.setPlaceholder(translate("T10ApiTokenLabelPlaceholder"));

        Set<Role> heldRoles = Roles.getRoles(realmId, this.idUser);
        CheckboxGroup<Role> roleGroup = new CheckboxGroup<>();
        roleGroup.setItems(heldRoles);

        Select<TokenLifetime> lifetimeSelect = new Select<>();
        lifetimeSelect.setItems(TokenLifetime.values());
        lifetimeSelect.setItemLabelGenerator(lifetime -> lifetime.label(realmId, session));
        lifetimeSelect.setValue(TokenLifetime.DEFAULT);

        Button createButton = new Button(translate("T10ApiTokenCreateButton"));
        createButton.addClickListener(e -> askKeyThen(key -> {
            String label = labelField.isEmpty() ? translate("T10ApiTokenDefaultLabel") : labelField.getValue();
            ApiTokenIssued issued;
            try {
                issued = Tokens.issue(realmId, label, roleGroup.getValue(),
                        lifetimeSelect.getValue().duration(), key, session);
            } catch (IdentityProofRefusedException refused) {
                keyRefused();
                return;
            } catch (IllegalArgumentException roleNotHeld) {
                // A role taken away since this screen was drawn: say so, and redraw the picker from
                // what the account holds now.
                new SnackBar(translate("T10ApiTokenRoleNotHeld"), SnackBar.Type.ERROR).show();
                selectContent();
                return;
            }

            Popup popupContainer = new Popup(null, true, RandomText.generate(Length.idShort));
            popupContainer.add(new DisplayApiToken(realmId, issued.token(), popupContainer));
            popupContainer.open();
            popupContainer.setPopupStateListener(new Popup.PopupStateListener() {
                @Override
                public void onOpen() {
                }

                @Override
                public void onCloseByButton() {
                    selectContent();
                }

                @Override
                public void onClose() {
                    selectContent();
                }
            });
        }));

        selectPart.createMultiColumnRow(true,
                new TextFieldRow(translate("T10ApiTokenLabelLabel"), labelField, true),
                new SelectRow<>(translate("T10ApiTokenExpiryLabel"), lifetimeSelect, false),
                new ButtonRow(buttonGreen, createButton, false)
        );
        selectPart.add(new CheckboxGroupRow<>(translate("T10ApiTokenRolesLabel"), roleGroup, false));

        List<ApiTokenInfo> tokens = Tokens.list(realmId, this.idUser);
        if (tokens.isEmpty()) {
            return;
        }
        selectPart.add(rule.createRuleGuideLine());

        long now = System.currentTimeMillis();
        for (ApiTokenInfo token : tokens) {
            TextField summary = new TextField();
            summary.setValue(describe(token, now));
            summary.setWidthFull();
            summary.setReadOnly(true);
            if (!token.isRevoked()) {
                Button revokeButton = new Button(translate("T10ApiTokenRevokeButton"));
                // Already revoked or expired: nothing left to revoke, and offering the button would
                // suggest the token is still doing something.
                revokeButton.setEnabled(token.isUsableAt(now));
                revokeButton.addClickListener(e -> askKeyThen(key -> {
                    try {
                        boolean done = Tokens.revoke(realmId, token.publicId(), key, VaadinSession.getCurrent());
                        new SnackBar(translate(done ? "T10SnackbarMAJreussite" : "T10SnackbarConfEditError"),
                                done ? SnackBar.Type.SUCCESS : SnackBar.Type.ERROR).show();
                    } catch (IdentityProofRefusedException refused) {
                        keyRefused();
                        return;
                    }
                    selectContent();
                }));

                selectPart.createMultiColumnRow(true,
                        new TextFieldRow(null, summary, false),
                        new ButtonRow(buttonRed, revokeButton, false)
                );
            }
        }
        // Offered while at least one token still works.
        if (tokens.stream().anyMatch(token -> token.isUsableAt(now))) {
            Button revokeAllButton = new Button(translate("T10ApiTokenRevokeAllButton"));
            revokeAllButton.addClickListener(e -> askKeyThen(key -> {
                int revoked;
                try {
                    revoked = Tokens.revokeAll(realmId, key, VaadinSession.getCurrent());
                } catch (IdentityProofRefusedException refused) {
                    keyRefused();
                    return;
                }
                new SnackBar(translate("T10ApiTokenRevokedCount") + " " + revoked, SnackBar.Type.SUCCESS).show();
                selectContent();
            }));
            selectPart.add(new ButtonRow(buttonRed, revokeAllButton, false));
        }
    }

    /** One line describing a token: its label, its state, and what it may do. */
    private String describe(ApiTokenInfo token, long now) {
        String state;
        if (token.isRevoked()) {
            state = translate("T10ApiTokenStateRevoked");
        } else if (token.isExpiredAt(now)) {
            state = translate("T10ApiTokenStateExpired");
        } else {
            state = translate("T10ApiTokenStateActive");
        }
        String used = token.wasNeverUsed()
                ? translate("T10ApiTokenNeverUsed")
                : translate("T10ApiTokenLastUsed") + " " + new Date(token.lastUsedAt());
        return (token.label() == null ? "" : token.label() + " — ")
                + token.publicId() + " — " + state + " — " + used
                + " — " + (token.roles().isEmpty() ? Role.GUEST.name() : token.roles());
    }

    private String translate(String key) {
        return Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), key, VaadinSession.getCurrent());
    }

    /** Asks for one rescue key, then runs the action with it. */
    private void askKeyThen(java.util.function.Consumer<String> action) {
        Popup popup = new Popup(null, false, RandomText.generate(Length.idShort));
        EnterRescueKeyForOperation form = new EnterRescueKeyForOperation(this.realmConfig.getRealmId(), this.idUser,
                code -> {
                    popup.close();
                    action.accept(code);
                },
                popup::close, popup);
        popup.add(form);
        popup.open();
    }

    /** Hands over the keys an order was placed for, and says so either way. */
    private void showCollectedKeys(TextField numberOfKey, Runnable refresh) {
        List<String> keys;
        try {
            keys = Orders.collectKeys(this.realmConfig.getRealmId(), VaadinSession.getCurrent());
        } catch (RuntimeException refused) {
            new SnackBar(translate("T10KeyOrderFailed"), SnackBar.Type.ERROR).show();
            return;
        }
        if (keys.isEmpty()) {
            new SnackBar(translate("T10KeyOrderNothing"), SnackBar.Type.ERROR).show();
            refresh.run();
            return;
        }
        new SnackBar(translate("T10KeyOrderDone"), SnackBar.Type.SUCCESS).show();

        Popup popupContainer = new Popup(null, false, RandomText.generate(Length.idShort));
        popupContainer.add(new DisplaySecureKey(this.realmConfig.getRealmId(), keys, popupContainer));
        popupContainer.setPopupStateListener(new Popup.PopupStateListener() {
            @Override
            public void onOpen() {
            }

            @Override
            public void onCloseByButton() {
            }

            @Override
            public void onClose() {
                numberOfKey.setValue(remainingKeys());
                refresh.run();
            }
        });
        popupContainer.open();
    }

    /** What every key-guarded action says when the key is refused by the server. */
    private void keyRefused() {
        new SnackBar(translate("T10RestoryKeyNoValid"), SnackBar.Type.ERROR).show();
    }
    /**
     * Adds a new passkey (browser-side WebAuthn ceremony, see WebAuthnBridge) and lists passkeys
     * already registered for this account on this realm, with deletion support.
     */
    private void addPasskeySection() {
        String realmId = this.realmConfig.getRealmId();

        TextField passkeyLabelField = new TextField();
        passkeyLabelField.setWidthFull();
        passkeyLabelField.setPlaceholder(Prefs.translate(realmId, I18nName.account.getValue(), "T10PasskeyLabelPlaceholder", VaadinSession.getCurrent()));

        Button addPasskeyButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10PasskeyAddButton", VaadinSession.getCurrent()));
        // The key is asked for before the ceremony, not after: making somebody touch their
        // authenticator and only then telling them the key was wrong would be a poor trade.
        addPasskeyButton.addClickListener(e -> askKeyThen(rescueKey -> {
            String rpId = RequestOrigin.currentHost();
            String origin = RequestOrigin.currentOrigin();
            if (rpId == null || origin == null) {
                new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarConfEditError", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                return;
            }
            String label = (passkeyLabelField.getValue() == null || passkeyLabelField.getValue().isBlank())
                    ? Prefs.translate(realmId, I18nName.account.getValue(), "T10PasskeyDefaultLabel", VaadinSession.getCurrent())
                    : passkeyLabelField.getValue();

            VaadinSession session = VaadinSession.getCurrent();
            String username = Accounts.getUsername(realmId, this.idUser);
            WebAuthnRegistrationChallenge challenge = Passkeys.startPasskeyRegistration(
                    realmId, this.idUser, username, username, rpId, this.realmConfig.getAppName(), session);

            WebAuthnBridge.create(UI.getCurrent().getPage(), challenge.optionsJSON(), jsonResult -> {
                JsonObject parsed = JsonParser.parseString(jsonResult).getAsJsonObject();
                if (parsed.has("error")) {
                    new SnackBar(parsed.get("error").getAsString(), SnackBar.Type.ERROR).show();
                    return;
                }
                boolean success;
                try {
                    success = Passkeys.registerPasskey(realmId, label, origin, rpId, jsonResult, rescueKey, session);
                } catch (IdentityProofRefusedException refused) {
                    keyRefused();
                    return;
                }
                if (success) {
                    new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarMAJreussite", VaadinSession.getCurrent()), SnackBar.Type.SUCCESS).show();
                } else {
                    new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarConfEditError", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                }
                selectContent();
            });
        }));

        selectPart.createMultiColumnRow(true,
                new TextFieldRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10PasskeyTitle", VaadinSession.getCurrent()), Prefs.translate(realmId, I18nName.account.getValue(), "T10PasskeyTitleHelp", VaadinSession.getCurrent()), passkeyLabelField, true)
                , new ButtonRow(buttonGreen, addPasskeyButton, false)
        );
        List<WebAuthnCredentialInfo> webAuthnCredentialInfos = Passkeys.listPasskeys(realmId, this.idUser);

        if (!webAuthnCredentialInfos.isEmpty()) {
            selectPart.add(rule.createRuleGuideLine());

            for (WebAuthnCredentialInfo credential : webAuthnCredentialInfos) {
                TextField labelField = new TextField();
                labelField.setValue(credential.label() != null ? credential.label()
                        : Prefs.translate(realmId, I18nName.account.getValue(), "T10PasskeyDefaultLabel", VaadinSession.getCurrent()));
                labelField.setWidthFull();
                labelField.setReadOnly(true);

                Button deleteButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10PasskeyRevokeButton", VaadinSession.getCurrent()));
                deleteButton.addClickListener(e -> askKeyThen(key -> {
                    try {
                        Passkeys.revokePasskey(realmId, credential.credentialIdBase64(), key,
                                VaadinSession.getCurrent());
                    } catch (IdentityProofRefusedException refused) {
                        keyRefused();
                        return;
                    }
                    selectContent();
                }));

                selectPart.createMultiColumnRow(true,
                        new TextFieldRow(null, labelField, false),
                        new ButtonRow(buttonRed, deleteButton, false)
                );
            }
        }
    }

    @Override
    public String getPageTitle() {
        return ViewTitle.of(this.realmConfig, "T10PageTitleAccount", VaadinSession.getCurrent());
    }

    /** The lifetimes the creation form offers. */
    private enum TokenLifetime {
        DAYS_30(Duration.ofDays(30), "T10ApiTokenExpiry30"),
        DEFAULT(Duration.ofDays(Tokens.DEFAULT_LIFETIME_DAYS), "T10ApiTokenExpiry90"),
        DAYS_365(Duration.ofDays(365), "T10ApiTokenExpiry365"),
        NEVER(null, "T10ApiTokenExpiryNever");

        private final Duration duration;
        private final String labelKey;

        TokenLifetime(Duration duration, String labelKey) {
            this.duration = duration;
            this.labelKey = labelKey;
        }

        Duration duration() {
            return duration;
        }

        String label(String realmId, VaadinSession session) {
            return Prefs.translate(realmId, I18nName.account.getValue(), labelKey, session);
        }
    }
}
