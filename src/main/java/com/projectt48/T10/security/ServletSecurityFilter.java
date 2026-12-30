package com.projectt48.T10.security;

import com.google.gson.JsonObject;
import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Permissions;
import com.projectt48.T10.api.Tokens;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.AppLifecycleObserver;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.context.StartupWindow;
import com.projectt48.T10.context.UserSessionContext;
import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.enums.ServletDenial;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.exceptions.DatabaseAccessException;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.internal.ProblemBody;
import com.projectt48.T10.records.ApiTokenCheck;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.internal.SessionTokenAccess;
import com.projectt48.T10.spi.Extensions;
import com.projectt48.T10.spi.FrontEnd;
import com.projectt48.T10.spi.RestFront;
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
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * T10's HTTP security boundary: every request passes here before any servlet runs, Vaadin's and
 * T10-rest's included.
 */
public class ServletSecurityFilter implements Filter {

    private static final String BASIC_PREFIX = "Basic ";
    private static final String BEARER_PREFIX = "Bearer ";
    /** What answers a token rather than a call that brought none. */
    private static final Set<ServletDenial> TOKEN_REFUSED = Set.of(ServletDenial.INVALID_TOKEN,
            ServletDenial.SESSION_EXPIRED, ServletDenial.CONNECTION_CLOSED);
    /** When a client may try again after a database failure: a pool reconnects within that time. */
    static final int OUTAGE_RETRY_AFTER_SECONDS = 60;

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        // Any request at all, before anything can refuse it: from here on, a visitor may be behind
        // what runs, and what only a startup may do is over (StartupWindow).
        StartupWindow.closeOnFirstRequest();

        if (!(request instanceof HttpServletRequest req) || !(response instanceof HttpServletResponse resp)) {
            chain.doFilter(request, response);
            return;
        }

