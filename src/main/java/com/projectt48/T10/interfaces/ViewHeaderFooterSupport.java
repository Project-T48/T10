package com.projectt48.T10.interfaces;

import com.vaadin.flow.component.Component;

/**
 * Optional host header and footer wrapped around T10's own views (login, home, account summary,
 * captcha challenge): a header rendered above the content and a footer below it, so T10's pages sit
 * inside the host application's own navigation and branding instead of looking like a separate site
 * the visitor was thrown into.
 */
public interface ViewHeaderFooterSupport {

    /** Component rendered above T10's content, or null for none. */
    default Component createHeader() {
        return null;
    }

    /** Component rendered below T10's content, or null for none. */
    default Component createFooter() {
        return null;
    }
}
