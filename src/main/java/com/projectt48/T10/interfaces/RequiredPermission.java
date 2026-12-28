package com.projectt48.T10.interfaces;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * An access rule by permission (docs/PLAN-PERMISSIONS.md), set beside {@link AccountRealm}: reaching
 * this view or servlet asks this permission on its realm; without it, T10Permissions#ACCESS (t10.acces),
 * being a member. In both modes: T10's permissions (T10Permissions) everywhere, the realm's own in the expert mode.
 *
 * <pre>{@code
 * @AccountRealm(valueRealm = Hif.class)
 * @RequiredPermission("hif.message.supprimer")
 * public class ModerationServlet extends HttpServlet { ... }
 * }</pre>
 *
 * Refused without @AccountRealm beside it, or for a permission the realm does not know: at startup for
 * a servlet, at the navigation for a view.
 */
@Documented
@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface RequiredPermission {

    /** The permission: the realm's own ({@code hif.message.supprimer}) or T10's ({@code t10.journal.lire}). */
    String value();
}
