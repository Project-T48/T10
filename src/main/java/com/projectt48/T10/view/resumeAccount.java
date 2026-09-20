package com.projectt48.T10.view;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.projectt48.T10.api.*;
import com.projectt48.T10.enums.I18nName;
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

/**
 * User profile and account security management view.
 * Handles username changes, 2FA, rescue key regeneration, and switching between realms
 * the user is authenticated on.
 */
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
        // Counted at the login, said once, wherever the person lands first (see Auth) — the tab
        // "Mes realms" is where they are settled.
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

        // Not authenticated on the new realm: redirect to its login. Recorded first so loginView
        // (bindsRealm = false, so AccountSecurityFilter will not set it from the annotation)
        // renders this realm rather than whichever was current before the switch.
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


        // BRUT is not a document format, and PROPERTIES (new in modelUnify 3.0.0) flattens nested
        // structures into dotted keys: neither renders a GDPR export faithfully.
        List<ExportFormat> exportFormats = new java.util.ArrayList<>(List.of(ExportFormat.values()));
        exportFormats.remove(ExportFormat.BRUT);
        exportFormats.remove(ExportFormat.PROPERTIES);
        Select<ExportFormat> selectFormat = new Select<>();
        selectFormat.setItems(exportFormats);
        selectFormat.setItemLabelGenerator(Enum::name);
        selectFormat.setValue(ExportFormat.JSON);

        // Everything ticked by default: the complete export stays the path of least effort, and
        // narrowing is the deliberate act — the useful default for someone reading their own data,
        // and the safe one when the alternative is unknowingly handing over a partial document.
        CheckboxGroup<RgpdCategory> categoryGroup = new CheckboxGroup<>();
        categoryGroup.setItems(RgpdCategory.values());
        categoryGroup.setItemLabelGenerator(category ->
                Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), category.getLabelKey(), VaadinSession.getCurrent()));
        categoryGroup.setValue(RgpdCategory.all());

        Anchor downloadLink = new Anchor();
        downloadLink.getElement().setAttribute("download", true);
        Button downloadButton = new Button(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10KeyButtonDownload", VaadinSession.getCurrent()), VaadinIcon.DOWNLOAD.create());
        downloadLink.add(downloadButton);
        downloadLink.setVisible(false);
        // Registered once, here: it used to be added at every export, one more listener each time.
        downloadButton.addClickListener(v -> {
            downloadLink.removeHref();
            downloadButton.setVisible(false);
        });

        Button displayDataUser = new Button();
        displayDataUser.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10RgpdExportRequestButton", VaadinSession.getCurrent()));

        displayDataUser.addClickListener(event -> {
            Popup popupContainer = new Popup(null, false, IdUtil.generate(Length.idShort));

            EnterRescueKeyForOperation disableForm = new EnterRescueKeyForOperation(this.realmConfig.getRealmId(), idUser, (code) -> {
                popupContainer.close();
                // The categories ticked above, and the realms this session is logged into as this account
                // (Rgpd#realmsCovered). The selection used to be ignored: every export was complete.
                String fileContent = Rgpd.getDataRGPJ(selectFormat.getValue(), this.realmConfig.getRealmId(), idUser, code,
                        categoryGroup.getValue(), VaadinSession.getCurrent());
                byte[] fileBytes = fileContent.getBytes(StandardCharsets.UTF_8);
                DownloadHandler txtHandler = DownloadHandler.fromInputStream(e ->
                        new DownloadResponse(
                                new ByteArrayInputStream(fileBytes),
                                "T10-rgpd." + selectFormat.getValue().name().toLowerCase(),
                                "text/plain",
                                fileBytes.length
                        ));
                new SnackBar(Prefs.translate(realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarMAJreussite", VaadinSession.getCurrent()), SnackBar.Type.SUCCESS).show();
                downloadLink.setHref(txtHandler);
                downloadLink.setVisible(true);
                // Shown again for this export: the click that took the previous one hid it, and a second
                // export on the same page had nothing left to click.
                downloadButton.setVisible(true);

            }, popupContainer::close, popupContainer);

            popupContainer.add(disableForm);
            popupContainer.open();


        });

        Button deleteAllData = new Button();
        deleteAllData.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10DeleteAllDataButton", VaadinSession.getCurrent()));
        deleteAllData.addClickListener(event -> {
            Popup popupContainer = new Popup(null, false, IdUtil.generate(Length.idShort));

            EnterRescueKeyForOperation disableForm = new EnterRescueKeyForOperation(this.realmConfig.getRealmId(), idUser, (code) -> {
                Rgpd.deleteAllRealmData(realmConfig.getRealmId(), idUser, code, VaadinSession.getCurrent());
                new SnackBar(Prefs.translate(realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarMAJreussite", VaadinSession.getCurrent()), SnackBar.Type.SUCCESS).show();
                UI.getCurrent().navigate("/");
            }, popupContainer::close, popupContainer);

            popupContainer.add(disableForm);
            popupContainer.open();


        });

        globalPart.add(new ToggleButtonRow(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SettingTheme", VaadinSession.getCurrent()), toggleTheme, true));

        globalPart.add(rule.createRuleGuideLine());
        globalPart.add(new CheckboxGroupRow<>(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10RgpdCategoriesLabel", VaadinSession.getCurrent()), categoryGroup, false));
        globalPart.createMultiColumnRow(true, new SelectRow<>(null, selectFormat, false),
                new ButtonRow(ButtonClass.buttonGreen, displayDataUser, false),
                new AnchorRow(downloadLink, false));

        globalPart.add(rule.createRuleGuideLine());
        globalPart.add(new ButtonRow(buttonRed, deleteAllData, false));

        // Three tabs rather than one long column: this page had grown to hold the identity, the
        // theme, the data, the keys, the tokens, the passkeys — and now the realms and the requests
        // filed on this address. A tab's content is built when it is opened (the Supplier form of
        // addTab), so the realms tab reads the database only if somebody looks at it, and reads it
        // again each time rather than showing a list settled minutes ago.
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
        // to their config via Realms#getRealmConfig. A realmId the registry no longer knows
        // (removed since login) simply drops out rather than failing the whole list.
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
        // Combines locales explicitly declared by the realm (LocaleSupport) with those
        // discovered from present "account" translation files (i18n.discoverAvailableLocales).
        // Adding an account_<locale>.properties file updates this list automatically.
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
                    Popup popupContainer = new Popup(null, false, IdUtil.generate(Length.idShort));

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

                    Popup popupContainer = new Popup(null, false, IdUtil.generate(Length.idShort));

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

        Checkbox resetAllKeys = new Checkbox();
        resetAllKeys.setValue(false);

        TextField numberOfKey = new TextField();
        int enumLength = RescueKeys.getRescueKeyLength();
        numberOfKey.setValue(RescueKeys.countRemainingRescueKeys(this.realmConfig.getRealmId(), this.idUser) + " / " + enumLength);
        numberOfKey.setId("numberOfKey");
        numberOfKey.setWidthFull();
        numberOfKey.setReadOnly(true);

        Button resetKey = new Button(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10KeyButtonUpdate", VaadinSession.getCurrent()));
        resetKey.addClickListener(e -> askOwnCredentials(keys -> {
            Popup popupContainer = new Popup(null, false, IdUtil.generate(Length.idShort));
            DisplaySecureKey contentForm = new DisplaySecureKey(this.realmConfig.getRealmId(), keys, popupContainer);
            popupContainer.add(contentForm);
            popupContainer.open();

            popupContainer.setPopupStateListener(new Popup.PopupStateListener() {
                @Override
                public void onOpen() {
                }

                @Override
                public void onCloseByButton() {
                }

                @Override
                public void onClose() {
                    numberOfKey.setValue(RescueKeys.countRemainingRescueKeys(resumeAccount.this.realmConfig.getRealmId(), resumeAccount.this.idUser) + " / " + enumLength);
                    resetKey.setEnabled(false);
                }
            });
        }, resetAllKeys.getValue()));
        selectPart.createMultiColumnRow(true
                , new TextFieldRow(null, numberOfKey, true),
                FormComposant.buildColumn(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10ResetAllKeyRequest", VaadinSession.getCurrent()), new ToggleButtonRow(null, Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10ResetAllKeyHelp", VaadinSession.getCurrent()), resetAllKeys, false)),
                new ButtonRow(buttonGreen, resetKey, false)
        );
        selectPart.add(rule.createRuleGuideLine());

        // --- 4. Passkeys (WebAuthn) ---
        addPasskeySection();

        selectPart.add(rule.createRuleGuideLine());

        // --- 5. API tokens ---
        addApiTokenSection();

        selectPart.add(rule.createRuleGuideLine());

        Button deleteRealmData = new Button();
        deleteRealmData.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10DeleteRealmDataButton", VaadinSession.getCurrent()));
        deleteRealmData.addClickListener(event -> {
            Popup popupContainer = new Popup(null, false, IdUtil.generate(Length.idShort));

            EnterRescueKeyForOperation disableForm = new EnterRescueKeyForOperation(this.realmConfig.getRealmId(), idUser, (code) -> {
                Rgpd.deleteRealmData(realmConfig.getRealmId(), idUser, code, VaadinSession.getCurrent());
                new SnackBar(Prefs.translate(realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarMAJreussite", VaadinSession.getCurrent()), SnackBar.Type.SUCCESS).show();
                UI.getCurrent().navigate("/");
            }, popupContainer::close, popupContainer);

            popupContainer.add(disableForm);
            popupContainer.open();


        });
        selectPart.add(new ButtonRow(buttonRed, deleteRealmData, false));
    }

    /**
     * Issue, list and revoke API tokens for this account on this realm.
     * <p>
     * The role picker offers only the roles the account actually holds: a token can do less than
     * its owner, never more, and offering a role that would be silently dropped at verification
     * would be a lie the screen tells. None is ticked to begin with: a token carries the roles its
     * owner chose to give it, not all of them by default.
     * <p>
     * The lifetime picker preselects {@link Tokens#DEFAULT_LIFETIME_DAYS} — a token with no term is
     * available, but it has to be chosen rather than obtained by not thinking about it.
     */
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

            Popup popupContainer = new Popup(null, true, IdUtil.generate(Length.idShort));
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
        // Offered while at least one token still works. It was guarded by tokens.isEmpty() — right after
        // the return above for exactly that case — and never showed.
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

    /**
     * One line describing a token: its label, its state, and what it may do. The publicId is shown
     * because it is the only handle that appears in the logs — it identifies a token without being
     * able to authenticate anything.
     */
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

    /**
     * Asks for one rescue key, then runs the action with it.
     * <p>
     * The key is checked here without being spent ({@link EnterRescueKeyForOperation}) and handed on
     * raw: the API call that follows is what spends it, so the guard lives on the server and not in
     * this screen. A screen that only asked, and then called an API that asks nothing, would be a
     * lock drawn on the door.
     */
    private void askKeyThen(java.util.function.Consumer<String> action) {
        Popup popup = new Popup(null, false, IdUtil.generate(Length.idShort));
        EnterRescueKeyForOperation form = new EnterRescueKeyForOperation(this.realmConfig.getRealmId(), this.idUser,
                code -> {
                    popup.close();
                    action.accept(code);
                },
                popup::close, popup);
        popup.add(form);
        popup.open();
    }

    /** What every key-guarded action says when the key is refused by the server. */
    private void keyRefused() {
        new SnackBar(translate("T10RestoryKeyNoValid"), SnackBar.Type.ERROR).show();
    }

    /**
     * Asks the account to prove itself again — its password, and its one-time code when it has a
     * second factor — then hands the fresh set of rescue keys to {@code onGenerated}.
     * <p>
     * Regenerating is what makes running out of keys harmless, so it stays one click away; but a set
     * of keys minted and read on screen is everything those keys guard. Somebody sitting at a session
     * left open must not walk off with them (see RescueKeys#regenerateRescueKeys with a session).
     */
    private void askOwnCredentials(java.util.function.Consumer<List<String>> onGenerated, boolean removeOldKeys) {
        Popup popup = new Popup(null, false, IdUtil.generate(Length.idShort));
        FormComposant form = new FormComposant();
        form.add(rule.createRuleLabelLeft(translate("T10RescueKeyProofAsked")));

        PasswordField password = new PasswordField();
        password.setWidthFull();
        TextField otpCode = new TextField();
        otpCode.setWidthFull();
        boolean withOtp = Otp.isUseOtp(this.realmConfig.getRealmId(), this.idUser);

        Button confirm = new Button(translate("T10KeyButtonUpdate"));
        confirm.addClickListener(event -> {
            List<String> keys;
            try {
                keys = RescueKeys.regenerateRescueKeys(this.realmConfig.getRealmId(), password.getValue(),
                        withOtp ? otpCode.getValue() : null, removeOldKeys, VaadinSession.getCurrent());
            } catch (TooManyAttemptsException waiting) {
                // Said apart from a wrong password on purpose: one typo arms the progressive delay,
                // so the next attempt is refused however right it is. Called "refused", it reads as
                // "you no longer know your own password", and the answer to that is to type it
                // again — which is what would actually lock the account.
                password.clear();
                otpCode.clear();
                new SnackBar(translate("T10SnackbarTooManyAttempts")
                        + " (" + waiting.getRetryAfterSeconds() + "s)", SnackBar.Type.ERROR).show();
                return;
            } catch (IdentityProofRefusedException refused) {
                password.clear();
                otpCode.clear();
                new SnackBar(translate("T10RescueKeyProofRefused"), SnackBar.Type.ERROR).show();
                return;
            } catch (IllegalArgumentException refused) {
                new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
                return;
            }
            popup.close();
            onGenerated.accept(keys);
        });

        form.add(new PasswordFieldRow(translate("T10Password"), password, true));
        if (withOtp) {
            form.add(new TextFieldRow(translate("T10accountOtpTitle"), otpCode, true));
        }
        form.add(new ButtonRow(buttonGreen, confirm, false));
        popup.add(form);
        popup.open();
    }

    /**
     * Adds a new passkey (browser-side WebAuthn ceremony, see WebAuthnBridge) and lists
     * passkeys already registered for this account on this realm, with deletion support.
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

                Button deleteButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10PasskeyDeleteButton", VaadinSession.getCurrent()));
                deleteButton.addClickListener(e -> askKeyThen(key -> {
                    try {
                        Passkeys.deletePasskey(realmId, credential.credentialIdBase64(), key,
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

    /**
     * The lifetimes the creation form offers. Not a constraint — {@link Tokens#issue} accepts any
     * term — just the set of answers worth presenting, with the safe one preselected.
     */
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
