package com.projectt48.T10.security;

import com.projectt48.T10.testing.FakeHttp;
import com.vaadin.flow.server.VaadinService;
import com.vaadin.flow.server.VaadinServlet;
import com.vaadin.flow.server.Version;
import com.vaadin.flow.server.communication.StreamRequestHandler;
import com.vaadin.flow.shared.ApplicationConstants;
import com.vaadin.flow.shared.JsonConstants;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Set;

import static com.projectt48.T10.security.VaadinProtocol.RequestType.DYNAMIC_RESOURCE;
import static com.projectt48.T10.security.VaadinProtocol.RequestType.HEARTBEAT;
import static com.projectt48.T10.security.VaadinProtocol.RequestType.INIT;
import static com.projectt48.T10.security.VaadinProtocol.RequestType.OTHER;
import static com.projectt48.T10.security.VaadinProtocol.RequestType.PAGE;
import static com.projectt48.T10.security.VaadinProtocol.RequestType.PUSH;
import static com.projectt48.T10.security.VaadinProtocol.RequestType.UIDL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Vaadin protocol the HTTP filter relies on.
 * <p>
 * The first test pins it. If it fails, a Vaadin upgrade changed something the filter depends on:
 * re-check how the browser reacts to the refusals (see VaadinProtocol) before updating the values
 * and VERIFIED_VERSION — the server-side tests cannot see the browser.
 */
class VaadinProtocolTest {

    /** A host's own subclass, as QuarkusVaadinServlet is. */
    static class HostVaadinServlet extends VaadinServlet {
    }

    private static HttpServletRequest query(String query) {
        return new FakeHttp.Request().method("POST").query(query).build();
    }

    private static HttpServletRequest resource(String pathInfo) {
        return new FakeHttp.Request().pathInfo(pathInfo).build();
    }

    @Test
    @DisplayName("The Vaadin values T10 relies on are the ones it was checked against")
    void pinnedProtocol() {
        assertEquals(VaadinProtocol.VERIFIED_VERSION, Version.getFullVersion(),
                "Vaadin a changé de version : revérifier la réaction du navigateur aux refus (VaadinProtocol)"
                        + " avant de mettre à jour VERIFIED_VERSION.");
        assertEquals("v-r", ApplicationConstants.REQUEST_TYPE_PARAMETER);
        assertEquals("init", ApplicationConstants.REQUEST_TYPE_INIT);
        assertEquals("webcomponent-resync", ApplicationConstants.REQUEST_TYPE_WEBCOMPONENT_RESYNC);
        assertEquals("uidl", ApplicationConstants.REQUEST_TYPE_UIDL);
        assertEquals("heartbeat", ApplicationConstants.REQUEST_TYPE_HEARTBEAT);
        assertEquals("push", ApplicationConstants.REQUEST_TYPE_PUSH);
        assertEquals("v-uiId", ApplicationConstants.UI_ID_PARAMETER);
        assertEquals("VAADIN/dynamic/resource/", StreamRequestHandler.DYN_RES_PREFIX);
        assertEquals("{\"meta\":{\"sessionExpired\":true}}", VaadinService.createSessionExpiredJSON(false));
        assertEquals("application/json; charset=UTF-8", JsonConstants.JSON_CONTENT_TYPE);
    }

    @Test
    @DisplayName("A request's type is read where Vaadin reads it")
    void requestTypes() {
        assertEquals(PAGE, VaadinProtocol.typeOf(new FakeHttp.Request().uri("/admin").build()));
        assertEquals(INIT, VaadinProtocol.typeOf(query("v-r=init&location=admin")));
        assertEquals(INIT, VaadinProtocol.typeOf(query("v-r=webcomponent-resync")));
        assertEquals(UIDL, VaadinProtocol.typeOf(query("v-r=uidl&v-uiId=0")));
        assertEquals(HEARTBEAT, VaadinProtocol.typeOf(query("v-r=heartbeat&v-uiId=0")));
        assertEquals(PUSH, VaadinProtocol.typeOf(query("v-r=push&v-uiId=0")));
        assertEquals(OTHER, VaadinProtocol.typeOf(query("v-r=i18n")));
        assertEquals(DYNAMIC_RESOURCE, VaadinProtocol.typeOf(resource("/VAADIN/dynamic/resource/0/key/report.pdf")));
        assertEquals(PAGE, VaadinProtocol.typeOf(resource("/VAADIN/build/app.js")));
    }

