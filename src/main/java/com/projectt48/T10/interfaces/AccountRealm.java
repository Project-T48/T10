package com.projectt48.T10.interfaces;

import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.realm.DefaultRealm;

import java.lang.annotation.*;

/**
 * Declares who may reach a view or a servlet, and which realm it belongs to. On top of
 * authentication, a private one asks a permission: {@link RequiredPermission} when set beside, being a
 * member of the realm ({@code t10.acces}) otherwise (docs/PLAN-PERMISSIONS.md).
 */
@Documented
@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface AccountRealm {

    /** The realm this view or servlet belongs to. */
    Class<? extends FullRealmDefinition> valueRealm() default DefaultRealm.class;

    /** Whether reaching this requires authentication. */
    RouteAccess access() default RouteAccess.PRIVATE;

    /** Whether navigating here makes this the session's current realm. */
    boolean bindsRealm() default true;

    /** Whether being authenticated on ANY realm is enough, rather than on this one specifically. */
    boolean anyRealm() default false;

    /**
     * Whether this endpoint accepts a caller who has passed the password but not yet the second
     * factor — {@code AWAITING_2FA} for a session, {@code AwaitingOtp} for an HTTP Basic login.
     */
    boolean allowPendingTwoFactor() default false;

    /**
     * Whether the account operations this servlet performs skip the captcha its realm puts in front
     * of them — a login, an account creation, a rescue-key check (see CaptchaGuard).
     */
    boolean captchaExempt() default false;

    /**
     * Whether pages of other sites may call this servlet with the session of their visitor's browser. Refused
     * otherwise for anything but a reading (GET, HEAD, OPTIONS): such a page acts without the visitor knowing.
     * Tokens and passwords, which no browser sends by itself, are not concerned.
     */
    boolean allowCrossSite() default false;
}
