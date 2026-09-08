package com.projectt48.T10.interfaces;

import com.vaadin.flow.component.Component;

/**
 * Optional host header and footer wrapped around T10's own views (login, home, account summary, captcha
 * challenge): a header rendered above the content and a footer below it, so T10's pages sit
 * inside the host application's own navigation and branding instead of looking like a separate
 * site the visitor was thrown into.
 * <p>
 * Both default to {@code null} — a realm that ignores this interface renders exactly as before.
 * <p>
 * <b>Return a NEW component on every call.</b> The realm definition is a singleton, cached once
 * per class by {@link com.projectt48.T10.functions.Definitions} and shared by every session and
 * every browser tab. A Vaadin component belongs to exactly one UI, so handing back a stored
 * instance would attach the same component to several UIs at once — it would appear to "jump"
 * between tabs, or vanish from one when another loads. These are named {@code create…} rather
 * than {@code get…} for that reason.
 * <p>
 * Neither method is trusted to succeed: T10 catches whatever they throw and renders the view
 * without them (see ViewHeaderFooter). A broken header must not be able to take down the login
 * page, which is the one page that must always render — it is the way back in.
 */
public interface ViewHeaderFooterSupport {

    /**
     * Component rendered above T10's content, or null for none. A new instance per call.
     */
    default Component createHeader() {
        return null;
    }

    /**
     * Component rendered below T10's content, or null for none. A new instance per call.
     */
    default Component createFooter() {
        return null;
    }
}
