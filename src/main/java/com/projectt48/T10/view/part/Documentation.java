package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.DocPage;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.T10Version;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.SelectRow;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.markdown.Markdown;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.server.VaadinSession;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * T10's own documentation, readable from the admin panel.
 * <p>
 * The point is that the answer is available where the question is asked: an administrator who is
 * about to change a setting, restore a database or work out why an installation refuses every
 * login should not have to go find the repository first. The pages are the very same Markdown
 * files that live in {@code docs/} — packaged into the jar by the build (see {@link DocPage}), so
 * the documentation shipped is always the documentation of the build that is running, never a
 * copy that drifted.
 * <p>
 * Read-only by construction: nothing here writes, and the files are classpath resources, so there
 * is no path an administrator could steer.
 */
public class Documentation extends Composite<VerticalLayout> {

    private final String realmId;
    private final VaadinSession session;

    public Documentation(AppConfig realmConfig) {
        this.realmId = realmConfig.getRealmId();
        this.session = VaadinSession.getCurrent();

        getContent().setPadding(false);
        getContent().setMargin(false);
        Rules rules = new Rules();
        FormComposant formContainer = new FormComposant();

        formContainer.add(rules.createTitle(translate("T10AdminDocumentationTitle") + " — " + T10Version.version()));

        Markdown content = new Markdown();
        content.setWidthFull();

        Select<DocPage> pageSelect = new Select<>();
        pageSelect.setItems(DocPage.values());
        pageSelect.setItemLabelGenerator(page -> translate(page.getLabelKey()));
        pageSelect.setEmptySelectionAllowed(false);
        pageSelect.addValueChangeListener(event -> content.setContent(read(event.getValue())));
        formContainer.add(new SelectRow<>(translate("T10AdminDocumentationPageLabel"), pageSelect, true));

        formContainer.add(rules.createRuleGuideLine());

        // Sets the initial content through the listener above, so first render and later changes
        // go through exactly one code path.
        pageSelect.setValue(DocPage.MENU);

        formContainer.add(content);
        rules.createRuleCenter(formContainer);
        getContent().add(rules);
    }

    /**
     * Reads one page from the classpath. A missing resource yields a readable message rather than
     * an exception: documentation failing to load must never be what takes the admin panel down,
     * and the likeliest cause — a build that did not package docs/ — is worth stating plainly.
     */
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
