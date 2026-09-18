package com.projectt48.T10.captcha;

import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.records.AppConfig;
import com.vaadin.flow.component.ClientCallable;
import com.vaadin.flow.component.html.Div;

/**
 * Renders the client-side widget for this realm's configured CaptchaProvider (see
 * AppConfig#withCaptcha) — NONE renders nothing and getToken() then returns null; callers
 * should treat that as "no token to check" and rely on CaptchaVerifier.forConfig(config)
 * resolving to DisabledCaptchaVerifier (always passes) rather than branching on the provider
 * themselves.
 * <p>
 * NEEDS MANUAL BROWSER VERIFICATION: unlike the server-side verify()/generateChallenge() logic,
 * this class's JS interop (script loading, widget rendering, the client-to-server token
 * callback) was written from each provider's documented integration guide, not tested end-to-end
 * in a real page — check both providers actually render and that getToken() populates after a
 * real solve before relying on this in production.
 */
public class CaptchaWidget extends Div {

    /**
     * Altcha's widget, version 3, at a pinned version. The unversioned address T10 loaded before
     * followed every release: version 3 moved the file (to dist/main) and changed the protocol, and
     * that address then served a 404 — the widget stopped loading, with nothing in the server's logs.
     * <p>
     * Changing the version means changing the integrity hash with it, and checking AltchaVerifier
     * against the new library.
     */
    static final String ALTCHA_SCRIPT_URL = "https://cdn.jsdelivr.net/npm/altcha@3.2.2/dist/main/altcha.min.js";

    /** Subresource Integrity of {@link #ALTCHA_SCRIPT_URL}: the browser refuses any other content under that address. */
    static final String ALTCHA_SCRIPT_INTEGRITY = "sha384-jLDlAN4sNEyVuoXL4XWR9bYCXmPdWJF8pbfHbHBAqpWh3En8WFppYuHzwVVFMQO3";

    private volatile String token;

    public CaptchaWidget(AppConfig config) {
        addClassName("captcha-widget");
        CaptchaProvider provider = config.getCaptchaProvider();
        if (provider == null) {
            provider = CaptchaProvider.NONE;
        }
        switch (provider) {
            case TURNSTILE -> renderTurnstile(config.getCaptchaSiteKey());
            case ALTCHA -> renderAltcha(config.getRealmId());
            case NONE -> {
                // Nothing to render — realm has no captcha configured.
            }
        }
    }

    /**
     * The solved challenge token, or null if the visitor hasn't completed the widget yet (or
     * the realm has no captcha, i.e. nothing was ever rendered). Pass straight to
     * CaptchaVerifier#verify — never inspect/parse it here, its format is provider-specific and
     * opaque to callers by design.
     */
    public String getToken() {
        return token;
    }

    @ClientCallable
    private void onTokenReceived(String receivedToken) {
        this.token = receivedToken;
    }
    private void renderTurnstile(String siteKey) {
        getElement().executeJs("""
            const container = this;
            const sitekey = $0;

            function render() {
                // 1. Nettoyage du conteneur pour éviter l'erreur "Widget already rendered"
                container.innerHTML = ''; 
                
                window.turnstile.render(container, {
                    sitekey: sitekey,
                    callback: (token) => { container.$server.onTokenReceived(token); },
                    'expired-callback': () => { container.$server.onTokenReceived(null); },
                    'error-callback': () => { container.$server.onTokenReceived(null); }
                });
            }

            if (window.turnstile) {
                render();
            } else {
                if (!window.__t10TurnstileScriptLoading) {
                    window.__t10TurnstileScriptLoading = true;
                    const script = document.createElement('script');
                    script.src = 'https://challenges.cloudflare.com/turnstile/v0/api.js';
                    script.async = true;
                    document.head.appendChild(script);
                }
                
                // 2. Ajout d'un timeout pour éviter la boucle infinie
                let attempts = 0;
                const waitForTurnstile = setInterval(() => {
                    attempts++;
                    if (window.turnstile) {
                        clearInterval(waitForTurnstile);
                        render();
                    } else if (attempts > 50) { // Arrêt après 5 secondes (50 * 100ms)
                        clearInterval(waitForTurnstile);
                        container.$server.onTokenReceived(null);
                        console.error('Échec du chargement du script Cloudflare Turnstile.');
                    }
                }, 100);
            }
            """, siteKey);
    }

    private void renderAltcha(String realmId) {
        getElement().executeJs("""
            const container = this;
            const challengeUrl = 'altcha-challenge?realmId=' + encodeURIComponent($0);

            function render() {
                // 3. Nettoyage pour éviter d'empiler plusieurs <altcha-widget>
                container.innerHTML = '';
                
                const widget = document.createElement('altcha-widget');
                // Version 3 : l'attribut « challenge » remplace « challengeurl ».
                widget.setAttribute('challenge', challengeUrl);
                widget.addEventListener('statechange', (ev) => {
                    if (ev.detail.state === 'verified') {
                        container.$server.onTokenReceived(ev.detail.payload);
                    } else {
                        container.$server.onTokenReceived(null);
                    }
                });
                container.appendChild(widget);
            }

            if (customElements.get('altcha-widget')) {
                render();
            } else {
                if (!window.__t10AltchaScriptLoading) {
                    window.__t10AltchaScriptLoading = true;
                    const script = document.createElement('script');
                    script.type = 'module';
                    script.src = $1;
                    // Empreinte : le navigateur refuse tout autre contenu servi à cette adresse.
                    script.integrity = $2;
                    script.crossOrigin = 'anonymous';
                    script.addEventListener('error', () => {
                        window.__t10AltchaScriptLoading = false;
                        container.$server.onTokenReceived(null);
                        console.error('Échec du chargement du widget Altcha.');
                    });
                    document.head.appendChild(script);
                }
                customElements.whenDefined('altcha-widget').then(render);
            }
            """, realmId, ALTCHA_SCRIPT_URL, ALTCHA_SCRIPT_INTEGRITY);
    }
}
