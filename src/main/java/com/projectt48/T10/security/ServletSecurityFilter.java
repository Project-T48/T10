package com.projectt48.T10.security;

import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.api.Tokens;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.context.UserSessionContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.enums.ServletDenial;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.interfaces.DatabaseAccessException;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.records.ApiTokenCheck;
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
 * T10's HTTP security boundary: every request passes here before any servlet runs, Vaadin's
 * included. Three things, in this order:
 * <ol>
 *   <li><b>Session rules</b>, on every request that carries a session: idle expiry per realm, admin
 *       blocks, the kill switch, the container's timeout (SessionRules).</li>
 *   <li><b>Vaadin tabs</b>: a request acting for a tab whose declared requirement no longer holds
 *       is refused before Vaadin runs anything (OpenTabs, VaadinProtocol).</li>
 *   <li><b>Protected servlets</b>: the servlet-side counterpart to {@link AccountSecurityFilter} —
 *       the same {@code @AccountRealm} contract, enforced on servlets instead of Vaadin views.</li>
 * </ol>
 * <p>
 * A refusal answers JSON with the appropriate status and never reaches the servlet — the endpoint
 * stays invisible to an unauthenticated caller, which is the point. Bodies say what is wrong and
 * nothing more: no realm name, no username, no hint whether the account exists.
 * <p>
 * <b>A database that fails ends the request with 500</b> (ServletDenial#SERVER_ERROR), whether the
 * failure comes from these checks or from the servlet behind them: T10 reads nothing it could not
 * read as "absent" (DatabaseAccessException).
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

    /** How deep a cause chain is searched for a DatabaseAccessException. */
    private static final int MAX_CAUSE_DEPTH = 16;

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        if (!(request instanceof HttpServletRequest req) || !(response instanceof HttpServletResponse resp)) {
            chain.doFilter(request, response);
            return;
        }

        // Held for the thread while the request runs: renewing the session id at login takes the
        // request, and login code only has the session (CurrentHttpRequest).
        HttpServletRequest previous = CurrentHttpRequest.set(req);
        // The realm the navigation guard records for the thread (UserSessionContext) is this request's
        // only: without clearing it, a pooled thread handed the previous request's realm — possibly
        // another visitor's — to the next one.
        UserSessionContext.clearCurrentRealm();
        try {
            filterHttp(req, resp, chain);
        } catch (IOException | ServletException | RuntimeException failure) {
            DatabaseAccessException outage = databaseFailure(failure);
            if (outage == null || resp.isCommitted()) {
                throw failure;
            }
            // Logged in full where it happened (JdbcSupport); here, which request it ended.
            LogAPI.warn("ServletSecurityFilter", "[T10] Base de données en échec pendant " + req.getMethod() + " "
                    + req.getRequestURI() + " : réponse 500. " + outage.getMessage());
            resp.reset();
            deny(resp, ServletDenial.SERVER_ERROR, null);
        } finally {
            UserSessionContext.clearCurrentRealm();
            CurrentHttpRequest.set(previous);
            if (previous == null) {
                // The outermost pass only: a forward or an include runs this filter again inside a
                // request whose response is not finished.
                CurrentHttpRequest.completeResponse(req, resp);
            }
        }
    }

    /** The DatabaseAccessException behind this failure, or null — a servlet may wrap it on its way out. */
    static DatabaseAccessException databaseFailure(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof DatabaseAccessException outage) {
                return outage;
            }
            current = current.getCause();
        }
        return null;
    }

    private void filterHttp(HttpServletRequest req, HttpServletResponse resp, FilterChain chain)
            throws IOException, ServletException {

        // Before anything reads the session, whatever the request is for.
        HttpSession session = req.getSession(false);
        long now = System.currentTimeMillis();
        SessionRules.enforce(session, now);

        Class<?> servletClass = ServletTarget.resolve(req);

        if (VaadinProtocol.isVaadinServlet(servletClass)) {
            filterVaadin(req, resp, chain, session, now);
            return;
        }

        // Unresolvable target, or one a realm exempted: nothing more for this filter to decide. The
        // startup scan is what guarantees a resolvable application servlet carries the annotation, so
        // reaching this with none is not a silent hole — it means the servlet was added after the
        // scan, and it is let through exactly as it would have been before this filter existed.
        if (servletClass == null || UnguardedServlets.isExcluded(servletClass)) {
            chain.doFilter(req, resp);
            return;
        }

        AccountRealm annotation = servletClass.getAnnotation(AccountRealm.class);
        // Recorded before anything else, public servlets included: a login, an account creation or a
        // rescue-key check made from this servlet then skips the captcha (CaptchaGuard). Only the
        // servlet's own annotation grants it.
        if (annotation != null && annotation.captchaExempt()) {
            CurrentHttpRequest.markCaptchaExempt(req);
        }
        if (annotation == null || annotation.access() == RouteAccess.PUBLIC) {
            chain.doFilter(req, resp);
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

        Authentication authentication = authenticate(req, config, realmId, annotation.allowPendingTwoFactor());
        Caller caller = authentication.caller();
        if (caller == null) {
            refuseAuthentication(resp, authentication, config);
            return;
        }

        // An account that still owes its realm a required step is not usable on that realm, and an
        // API is not a way around that: a token minted before the step, or a Basic call, would
        // otherwise reach what the browser is being kept out of. Nothing to redirect to here — a
        // program has no screen to finish a step on — so it is refused, and the person finishes it
        // in a browser (see completeAccountView).
        if (!AppContext.get().getRegistrationSteps().isUsable(realmId, caller.idUser())) {
            LogAPI.warn("ServletSecurityFilter", "Accès refusé à [" + servletClass.getName()
                    + "] pour l'idUser [" + caller.idUser() + "] : inscription non terminée sur le realm ["
                    + realmId + "].");
            deny(resp, ServletDenial.FORBIDDEN, config);
            return;
        }

        // GUEST not special-cased: Caller#holds answers it, for a token as for a session.
        if (!caller.holds(realmId, annotation.requiredRoleForNoPublicAccess())) {
            LogAPI.warn("ServletSecurityFilter", "Accès refusé à [" + servletClass.getName() + "] pour l'idUser ["
                    + caller.idUser() + "] : rôle [" + annotation.requiredRoleForNoPublicAccess() + "] requis sur le realm ["
                    + realmId + "]" + (caller.isToken() ? " (jeton d'API à portée réduite)." : "."));
            deny(resp, ServletDenial.FORBIDDEN, config);
            return;
        }

        chain.doFilter(req, resp);
    }

    /**
     * Vaadin traffic. Which view a message acts on is decided inside Vaadin's protocol, out of this
     * filter's sight; what is checked here is the tab — the requirement the navigation guard declared
     * for it (OpenTabs). A tab whose requirement no longer holds is refused before Vaadin runs
     * anything, in the form its browser takes as "session ended" (VaadinProtocol).
     * <p>
     * A request naming no tab — a page load, a new tab — goes through: the navigation guard decides
     * what that tab may show as it navigates, and declares it. So does a request with no session:
     * Vaadin itself answers that the session expired.
     */
    private void filterVaadin(HttpServletRequest req, HttpServletResponse resp, FilterChain chain,
                              HttpSession session, long now) throws IOException, ServletException {
        VaadinProtocol.RequestType type = VaadinProtocol.typeOf(req);

        if (session != null && AppContext.isInitialized()) {
            String servletName = req.getHttpServletMapping().getServletName();
            for (int tabId : VaadinProtocol.tabIds(req)) {
                if (!isTabAllowed(session, servletName, tabId, now)) {
                    VaadinProtocol.refuseTab(resp, type);
                    return;
                }
            }
        }

        boolean activity = session != null && VaadinProtocol.isVisitorActivity(type, req.getMethod());
        if (activity) {
            recordTabActivity(req, session, now);
        }
        try {
            chain.doFilter(req, resp);
        } finally {
            // Once more when handled: an upload can outlast a short timeout, and its end is the visitor's.
            // Read again, too: a navigation this request carried may have taken the tab to another realm.
            if (activity) {
                recordTabActivity(req, session, System.currentTimeMillis());
            }
        }
    }

    /**
     * Activity for the realm of the page each tab of this request shows — and for that realm only
     * (OpenTabs#activityRealmOf, RealmIdleExpiry).
     */
    private static void recordTabActivity(HttpServletRequest req, HttpSession session, long timestamp) {
        if (!AppContext.isInitialized()) {
            return;
        }
        try {
            String servletName = req.getHttpServletMapping().getServletName();
            for (int tabId : VaadinProtocol.tabIds(req)) {
                String realmId = OpenTabs.activityRealmOf(session, servletName, tabId);
                if (realmId != null) {
                    RealmIdleExpiry.recordActivity(session, realmId, timestamp);
                }
            }
        } catch (IllegalStateException invalidated) {
            // Invalidated by the request itself (a logout): no realm is left to keep alive.
        }
    }

    private static boolean isTabAllowed(HttpSession session, String servletName, int tabId, long now) {
        try {
            if (OpenTabs.requirementOf(session, servletName, tabId) == null) {
                LogAPI.warn("ServletSecurityFilter", "[T10] Onglet " + tabId + " du servlet [" + servletName
                        + "] refusé : aucune déclaration. Soit Vaadin a déjà fermé cet onglet, soit la garde de"
                        + " navigation T10 (AccountSecurityInitializer) n'est pas chargée par l'application.");
                return false;
            }
            return OpenTabs.isAllowed(session, servletName, tabId, now);
        } catch (IllegalStateException invalidated) {
            // Invalidated meanwhile: no realm is left in it, and Vaadin answers the request as expired.
            return true;
        }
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

        /**
         * Whether this caller may use {@code required} here.
         * <p>
         * GUEST is answered yes for both kinds of caller, and deliberately: GUEST is the absence of
         * a requirement, not a role anybody holds — {@code RoleService#hasRole} already says so for
         * a session, and a token's role set never contains it. Left to {@code contains}, an endpoint
         * that explicitly asks for GUEST would refuse every token while admitting every session, for
         * no reason either could explain.
         * <p>
         * A token whose set is <b>empty</b> is the other half of the same idea: it holds nothing, so
         * it satisfies GUEST and nothing else. That is what an endpoint naming no role used to get
         * for free, before the default became USER (see AccountRealm).
         */
        boolean holds(String realmId, Role required) {
            if (required == null || required == Role.GUEST) {
                return true;
            }
            return isToken() ? tokenRoles.contains(required) : Roles.hasRole(realmId, idUser, required);
        }
    }

    /**
     * What authenticate() found: a caller, or the refusal to send — with, for a refusal, whether it
     * was a Bearer token that was turned down and how long a locked-out caller should wait.
     */
    private record Authentication(Caller caller, ServletDenial denial, boolean tokenRefused, long retryAfterSeconds) {

        static Authentication of(Caller caller) {
            return new Authentication(caller, null, false, 0);
        }

        static Authentication refused(ServletDenial denial, boolean tokenRefused) {
            return new Authentication(null, denial, tokenRefused, 0);
        }

        static Authentication tooManyAttempts(long retryAfterSeconds) {
            return new Authentication(null, ServletDenial.TOO_MANY_ATTEMPTS, false, retryAfterSeconds);
        }
    }

    /**
     * Refuses a caller nobody could authenticate, with the reason authenticate() settled on.
     * <p>
     * A 401 carries the challenge. Bearer first, Basic second: a client that holds a token should be
     * told to use it rather than pushed toward sending a password. A token that was sent and refused
     * gets RFC 6750's {@code error="invalid_token"}. The realm parameter is the literal string "T10",
     * never realmId — that would leak the host's realm naming to anonymous callers. Without this header
     * a 401 is a dead end for a plain HTTP client.
     */
    private void refuseAuthentication(HttpServletResponse resp, Authentication refusal, AppConfig config)
            throws IOException {
        if (refusal.denial().getStatus() == HttpServletResponse.SC_UNAUTHORIZED) {
            resp.setHeader("WWW-Authenticate", refusal.tokenRefused()
                    ? "Bearer realm=\"T10\", error=\"invalid_token\", Basic realm=\"T10\", charset=\"UTF-8\""
                    : "Bearer realm=\"T10\", Basic realm=\"T10\", charset=\"UTF-8\"");
        }
        if (refusal.denial() == ServletDenial.TOO_MANY_ATTEMPTS) {
            resp.setHeader("Retry-After", String.valueOf(Math.max(1, refusal.retryAfterSeconds())));
        }
        deny(resp, refusal.denial(), config);
    }

    /**
     * Who is calling — or, when nobody could be authenticated, which refusal to send (ServletDenial):
     * nothing sent, credentials refused, account blocked, captcha required, or too many attempts.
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
    private Authentication authenticate(HttpServletRequest req, AppConfig config, String realmId, boolean allowPending) {
        HttpSession session = req.getSession(false);

        if (session != null) {
            // Already swept by SessionRules at the top of doFilter: an idle or blocked realm reads as
            // logged out here. A call that gets through is activity on this realm, like a message from
            // one of its tabs.
            SecurityContext secContext = SecurityContext.getHttp(session, config, realmId);
            SecurityContext.AuthStatus status = secContext.getStatus();
            if (status == SecurityContext.AuthStatus.AUTHENTICATED
                    || (allowPending && status == SecurityContext.AuthStatus.AWAITING_2FA)) {
                RealmIdleExpiry.recordActivity(session, realmId, System.currentTimeMillis());
                return Authentication.of(new Caller(secContext.getUserId(), null));
            }
        }

        String bearer = bearerToken(req);
        if (bearer != null) {
            ApiTokenCheck check = Tokens.check(bearer);
            // Scoped to the realm the endpoint belongs to: a token issued on realm A must not open
            // an endpoint of realm B, however valid it is in its own realm — nor say anything there.
            if (check.info() == null || !realmId.equals(check.info().realmId())) {
                return Authentication.refused(ServletDenial.INVALID_CREDENTIALS, true);
            }
            return switch (check.status()) {
                case VALID -> Authentication.of(new Caller(check.info().idUser(), check.info().roles()));
                case BLOCKED -> Authentication.refused(ServletDenial.ACCOUNT_BLOCKED, false);
                case INVALID -> Authentication.refused(ServletDenial.INVALID_CREDENTIALS, true);
            };
        }

        String[] credentials = basicCredentials(req);
        if (credentials == null) {
            // Nothing sent is not something refused: a header that is there but unusable (another
            // scheme, malformed Basic) was an attempt, and "authentication required" would tell its
            // author to send what they believe they already sent.
            return Authentication.refused(req.getHeader("Authorization") == null
                    ? ServletDenial.UNAUTHORIZED : ServletDenial.INVALID_CREDENTIALS, false);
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

        // No renewal here: the login itself renews the session id, as on every other path
        // (SecurityContext, through CurrentHttpRequest).
        return switch (result) {
            case AuthResult.Success success -> Authentication.of(new Caller(success.idUser(), null));
            case AuthResult.AwaitingOtp awaiting -> allowPending
                    ? Authentication.of(new Caller(awaiting.idUser(), null))
                    : Authentication.refused(ServletDenial.INVALID_CREDENTIALS, false);
            // All three settled before the password is looked at (Auth#login), so naming them tells
            // nothing about the credentials. The lockout counts failures for unknown emails too.
            case AuthResult.CaptchaRequired ignored -> Authentication.refused(ServletDenial.CAPTCHA_REQUIRED, false);
            case AuthResult.Locked locked -> Authentication.tooManyAttempts(locked.retryAfterSeconds());
            case AuthResult.Blocked ignored -> Authentication.refused(ServletDenial.ACCOUNT_BLOCKED, false);
            // Wrong password, unknown account, login closed: one answer, or the difference would tell
            // a caller which accounts exist and which passwords are right.
            default -> Authentication.refused(ServletDenial.INVALID_CREDENTIALS, false);
        };
    }


    /**
     * The token from an {@code Authorization: Bearer …} header, or null if absent or not shaped
     * like one. Not validated here — that is {@link Tokens#check}'s job.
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
     *               initialised, the realm itself unresolvable, or the database failing — the cases
     *               where asking a realm is impossible, or not worth the risk)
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
