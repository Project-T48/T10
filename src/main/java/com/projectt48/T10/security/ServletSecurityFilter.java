package com.projectt48.T10.security;

import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.api.Tokens;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.enums.ServletDenial;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Set;

/**
 * The servlet-side counterpart to {@link AccountSecurityFilter}: same {@code @AccountRealm}
 * contract, enforced on servlets instead of Vaadin views.
 * <p>
 * A refusal answers JSON with the appropriate status and never reaches the servlet — the endpoint
 * stays invisible to an unauthenticated caller, which is the point. Bodies say what is wrong and
 * nothing more: no realm name, no username, no hint whether the account exists.
 * <p>
 * The order is deliberate. An already-authenticated session passes first, so a browser that logged
 * in through the Vaadin view reaches a protected servlet without re-sending a password. Only when
 * there is no such session does T10 read {@code Authorization: Basic} and go through
 * {@link Auth#login} — the same code path, rate limiter, brute-force guard, kill switch and block
 * checks as the login form, never a parallel implementation.
 * <p>
 * A caller who passed the password but not the second factor is refused by default, exactly as
 * AccountSecurityFilter refuses an AWAITING_2FA session. An endpoint that genuinely accepts a
 * password alone declares it with {@code @AccountRealm(allowPendingTwoFactor = true)} — the
 * decision sits with whoever knows what the endpoint does, and the weakening is written down at
 * the endpoint rather than assumed globally.
 */
public class ServletSecurityFilter implements Filter {

    private static final String BASIC_PREFIX = "Basic ";
    private static final String BEARER_PREFIX = "Bearer ";

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        if (!(request instanceof HttpServletRequest req) || !(response instanceof HttpServletResponse resp)) {
            chain.doFilter(request, response);
            return;
        }

        Class<?> servletClass = ServletTarget.resolve(req);

        // Unresolvable target, or an exempt one (Vaadin's servlet, whose traffic AccountSecurityFilter
        // already covers): nothing for this filter to decide. The startup scan is what guarantees a
        // resolvable application servlet carries the annotation, so reaching this with none is not a
        // silent hole — it means the servlet was added after the scan, and it is let through exactly
        // as it would have been before this filter existed.
        if (servletClass == null || UnguardedServlets.isExcluded(servletClass)) {
            chain.doFilter(request, response);
            return;
        }

        AccountRealm annotation = servletClass.getAnnotation(AccountRealm.class);
        if (annotation == null || annotation.access() == RouteAccess.PUBLIC) {
            chain.doFilter(request, response);
            return;
        }

        if (!AppContext.isInitialized()) {
            // T10 is not up yet: no realm to check against, so nothing can be authorised. Views get
            // a "starting" page; an API caller gets a status it can retry on. No realm is known
            // here, so the body can only be T10's own.
            deny(resp, ServletDenial.STARTING, null);
            return;
        }

        if (KillSwitch.isEngaged()) {
            deny(resp, ServletDenial.UNAVAILABLE, null);
            return;
        }

        AppConfig config = resolveRealm(annotation);
        if (config == null) {
            LogAPI.error("ServletSecurityFilter", "[T10] Realm introuvable pour le servlet ["
                    + servletClass.getName() + "] — accès refusé.");
            deny(resp, ServletDenial.MISCONFIGURED, null);
            return;
        }
        String realmId = config.getRealmId();

        Caller caller = authenticate(req, config, realmId, annotation.allowPendingTwoFactor());
        if (caller == null) {
            // Bearer first, Basic second: a client that holds a token should be told to use it
            // rather than pushed toward sending a password. The realm parameter is the literal
            // string "T10", never realmId — that would leak the host's realm naming to anonymous
            // callers. Without this header a 401 is a dead end for a plain HTTP client.
            resp.setHeader("WWW-Authenticate", "Bearer realm=\"T10\", Basic realm=\"T10\", charset=\"UTF-8\"");
            deny(resp, ServletDenial.UNAUTHORIZED, config);
            return;
        }

