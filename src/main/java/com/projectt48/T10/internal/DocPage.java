package com.projectt48.T10.internal;

/** The documentation pages served by the admin panel's Documentation screen, in reading order. */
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
