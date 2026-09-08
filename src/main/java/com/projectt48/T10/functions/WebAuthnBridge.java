package com.projectt48.T10.functions;

import com.vaadin.flow.component.page.Page;
import com.vaadin.flow.function.SerializableConsumer;

import java.io.Serializable;
import java.util.function.Consumer;

/**
 * JS ↔ server bridge for WebAuthn ceremonies (navigator.credentials.create()/get()). Written as
 * self-contained vanilla JavaScript (no separate frontend module, no bundler dependency) rather
 * than relying on PublicKeyCredential.parseCreationOptionsFromJSON()/credential.toJSON() (too
 * recent a browser API, unsupported e.g. on Safari &lt; 18.4): base64url ↔ ArrayBuffer conversion
 * is done by hand here, compatible with any browser supporting WebAuthn level 1/2.
 * <p>
 * Each script ALWAYS returns a JSON string — either the WebAuthn response expected by
 * WebAuthnService#finishRegistration/finishAuthentication (same field names as
 * PublicKeyCredential.toJSON(), required by webauthn4j#parseRegistrationResponseJSON/
 * parseAuthenticationResponseJSON), or {"error": "..."} on browser-side failure (user
 * cancellation, timeout, no authenticator...) — never an unhandled JS exception surfacing
 * server-side.
 */
public final class WebAuthnBridge {

    private WebAuthnBridge() {
        // utility class
    }

    private static final String B64_HELPERS = """
            function b64urlToBytes(b64url) {
                var pad = '='.repeat((4 - b64url.length % 4) % 4);
                var b64 = (b64url + pad).replace(/-/g, '+').replace(/_/g, '/');
                var raw = atob(b64);
                var bytes = new Uint8Array(raw.length);
                for (var i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i);
                return bytes;
            }
            function bytesToB64url(buffer) {
                var bytes = new Uint8Array(buffer);
                var str = '';
                for (var i = 0; i < bytes.length; i++) str += String.fromCharCode(bytes[i]);
                return btoa(str).replace(/\\+/g, '-').replace(/\\//g, '_').replace(/=+$/, '');
            }
            """;

    private static final String CREATE_SCRIPT = B64_HELPERS + """
            return (async () => {
                if (!window.PublicKeyCredential) {
                    return JSON.stringify({error: 'WebAuthn non supporté par ce navigateur'});
                }
                var options = JSON.parse($0);
                options.challenge = b64urlToBytes(options.challenge);
                options.user.id = b64urlToBytes(options.user.id);
                if (options.excludeCredentials) {
                    options.excludeCredentials = options.excludeCredentials.map(function(c) {
                        return Object.assign({}, c, {id: b64urlToBytes(c.id)});
                    });
                }
                try {
                    var credential = await navigator.credentials.create({publicKey: options});
                    var result = {
                        id: credential.id,
                        rawId: bytesToB64url(credential.rawId),
                        type: credential.type,
                        response: {
                            clientDataJSON: bytesToB64url(credential.response.clientDataJSON),
                            attestationObject: bytesToB64url(credential.response.attestationObject)
                        },
                        clientExtensionResults: (credential.getClientExtensionResults ? credential.getClientExtensionResults() : {})
                    };
                    return JSON.stringify(result);
                } catch (err) {
                    return JSON.stringify({error: (err && err.message) ? err.message : String(err)});
                }
            })();
            """;

    private static final String GET_SCRIPT = B64_HELPERS + """
            return (async () => {
                if (!window.PublicKeyCredential) {
                    return JSON.stringify({error: 'WebAuthn non supporté par ce navigateur'});
                }
                var options = JSON.parse($0);
                options.challenge = b64urlToBytes(options.challenge);
                if (options.allowCredentials) {
                    options.allowCredentials = options.allowCredentials.map(function(c) {
                        return Object.assign({}, c, {id: b64urlToBytes(c.id)});
                    });
                }
                try {
                    var credential = await navigator.credentials.get({publicKey: options});
                    var result = {
                        id: credential.id,
                        rawId: bytesToB64url(credential.rawId),
                        type: credential.type,
                        response: {
                            clientDataJSON: bytesToB64url(credential.response.clientDataJSON),
                            authenticatorData: bytesToB64url(credential.response.authenticatorData),
                            signature: bytesToB64url(credential.response.signature),
                            userHandle: credential.response.userHandle ? bytesToB64url(credential.response.userHandle) : null
                        },
                        clientExtensionResults: (credential.getClientExtensionResults ? credential.getClientExtensionResults() : {})
                    };
                    return JSON.stringify(result);
                } catch (err) {
                    return JSON.stringify({error: (err && err.message) ? err.message : String(err)});
                }
            })();
            """;

    /**
     * Runs navigator.credentials.create() with the given JSON options (see
     * WebAuthnService#startRegistration) and passes the result (WebAuthn JSON response, or
     * {"error": "..."}) to onResult. Non-blocking: callback runs when the JS promise resolves,
     * on the usual Vaadin processing thread (see Page#executeJs).
     */
    public static void create(Page page, String optionsJSON, Consumer<String> onResult) {
        page.executeJs(CREATE_SCRIPT, optionsJSON).then(String.class, castConsumer(onResult));
    }

    /**
     * Runs navigator.credentials.get() with the given JSON options (see
     * WebAuthnService#startAuthentication).
     */
    public static void get(Page page, String optionsJSON, Consumer<String> onResult) {
        page.executeJs(GET_SCRIPT, optionsJSON).then(String.class, castConsumer(onResult));
    }

    private static com.vaadin.flow.function.SerializableConsumer<String> castConsumer(Consumer<String> onResult) {
        return (Serializable & com.vaadin.flow.function.SerializableConsumer<String>) onResult::accept;
    }
}
