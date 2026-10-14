package com.projectt48.T10.interfaces;

import com.projectt48.T10.enums.HandOffStep;

import java.util.Map;

/**
 * Whether a realm is reached by clients without a browser (T10-rest), and where their browser steps
 * are done — declared on the realm's own class, with everything else it declares.
 */
public interface RestSupport {

    /**
     * Whether this realm opens to REST clients. Brought once, at its first registration: from then on
     * the value stored by T10 prevails, and only T10's screen changes it. Never for a technical realm.
     */
    default boolean restCapable() {
        return false;
    }

    /**
     * For each step a REST client must hand over to a browser, the page that takes it — a path of
     * this application ({@code "/t10-code"}) or a full address. Read from the code at every start: it
     * is where the page is, not a setting. A step missing here is refused to this realm's REST
     * clients, and said at startup.
     */
    default Map<HandOffStep, String> handOffPages() {
        return Map.of();
    }
}
