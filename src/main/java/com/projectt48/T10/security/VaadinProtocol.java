package com.projectt48.T10.security;

import com.vaadin.flow.server.VaadinRequest;
import com.vaadin.flow.server.VaadinService;
import com.vaadin.flow.server.VaadinServlet;
import com.vaadin.flow.server.communication.StreamRequestHandler;
import com.vaadin.flow.shared.ApplicationConstants;
import com.vaadin.flow.shared.JsonConstants;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;

/** Everything T10 knows about Vaadin's wire protocol, in one place. */
final class VaadinProtocol {

    /** The Vaadin version whose protocol and browser behaviour this class was checked against. */
    static final String VERIFIED_VERSION = "25.2.6";

    private static final String VAADIN_SERVLET = VaadinServlet.class.getName();

    /** A tab id that is not a number: no declaration can match it, so it is refused. */
    private static final int MALFORMED_TAB = -1;

    /** What a request to the Vaadin servlet is. */
    enum RequestType {
        /** No request type: a page load, or a file the Vaadin servlet serves. */
        PAGE,
        /**
         * Creates a tab, or re-synchronises an embedded web component: no existing tab to check.
         */
        INIT,
        /** A message from a tab: a click, an input, a navigation. */
        UIDL,
        /** A tab telling the server it is still open. */
        HEARTBEAT,
        /** Opens a tab's push connection. */
        PUSH,
        /**
         * A download or an upload a tab registered (StreamResource, DownloadHandler,
         * UploadHandler).
         */
        DYNAMIC_RESOURCE,
        /** A request type T10 has no use for, such as translation files. */
        OTHER
    }

    private VaadinProtocol() {
        // utility class
    }

    /** Whether this servlet class is Vaadin's servlet. */
    static boolean isVaadinServlet(@Nullable Class<?> servletClass) {
        for (Class<?> current = servletClass; current != null; current = current.getSuperclass()) {
            if (VAADIN_SERVLET.equals(current.getName())) {
                return true;
            }
        }
        return false;
    }

    /** What this request to the Vaadin servlet is. */
    static RequestType typeOf(HttpServletRequest request) {
        if (dynamicResourceTab(request.getPathInfo()) != null) {
            return RequestType.DYNAMIC_RESOURCE;
        }
        String type = request.getParameter(ApplicationConstants.REQUEST_TYPE_PARAMETER);
        if (type == null) {
            return RequestType.PAGE;
        }
        return switch (type) {
            case ApplicationConstants.REQUEST_TYPE_INIT,
                 ApplicationConstants.REQUEST_TYPE_WEBCOMPONENT_RESYNC -> RequestType.INIT;
            case ApplicationConstants.REQUEST_TYPE_UIDL -> RequestType.UIDL;
            case ApplicationConstants.REQUEST_TYPE_HEARTBEAT -> RequestType.HEARTBEAT;
            case ApplicationConstants.REQUEST_TYPE_PUSH -> RequestType.PUSH;
            default -> RequestType.OTHER;
        };
    }

    /**
     * Every tab this request names: in its {@code v-uiId} parameter, and in a dynamic resource's
     * path.
     */
    static Set<Integer> tabIds(HttpServletRequest request) {
        Set<Integer> tabs = new LinkedHashSet<>();
        String parameter = request.getParameter(ApplicationConstants.UI_ID_PARAMETER);
        if (parameter != null) {
            tabs.add(parseTab(parameter));
        }
        String fromPath = dynamicResourceTab(request.getPathInfo());
        if (fromPath != null) {
            tabs.add(parseTab(fromPath));
        }
        return tabs;
    }

    /** The tab a request names, read from Vaadin's own request object — for Vaadin-side hooks. */
    static @Nullable Integer tabId(VaadinRequest request) {
        String parameter = request.getParameter(ApplicationConstants.UI_ID_PARAMETER);
        return parameter == null ? null : parseTab(parameter);
    }

    /** Whether the request is the visitor doing something. */
    static boolean isVisitorActivity(RequestType type, @Nullable String method) {
        return type == RequestType.UIDL
                || (type == RequestType.DYNAMIC_RESOURCE && !"GET".equalsIgnoreCase(method)
                && !"HEAD".equalsIgnoreCase(method));
    }

    /**
     * Refuses a request made for a tab, in the form the browser takes as "this session ended": the
     * client stops the tab and reloads the page, where the navigation guard decides again.
     */
    static void refuseTab(HttpServletResponse response, RequestType type) throws IOException {
        if (type == RequestType.UIDL) {
            byte[] body = VaadinService.createSessionExpiredJSON(false).getBytes(StandardCharsets.UTF_8);
            response.setStatus(HttpServletResponse.SC_OK);
            response.setContentType(JsonConstants.JSON_CONTENT_TYPE);
            // As on Vaadin's own answers to messages (UidlRequestHandler#commitJsonResponse).
            response.setHeader("Cache-Control", "no-cache");
            response.setContentLength(body.length);
            response.getOutputStream().write(body);
            return;
        }
        // A heartbeat: the client ends the tab.
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
    }

    /**
     * The tab segment of a dynamic resource path —
     * {@code VAADIN/dynamic/resource/[tab]/[key]/[name]} after the servlet path
     * (StreamRequestHandler#parsePath) — or null for any other path.
     */
    static @Nullable String dynamicResourceTab(@Nullable String pathInfo) {
        if (pathInfo == null) {
            return null;
        }
        String path = pathInfo.startsWith("/") ? pathInfo.substring(1) : pathInfo;
        if (!path.startsWith(StreamRequestHandler.DYN_RES_PREFIX)) {
            return null;
        }
        String rest = path.substring(StreamRequestHandler.DYN_RES_PREFIX.length());
        int separator = rest.indexOf('/');
        return separator < 0 ? rest : rest.substring(0, separator);
    }

    /** Parsed as Vaadin parses it (Integer.parseInt, no trimming). */
    private static int parseTab(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException malformed) {
            return MALFORMED_TAB;
        }
    }
}
