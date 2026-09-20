package com.projectt48.T10.interfaces;

import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.realm.DefaultRealm;

import java.lang.annotation.*;

/**
 * Declares who may reach a view or a servlet, and which realm it belongs to. Mandatory on both —
 * a Vaadin view without it is refused at navigation (AccountSecurityFilter), and a servlet without
 * it stops the application from starting (ServletRealmScanner).
 * <p>
 * Every attribute is named for what it actually decides. Three of them apply only in specific
 * situations: {@link #requiredRoleForNoPublicAccess()} does nothing on a {@link RouteAccess#PUBLIC}
 * route, and {@link #allowPendingTwoFactor()} and {@link #captchaExempt()} do nothing on a view.
 */
@Documented
@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface AccountRealm {

    /**
     * The realm this view or servlet belongs to. Left out, it is the application's default realm
     * ({@link DefaultRealm}), resolved at each request: a page that names no realm follows the
     * default wherever it is declared or moved.
     */
    Class<? extends FullRealmDefinition> valueRealm() default DefaultRealm.class;

    /**
     * Whether reaching this requires authentication. PRIVATE by default: forgetting to state it
     * closes a page rather than opening one.
     */
    RouteAccess access() default RouteAccess.PRIVATE;

    /**
     * Whether navigating here makes this the session's current realm.
     * <p>
     * True (the default) is what a page belonging to one realm wants: arriving on it means the
     * session is now working in that realm, and the next navigation resolves accordingly.
     * <p>
     * False is for a page that must not move the session — T10's own login, account and admin
     * screens, which are reached from any realm and must leave the visitor where they were. Note
     * that this does not mean "touch nothing": the currently resolved realm is still pinned to the
     * session, so a page that would otherwise re-derive a fallback on every navigation stays put.
     */
    boolean bindsRealm() default true;

    /**
     * Whether being authenticated on ANY realm is enough, rather than on this one specifically.
     * <p>
     * For pages that span realms — an account summary, a realm switcher — where demanding the exact
     * realm would lock out the very person the page exists to serve.
     */
    boolean anyRealm() default false;

    /**
     * Role required, on top of authentication, to reach this. {@link Role#USER} by default — the
     * role every account gets when it is created.
     * <p>
     * <b>Why not GUEST.</b> GUEST demands no role at all, which reads as "authenticated is enough"
     * and is not the same thing. An API token carries a chosen subset of its owner's roles, and
     * that subset may be <b>empty</b>: such a token is authenticated, holds nothing, and used to
     * walk into every private endpoint that had simply not named a role — which is most of them,
     * since GUEST was what forgetting to choose gave you. The two defaults met in the middle: a
     * realm asking for nothing, and a token granting nothing.
     * <p>
     * USER closes that by making the common case explicit: a person who registered holds USER, a
     * token that was given nothing holds nothing, and the two no longer look alike.
     * <p>
     * <b>GUEST is still available, in writing.</b> It is not a role anybody holds and is not meant
     * to be granted to an account — it is a <i>minimum</i> an endpoint declares, and the one that
     * demands nothing beyond being authenticated. What it exists for is the endpoint deliberately
     * open to a powerless caller: a guestbook a generic token may write to, a ping, an endpoint
     * whose whole point is that the token behind it can do nothing else. Written out, that reads as
     * a decision; obtained by default, it read as an omission — which is what it usually was.
     * <p>
     * Worth saying once: an endpoint reachable by a token that holds nothing is a surface anyone
     * with the token can write to, and the token is as generic as it sounds. What stands in front
     * of it is the realm's captcha and its rate limiter, not its roles — so
     * {@link #captchaExempt()} on such an endpoint removes the last thing between it and a robot.
     * <p>
     * <b>The model is flat</b> (see {@link Role}): ADMIN does not imply USER. An account or a token
     * holding only ADMIN does not satisfy a USER requirement — declare the role the endpoint really
     * wants, and grant accounts the roles they really need.
     * <p>
     * <b>Has no effect when {@link #access()} is PUBLIC</b> — a public route authenticates nobody,
     * so there is no account whose roles could be checked. The name says so because setting it on a
     * public route is a mistake that otherwise looks like protection and provides none: the page
     * reads as restricted and is open to everyone.
     * <p>
     * With {@link #anyRealm()}, the role is looked for on at least one realm the session is
     * authenticated on, not on all of them.
     */
    Role requiredRoleForNoPublicAccess() default Role.USER;

    /**
     * Whether this endpoint accepts a caller who has passed the password but not yet the second
     * factor — {@code AWAITING_2FA} for a session, {@code AwaitingOtp} for an HTTP Basic login.
     * <p>
     * <b>Servlets only</b> (see ServletSecurityFilter). Vaadin views ignore it and always demand
     * completed authentication: the view surface has no reason to accept a half-authenticated
     * visitor, since the login view is right there to finish the job. An API token is unaffected
     * either way — it is a possession factor in itself, so there is no pending state to allow.
     * <p>
     * False by default, so an endpoint is strict unless it says otherwise — the same reasoning that
     * makes this annotation mandatory in the first place. A default of true would make every
     * servlet accept a password alone unless its author remembered to object.
     * <p>
     * Setting it true is a real weakening, and it does not stop at one request: the Basic path opens
     * a session, so the caller keeps a cookie that goes on working. Never combine it with
     * {@code requiredRoleForNoPublicAccess = Role.ADMIN}, where the whole point of the second factor
     * is the damage an administrator can do.
     */
    boolean allowPendingTwoFactor() default false;

    /**
     * Whether the account operations this servlet performs skip the captcha its realm puts in front
     * of them — a login, an account creation, a rescue-key check (see CaptchaGuard).
     * <p>
     * <b>Servlets only.</b> Vaadin views ignore it: T10's navigation guard shows the captcha before
     * the page, where a person can solve it. A servlet is often called by a program — a mobile
     * client, another service — that has no way to solve one, and this is how it says so.
     * <p>
     * False by default, like every weakening this annotation allows: an endpoint gets its realm's
     * captcha unless its author opts out, in writing, at the endpoint. Set to true, only the rate
     * limiter and the brute-force guard stand between a robot and that operation.
     */
    boolean captchaExempt() default false;
}