    @Test
    @DisplayName("Every tab a request names is found, in its parameter and in a resource path")
    void tabIds() {
        assertEquals(Set.of(), VaadinProtocol.tabIds(query("v-r=init")));
        assertEquals(Set.of(3), VaadinProtocol.tabIds(query("v-r=uidl&v-uiId=3")));
        assertEquals(Set.of(2), VaadinProtocol.tabIds(resource("/VAADIN/dynamic/resource/2/key/report.pdf")));

        // Both named, both checked: passing T10 on one tab while Vaadin acts for the other would be
        // a way round the check.
        HttpServletRequest both = new FakeHttp.Request().query("v-uiId=1")
                .pathInfo("/VAADIN/dynamic/resource/2/key/report.pdf").build();
        assertEquals(Set.of(1, 2), VaadinProtocol.tabIds(both));
    }

    @Test
    @DisplayName("A malformed tab id stays a tab, one that nothing is declared for")
    void malformedTabIdIsKept() {
        Set<Integer> tabs = VaadinProtocol.tabIds(query("v-r=uidl&v-uiId=abc"));

        assertEquals(1, tabs.size());
        assertTrue(tabs.iterator().next() < 0);
    }

    @Test
    @DisplayName("Only messages and uploads count as the visitor's activity")
    void visitorActivity() {
        assertTrue(VaadinProtocol.isVisitorActivity(UIDL, "POST"));
        assertTrue(VaadinProtocol.isVisitorActivity(DYNAMIC_RESOURCE, "POST"));
        assertFalse(VaadinProtocol.isVisitorActivity(DYNAMIC_RESOURCE, "GET"));
        assertFalse(VaadinProtocol.isVisitorActivity(HEARTBEAT, "POST"));
        assertFalse(VaadinProtocol.isVisitorActivity(PUSH, "GET"));
        assertFalse(VaadinProtocol.isVisitorActivity(PAGE, "GET"));
        assertFalse(VaadinProtocol.isVisitorActivity(INIT, "GET"));
    }

    @Test
    @DisplayName("A refused message gets the answer the browser takes as a session ended")
    void refusedMessage() throws IOException {
        FakeHttp.Response response = new FakeHttp.Response();

        VaadinProtocol.refuseTab(response.build(), UIDL);

        assertEquals(200, response.status());
        assertEquals(JsonConstants.JSON_CONTENT_TYPE, response.contentType());
        assertEquals("no-cache", response.header("Cache-Control"));
        assertEquals(VaadinService.createSessionExpiredJSON(false), response.body());
    }

    @Test
    @DisplayName("A refused heartbeat, push connection or resource gets 403")
    void refusedOthers() throws IOException {
        for (VaadinProtocol.RequestType type : new VaadinProtocol.RequestType[]{HEARTBEAT, PUSH, DYNAMIC_RESOURCE}) {
            FakeHttp.Response response = new FakeHttp.Response();

            VaadinProtocol.refuseTab(response.build(), type);

            assertEquals(403, response.status(), type.name());
            assertEquals("", response.body(), type.name());
        }
    }

    @Test
    @DisplayName("Vaadin's servlet is recognised, subclasses included")
    void vaadinServletRecognised() {
        assertTrue(VaadinProtocol.isVaadinServlet(VaadinServlet.class));
        assertTrue(VaadinProtocol.isVaadinServlet(HostVaadinServlet.class));
        assertFalse(VaadinProtocol.isVaadinServlet(HttpServlet.class));
        assertFalse(VaadinProtocol.isVaadinServlet(null));
    }
}