        // Held for the thread while the request runs: renewing the session id at login takes the
        // request, and login code only has the session (CurrentHttpRequest).
        HttpServletRequest previous = CurrentHttpRequest.set(req);
        CurrentHttpRequest.answerWith(req, resp);
        // The realm the navigation guard records for the thread (UserSessionContext) is this
        // request's only: without clearing it, a pooled thread handed the previous request's realm
        UserSessionContext.clearCurrentRealm();
        boolean answered = false;
        try {
            filterHttp(req, resp, chain);
            answered = true;
        } catch (IOException | ServletException | RuntimeException failure) {
            DatabaseAccessException outage = databaseFailure(failure);
            if (outage == null || resp.isCommitted()) {
                throw failure;
            }
            // Logged in full where it happened (JdbcSupport)
            LogAPI.warnFor("T10", "ServletSecurityFilter", "[T10] Database failure during " + req.getMethod() + " "
                    + req.getRequestURI() + ": response 503. " + outage.getMessage());
            resp.reset();
            // What the screens say too (ViewErrorHandler): unavailable for now, not broken — a client
            // retries later rather than reporting a fault.
            Optional<RestFront> rest = restFrontFor(ServletTarget.resolve(req));
            if (rest.isPresent()) {
                resp.setHeader("Retry-After", String.valueOf(OUTAGE_RETRY_AFTER_SECONDS));
                rest.get().deny(resp, ServletDenial.UNAVAILABLE);
            } else {
                deny(resp, ServletDenial.UNAVAILABLE, null, OUTAGE_RETRY_AFTER_SECONDS);
            }
            answered = true;
        } finally {
            UserSessionContext.clearCurrentRealm();
            CurrentHttpRequest.set(previous);
            if (previous == null) {
                // The outermost pass only: a forward or an include runs this filter again inside a
                // request whose response is not finished.
                CurrentHttpRequest.completeResponse(req, resp, answered);
            }
        }
    }

    /** Servlets refused because nothing declares them, each said once in the log. */
    private static final Set<String> UNDECLARED = ConcurrentHashMap.newKeySet();

    /** The REST front, when this servlet is one of its own. */
    private static Optional<RestFront> restFrontFor(Class<?> servletClass) {
        return servletClass == null ? Optional.empty()
                : Extensions.restFront().filter(rest -> rest.serves(servletClass));
    }

    /**
     * The DatabaseAccessException behind this failure, or null — a servlet may wrap it on its way
     * out.
     */
    static DatabaseAccessException databaseFailure(Throwable failure) {
        return DatabaseAccessException.findIn(failure);
    }

    private void filterHttp(HttpServletRequest req, HttpServletResponse resp, FilterChain chain)
            throws IOException, ServletException {

        Class<?> servletClass = ServletTarget.resolve(req);
        // T10-rest's calls: its own sessions, its own callers, its own refusals — never the
        // container's session, which a REST client has no business opening or reading.
        Optional<RestFront> rest = restFrontFor(servletClass);

        // A start refused (StructureBoot) serves nothing: its databases do not go together, and the
        // log says why.
        if (AppLifecycleObserver.startRefused()) {
            if (rest.isPresent()) {
                rest.get().deny(resp, ServletDenial.SERVER_ERROR);
            } else {
                deny(resp, ServletDenial.SERVER_ERROR, null);
            }
            return;
        }

        // A request means startup is over: the host's databases are known, and what administrators
        // stored applies from the first one, whatever path the startup took.
        if (AppContext.isInitialized()) {
            AppContext.get().applyStoredSettings();
        }

        long now = System.currentTimeMillis();
        if (rest.isPresent()) {
            rest.get().filter(req, resp, chain, now);
            return;
        }

        // Before anything reads the session, whatever the request is for.
        HttpSession session = req.getSession(false);
        SessionRules.enforce(session, now);

        // The front end's own traffic (T10-vaadin): its tabs are its to check.
        Optional<FrontEnd> frontEnd = Extensions.frontEnd();
        if (frontEnd.isPresent() && frontEnd.get().serves(servletClass)) {
            frontEnd.get().filter(req, resp, chain, session, now);
            return;
        }

        // One a realm exempted, or no servlet at all: nothing more for this filter to decide.
        if (UnguardedServlets.isExcluded(servletClass) || (servletClass == null && ServletTarget.nameOf(req) == null)) {
            chain.doFilter(req, resp);
            return;
        }

        AccountRealm annotation = servletClass == null ? null : servletClass.getAnnotation(AccountRealm.class);
        // Said by nobody: a servlet registered after the scan of the start, or one whose class cannot be
        // known. Closed until somebody says who may reach it, as the scan would have asked.
        if (annotation == null && ServletRealmScanner.hostRealmRegistered()
                && !UnguardedServlets.isNameExcluded(ServletTarget.nameOf(req))) {
            if (UNDECLARED.add(String.valueOf(ServletTarget.nameOf(req)))) {
                LogAPI.errorFor("T10", "ServletSecurityFilter", "[T10] Servlet \"" + ServletTarget.nameOf(req) + "\" ("
                        + (servletClass == null ? "class unknown" : servletClass.getName()) + ") refused: nothing says "
                        + "who may reach it. Annotate it with @AccountRealm, or name it in a realm's "
                        + "unguardedServlets(), unguardedServletPackages() or unguardedServletNames().");
            }
            deny(resp, ServletDenial.MISCONFIGURED, null);
            return;
        }
        // Recorded before anything else, public servlets included: a login, an account creation or
        // a rescue-key check made from this servlet then skips the captcha (CaptchaGuard).
        if (annotation != null && annotation.captchaExempt()) {
            CurrentHttpRequest.markCaptchaExempt(req);
        }
        if (annotation == null || annotation.access() == RouteAccess.PUBLIC) {
            chain.doFilter(req, resp);
            return;
        }

        if (!AppContext.isInitialized()) {
            // T10 is not up yet: no realm to check against, so nothing can be authorised.
            deny(resp, ServletDenial.STARTING, null);
            return;
        }

        if (KillSwitch.isEngaged()) {
            deny(resp, ServletDenial.UNAVAILABLE, null);
            return;
        }

        AppConfig config = resolveRealm(annotation);
        if (config == null) {
            LogAPI.errorFor("T10", "ServletSecurityFilter", "[T10] Realm not found for servlet ["
                    + servletClass.getName() + "] — access denied.");
            deny(resp, ServletDenial.MISCONFIGURED, null);
            return;
        }
        String realmId = config.getRealmId();

        if (!annotation.allowCrossSite() && CrossSite.isSuspect(req)) {
            LogAPI.warnFor("T10", "ServletSecurityFilter", "[T10] Access denied to [" + servletClass.getName()
                    + "]: made by another site with its visitor's session.");
            deny(resp, ServletDenial.CROSS_SITE, config);
            return;
        }

        Authentication authentication = authenticate(req, config, realmId, annotation.allowPendingTwoFactor(), now);
        Caller caller = authentication.caller();
        if (caller == null) {
            refuseAuthentication(resp, authentication, config);
            return;
        }
        // A front's session (a REST client's token): the servlet runs with it as the request's
        // session, as a browser's runs with its own.
        HttpServletRequest onward = authentication.request() != null ? authentication.request() : req;

        // An account that still owes its realm a required step is not usable on that realm, and an
        // API is not a way around that: a token minted before the step, or a Basic call, would
        // otherwise reach what the browser is being kept out of.
        if (!AppContext.get().getRegistrationStepService().isUsable(realmId, caller.idUser())) {
            LogAPI.warnFor("T10", "ServletSecurityFilter", "[T10] Access denied to [" + servletClass.getName()
                    + "] for idUser [" + caller.idUser() + "]: registration not finished on realm ["
                    + realmId + "].");
            // Its own answer, not a missing role: the caller has proved who they are, and knowing
            // what is still owed tells them where to go instead of what to ask an admin for.
            deny(resp, ServletDenial.REGISTRATION_INCOMPLETE, config);
            return;
        }

        // @RequiredPermission, or being a member of the realm (t10.acces): for a token as for a session.
        String requiredPermission = RoleCatalogs.requiredPermission(servletClass);
        if (!caller.holdsPermission(realmId, requiredPermission)) {
            LogAPI.warnFor("T10", "ServletSecurityFilter", "[T10] Access denied to [" + servletClass.getName() + "] for idUser ["
                    + caller.idUser() + "]: permission [" + requiredPermission + "] required on realm ["
                    + realmId + "]" + (caller.isToken() ? " (reduced-scope API token)." : "."));
            deny(resp, ServletDenial.FORBIDDEN, config);
            return;
        }

        if (onward == req) {
            chain.doFilter(req, resp);
        } else {
            CurrentHttpRequest.serveAs(onward, () -> chain.doFilter(onward, resp));
        }
    }

    /** Who is making this request, and what they may use. */
    private record Caller(String idUser, Set<String> tokenPermissions) {

        boolean isToken() {
            return tokenPermissions != null;
        }

        /** Whether this caller holds this permission here — a token, only if it carries it. */
        boolean holdsPermission(String realmId, String permission) {
            return isToken() ? tokenPermissions.contains(permission) : Permissions.has(realmId, idUser, permission);
        }
    }

    /**
     * What authenticate() found: a caller, or the refusal to send — with how long a locked-out caller
     * should wait; with a front's session token, the request to go on with (null: the one that came).
     */
    private record Authentication(Caller caller, ServletDenial denial, long retryAfterSeconds,
                                  HttpServletRequest request) {

        static Authentication of(Caller caller) {
            return new Authentication(caller, null, 0, null);
        }

        static Authentication refused(ServletDenial denial) {
            return new Authentication(null, denial, 0, null);
        }

        static Authentication tooManyAttempts(long retryAfterSeconds) {
            return new Authentication(null, ServletDenial.TOO_MANY_ATTEMPTS, Math.max(1, retryAfterSeconds), null);
        }

        /** What a front's session token opened, or why not. */
        static Authentication of(SessionTokenAccess access) {
            return access.denial() != null
                    ? refused(access.denial())
                    : new Authentication(new Caller(access.idUser(), null), null, 0, access.request());
        }
    }

    /**
     * A caller whose password was right, unless it has to go. A token is never asked: it is a
     * possession factor of its own, whatever becomes of the password.
     */
    private static Authentication passwordCaller(String realmId, String idUser) {
        return Accounts.isPasswordExpired(realmId, idUser)
                ? Authentication.refused(ServletDenial.PASSWORD_EXPIRED)
                : Authentication.of(new Caller(idUser, null));
    }

    /** Refuses a caller nobody could authenticate, with the reason authenticate() settled on. */
    private void refuseAuthentication(HttpServletResponse resp, Authentication refusal, AppConfig config)
            throws IOException {
        if (refusal.denial().getStatus() == HttpServletResponse.SC_UNAUTHORIZED) {
            // Bearer only.
            resp.setHeader("WWW-Authenticate", TOKEN_REFUSED.contains(refusal.denial())
                    ? "Bearer realm=\"T10\", error=\"invalid_token\""
                    : "Bearer realm=\"T10\"");
        }
        deny(resp, refusal.denial(), config, refusal.retryAfterSeconds());
    }

    /**
     * Who is calling — or, when nobody could be authenticated, which refusal to send
     * (ServletDenial): nothing sent, credentials refused, account blocked, captcha required, or too
     * many attempts.
     *
     * @param allowPending whether a caller still owing a second factor counts
     */
    private Authentication authenticate(HttpServletRequest req, AppConfig config, String realmId, boolean allowPending,
                                        long now) {
        HttpSession session = req.getSession(false);

        if (session != null) {
            // Already swept by SessionRules at the top of doFilter: an idle or blocked realm reads
            // as logged out here.
            SecurityContext secContext = SecurityContext.getHttp(session, config, realmId);
            SecurityContext.AuthStatus status = secContext.getStatus();
            if (status == SecurityContext.AuthStatus.ARRIVAL_DUE) {
                // Signed in, not usable: what the login left owed comes first (Arrival). The
                // password first, as the arrival itself asks it.
                return Authentication.refused(Accounts.isPasswordChangeDue(realmId, session)
                        ? ServletDenial.PASSWORD_EXPIRED : ServletDenial.ARRIVAL_DUE);
            }
            if (status == SecurityContext.AuthStatus.AUTHENTICATED
                    || (allowPending && status == SecurityContext.AuthStatus.AWAITING_2FA)) {
                RealmIdleExpiry.recordActivity(session, realmId, System.currentTimeMillis());
                if (Accounts.isPasswordChangeDue(realmId, session)) {
                    return Authentication.refused(ServletDenial.PASSWORD_EXPIRED);
                }
                return Authentication.of(new Caller(secContext.getUserId(), null));
            }
        }

        String bearer = bearerToken(req);
        if (bearer != null) {
            // A session opened through the REST front (T10-rest): its own token, read the way the
            // front reads it for its own calls — the session's rules, its login, what it owes.
            Optional<SessionTokenAccess> frontSession = Extensions.restFront()
                    .flatMap(rest -> rest.openSession(req, bearer, realmId, now));
            if (frontSession.isPresent()) {
                return Authentication.of(frontSession.get());
            }
            ApiTokenCheck check = Tokens.check(bearer);
            // Scoped to the realm the endpoint belongs to: a token issued on realm A must not open
            // an endpoint of realm B, however valid it is in its own realm
            if (check.info() == null || !realmId.equals(check.info().realmId())) {
                return Authentication.refused(ServletDenial.INVALID_TOKEN);
            }
            return switch (check.status()) {
                case VALID -> Authentication.of(new Caller(check.info().idUser(), check.info().permissions()));
                case BLOCKED -> Authentication.refused(ServletDenial.ACCOUNT_BLOCKED);
                case INVALID -> Authentication.refused(ServletDenial.INVALID_TOKEN);
            };
        }

        String[] credentials = basicCredentials(req);
        if (credentials == null) {
            // Nothing sent is not something refused: a header that is there but unusable (another
            // scheme, malformed Basic) was an attempt, and "authentication required" would tell its
            // author to send what they believe they already sent.
            return Authentication.refused(req.getHeader("Authorization") == null
                    ? ServletDenial.UNAUTHORIZED : ServletDenial.INVALID_CREDENTIALS);
        }

        // A session that came with the request is a visitor's, and a browser replays remembered
        // credentials by itself: logging that session in would reopen, at the next request, a realm
        // its owner has just left. Created only once the password is accepted: a refused attempt
        // leaves no session behind.
        AuthResult result = Auth.authenticateRequest(realmId, credentials[0], credentials[1],
                ClientAddress.of(req), (session == null) ? () -> req.getSession(true) : null);

        // No renewal here: the login itself renews the session id, as on every other path
        // (SecurityContext, through CurrentHttpRequest).
        return switch (result) {
            case AuthResult.Success success -> passwordCaller(realmId, success.idUser());
            // Something owed, which a single request cannot go through: no session, refused.
            case AuthResult.ArrivalRequired owed -> Authentication.refused(
                    owed.step() == HandOffStep.PASSWORD_ROTATION ? ServletDenial.PASSWORD_EXPIRED
                            : owed.step() == HandOffStep.REGISTRATION_STEPS ? ServletDenial.REGISTRATION_INCOMPLETE
                            : ServletDenial.ARRIVAL_DUE);
            // Nothing recorded (Auth#authenticateRequest): the request cannot carry the code.
            case AuthResult.AwaitingOtp awaiting -> allowPending
                    ? passwordCaller(realmId, awaiting.idUser())
                    : Authentication.refused(ServletDenial.SECOND_FACTOR_REQUIRED);
            // Both settled before the password is looked at (Auth#login), so naming them tells
            // nothing about the credentials.
            case AuthResult.CaptchaRequired ignored -> Authentication.refused(ServletDenial.CAPTCHA_REQUIRED);
            case AuthResult.Locked locked -> Authentication.tooManyAttempts(locked.retryAfterSeconds());
            // Only said to a caller whose password was right.
            case AuthResult.Blocked ignored -> Authentication.refused(ServletDenial.ACCOUNT_BLOCKED);
            // Wrong password, unknown account, login closed: one answer, or the difference would
            // tell a caller which accounts exist and which passwords are right.
            default -> Authentication.refused(ServletDenial.INVALID_CREDENTIALS);
        };
    }

    /**
     * The token from an {@code Authorization: Bearer …} header, or null if absent or not shaped
     * like one.
     */
    private String bearerToken(HttpServletRequest req) {
        String header = req.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        String value = header.substring(BEARER_PREFIX.length()).trim();
        return value.isEmpty() ? null : value;
    }

    /** {email, password} from the Authorization header, or null if absent or malformed. */
    private String[] basicCredentials(HttpServletRequest req) {
        String header = req.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, BASIC_PREFIX, 0, BASIC_PREFIX.length())) {
            return null;
        }
        try {
            String decoded = new String(Base64.getDecoder().decode(header.substring(BASIC_PREFIX.length()).trim()),
                    StandardCharsets.UTF_8);
            // Split on the FIRST colon only: a colon is legal inside a password, illegal in the
            // user id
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
     * initialised, the realm itself unresolvable, or the database failing
     */
    private void deny(HttpServletResponse resp, ServletDenial denial, AppConfig config) throws IOException {
        deny(resp, denial, config, 0);
    }

    /** @param retryAfterSeconds when the caller may try again, 0 to say nothing of it */
    private void deny(HttpServletResponse resp, ServletDenial denial, AppConfig config, long retryAfterSeconds)
            throws IOException {
        if (retryAfterSeconds > 0) {
            resp.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        }
        String custom = hostErrorBody(denial, config);
        if (custom != null) {
            resp.setStatus(denial.getStatus());
            resp.setContentType("application/json");
            resp.setCharacterEncoding("UTF-8");
            resp.getWriter().write(custom);
            return;
        }
        JsonObject body = ProblemBody.of(denial.getStatus(), denial.name(), denial.getTitleKey());
        if (retryAfterSeconds > 0) {
            body.addProperty("retryAfter", retryAfterSeconds);
        }
        ProblemBody.write(resp, body);
    }

    /** What the realm answers in place of T10's own body, or null. */
    private static String hostErrorBody(ServletDenial denial, AppConfig config) {
        if (config == null || config.getRealmClass() == null) {
            return null;
        }
        try {
            String custom = Definitions.of(config.getRealmClass()).errorBody(denial);
            return (custom != null && !custom.isBlank()) ? custom : null;
        } catch (RuntimeException e) {
            // An error response must not be able to fail: this path is already handling a refusal,
            // and letting a host method throw here would turn a clean 401 into a 500 stack trace.
            LogAPI.warnFor("T10", "ServletSecurityFilter", "[T10] errorBody(" + denial + ") failed for realm ["
                    + config.getRealmId() + "]: " + e.getMessage() + " — default body used.");
            return null;
        }
    }
}
