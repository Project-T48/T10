package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.DocPage;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.T10Version;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.form.row.SelectRow;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.markdown.Markdown;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.server.VaadinSession;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** T10's own documentation, readable from the admin panel. */
public class Documentation extends Composite<VerticalLayout> {

    private final String realmId;
    private final VaadinSession session;

    public Documentation(AppConfig realmConfig) {
        this.realmId = realmConfig.getRealmId();
        this.session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        Rules rules = new Rules();
        FormComponent formContainer = new FormComponent(LabelPosition.ASIDE);

        formContainer.add(rules.createTitle(translate("T10AdminDocumentationTitle") + " — " + T10Version.version()));

        Markdown content = new Markdown();
        content.setWidthFull();

        Select<DocPage> pageSelect = new Select<>();
        pageSelect.setItems(DocPage.values());
        pageSelect.setItemLabelGenerator(page -> translate(page.getLabelKey()));
        pageSelect.setEmptySelectionAllowed(false);
        pageSelect.addValueChangeListener(event -> content.setContent(read(event.getValue())));
        formContainer.add(new SelectRow<>(translate("T10AdminDocumentationPageLabel"), pageSelect));

        formContainer.add(rules.createRuleGuideLine());

        // Sets the initial content through the listener above, so first render and later changes go
        // through exactly one code path.
        pageSelect.setValue(DocPage.MENU);

        formContainer.add(content);
        rules.createRuleCenter(formContainer);
        getContent().add(rules);
    }

    /** Reads one page from the classpath. */
    private String read(DocPage page) {
        if (page == null) {
            return "";
        }
        try (InputStream in = Documentation.class.getClassLoader().getResourceAsStream(page.getResourcePath())) {
            if (in == null) {
                LogAPI.warn("Documentation", "[T10] Page de documentation absente du jar : " + page.getResourcePath());
                return "> " + translate("T10AdminDocumentationUnavailable") + " (`" + page.getResourcePath() + "`)";
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LogAPI.warn("Documentation", "[T10] Lecture impossible de " + page.getResourcePath() + " : " + e.getMessage());
            return "> " + translate("T10AdminDocumentationUnavailable") + " (" + e.getMessage() + ")";
        }
    }

    private String translate(String key) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, session);
    }
}