        if (annotation.requiredRoleForNoPublicAccess() != Role.GUEST && !caller.holds(realmId, annotation.requiredRoleForNoPublicAccess())) {
            LogAPI.warn("ServletSecurityFilter", "Accès refusé à [" + servletClass.getName() + "] pour l'idUser ["
                    + caller.idUser() + "] : rôle [" + annotation.requiredRoleForNoPublicAccess() + "] requis sur le realm ["
                    + realmId + "]" + (caller.isToken() ? " (jeton d'API à portée réduite)." : "."));
            deny(resp, ServletDenial.FORBIDDEN, config);
            return;
        }

        chain.doFilter(request, response);
    }

    /**
     * Who is making this request, and what they may use.
     * <p>
     * {@code tokenRoles} is null for a session or Basic login, meaning "whatever the account
     * holds". For an API token it is the token's own reduced set, and that is what must be checked
     * — reading the account's roles instead would silently hand a restricted token everything its
     * owner can do, defeating the point of restricting it.
     */
    private record Caller(String idUser, Set<Role> tokenRoles) {

        boolean isToken() {
            return tokenRoles != null;
        }

        boolean holds(String realmId, Role required) {
            return isToken() ? tokenRoles.contains(required) : Roles.hasRole(realmId, idUser, required);
        }
    }

    /**
     * Who is calling, or null if nobody could be authenticated.
     * <p>
     * Three ways in, tried in this order: an existing session (a browser already logged in through
     * the view), a Bearer API token, then HTTP Basic through the ordinary login path.
     * <p>
     * <b>A token is not subject to allowPending.</b> That flag exists because a password alone is
     * one factor; a token is a possession factor in itself, deliberately issued for this purpose
     * and revocable on its own. There is no half-authenticated state to allow or refuse.
     *
     * @param allowPending whether a caller still owing a second factor counts — see
     *                     {@code AccountRealm#allowPendingTwoFactor}, false unless this endpoint
     *                     opted in. Applies to the session and Basic paths only.
     */
    private Caller authenticate(HttpServletRequest req, AppConfig config, String realmId, boolean allowPending) {
        HttpSession session = req.getSession(false);

        if (session != null) {
            SecurityContext secContext = SecurityContext.getHttp(session, config, realmId);
            SecurityContext.AuthStatus status = secContext.getStatus();
            if (status == SecurityContext.AuthStatus.AUTHENTICATED
                    || (allowPending && status == SecurityContext.AuthStatus.AWAITING_2FA)) {
                return new Caller(secContext.getUserId(), null);
            }
        }

        String bearer = bearerToken(req);
        if (bearer != null) {
            // Scoped to the realm the endpoint belongs to: a token issued on realm A must not open
            // an endpoint of realm B, however valid it is in its own realm.
            return Tokens.verify(bearer)
                    .filter(info -> realmId.equals(info.realmId()))
                    .map(info -> new Caller(info.idUser(), info.roles()))
                    .orElse(null);
        }

        String[] credentials = basicCredentials(req);
        if (credentials == null) {
            return null;
        }

        // getSession(true): login() needs somewhere to record the authenticated context, and a
        // machine client that ignores the returned cookie simply re-authenticates next call.
        //
        // Worth knowing when allowPending is true: for a 2FA account this call LEAVES the session
        // in AWAITING_2FA, and the session branch above then accepts it on every later request. One
        // Basic call therefore mints a cookie that keeps working — the weakening is not confined to
        // the request that opted in.
        AuthResult result = Auth.login(realmId, credentials[0], credentials[1],
                req.getRemoteAddr(), null, req.getSession(true));

        return switch (result) {
            case AuthResult.Success success -> {
                renewSessionId(req);
                yield new Caller(success.idUser(), null);
            }
            case AuthResult.AwaitingOtp awaiting -> {
                if (!allowPending) {
                    yield null;
                }
                renewSessionId(req);
                yield new Caller(awaiting.idUser(), null);
            }
            default -> null;
        };
    }


    /**
     * Renews the session id now that this session has become authenticated — session-fixation
     * protection, the servlet counterpart of the {@code VaadinService.reinitializeSession} the view
     * flows perform after a successful login.
     * <p>
     * It was missing on this path: a session id that existed BEFORE authentication stayed valid
     * after it, so anyone who had managed to fix that id held an authenticated session. Attributes
     * survive the change — only the identifier moves — so the context login() just wrote is kept.
     */
    private void renewSessionId(HttpServletRequest req) {
        try {
            req.changeSessionId();
        } catch (IllegalStateException e) {
            // No session to renew. Not fatal on its own, but it means the protection did not apply,
            // and silence would be the wrong answer for that.
            LogAPI.warn("ServletSecurityFilter",
                    "[T10] Identifiant de session non renouvelé après authentification Basic : " + e.getMessage());
        }
    }


    /**
     * The token from an {@code Authorization: Bearer …} header, or null if absent or not shaped
     * like one. Not validated here — that is {@link Tokens#verify}'s job.
     */
    private String bearerToken(HttpServletRequest req) {
        String header = req.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        String value = header.substring(BEARER_PREFIX.length()).trim();
        return value.isEmpty() ? null : value;
    }

    /**
     * {email, password} from the Authorization header, or null if absent or malformed.
     */
    private String[] basicCredentials(HttpServletRequest req) {
        String header = req.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, BASIC_PREFIX, 0, BASIC_PREFIX.length())) {
            return null;
        }
        try {
            String decoded = new String(Base64.getDecoder().decode(header.substring(BASIC_PREFIX.length()).trim()),
                    StandardCharsets.UTF_8);
            // Split on the FIRST colon only: a colon is legal inside a password, illegal in the
            // user id — splitting on all of them would corrupt such a password into a failed login.
            int separator = decoded.indexOf(':');
            if (separator < 0) {
                return null;
            }
            return new String[]{decoded.substring(0, separator), decoded.substring(separator + 1)};
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private AppConfig resolveRealm(AccountRealm annotation) {
        try {
            Class<? extends FullRealmDefinition> realmClass =
                    AppContext.get().resolveAnnotationDefaultRealmClass(annotation.valueRealm());
            return AppContext.get().getConfigByRealmClass(realmClass);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Writes the refusal: the status always comes from the enum, the body from the realm when it
     * supplies one.
     *
     * @param config the realm whose errorBody() applies, or null when none is known yet (T10 not
     *               initialised, or the realm itself unresolvable — the two cases where asking a
     *               realm is impossible by definition)
     */
    private void deny(HttpServletResponse resp, ServletDenial denial, AppConfig config) throws IOException {
        resp.setStatus(denial.getStatus());
        resp.setContentType("application/json");
        resp.setCharacterEncoding("UTF-8");
        resp.getWriter().write(errorBody(denial, config));
    }

    private String errorBody(ServletDenial denial, AppConfig config) {
        if (config == null || config.getRealmClass() == null) {
            return denial.defaultBody();
        }
        try {
            FullRealmDefinition definition = Definitions.of(config.getRealmClass());
            String custom = definition.errorBody(denial);
            return (custom != null && !custom.isBlank()) ? custom : denial.defaultBody();
        } catch (RuntimeException e) {
            // An error response must not be able to fail: this path is already handling a refusal,
            // and letting a host method throw here would turn a clean 401 into a 500 stack trace.
            LogAPI.warn("ServletSecurityFilter", "[T10] errorBody(" + denial + ") a échoué pour le realm ["
                    + config.getRealmId() + "] : " + e.getMessage() + " — corps par défaut utilisé.");
            return denial.defaultBody();
        }
    }
}
