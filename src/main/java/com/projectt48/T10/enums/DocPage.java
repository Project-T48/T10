package com.projectt48.T10.enums;

/**
 * The documentation pages served by the admin panel's Documentation screen, in reading order.
 * <p>
 * The files live in {@code docs/} at the root of the repository — their conventional home, where
 * they stay readable as plain Markdown — and are copied into the jar under {@code docs/} by a
 * dedicated resource entry in pom.xml. One copy, two audiences: whoever browses the source, and
 * whoever opens the panel.
 * <p>
 * The order is declared here rather than derived from filenames so that renaming a file never
 * silently reorders the documentation, and so the reading order can differ from the alphabet.
 * <p>
 * labelKey is a translation key (see Prefs#translate), same convention as
 * {@link BlockDuration} and {@link SessionTimeout}.
 */
public enum DocPage {
    MENU("00-MENU.md", "T10AdminDocumentationPageMenu"),
    INTEGRATION("01-INTEGRATION.md", "T10AdminDocumentationPageIntegration"),
    CONFIGURATION("02-CONFIGURATION.md", "T10AdminDocumentationPageConfiguration"),
    SECURITE("03-SECURITE.md", "T10AdminDocumentationPageSecurity"),
    EXPLOITATION("04-EXPLOITATION.md", "T10AdminDocumentationPageOperations"),
    PANEL_ADMIN("05-PANEL-ADMIN.md", "T10AdminDocumentationPageAdminPanel"),
    LANGUE_THEME("06-LANGUE-ET-THEME.md", "T10AdminDocumentationPageLocaleTheme"),
    ARCHITECTURE("ARCHITECTURE.md", "T10AdminDocumentationPageArchitecture");

    private final String fileName;
    private final String labelKey;

    DocPage(String fileName, String labelKey) {
        this.fileName = fileName;
        this.labelKey = labelKey;
    }

    /** Classpath location of this page, as packaged by the build. */
    public String getResourcePath() {
        return "docs/" + fileName;
    }

    public String getFileName() {
        return fileName;
    }

    public String getLabelKey() {
        return labelKey;
    }
}
