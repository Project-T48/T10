package com.projectt48.T10.internal;

import com.projectt48.T10.enums.ServletDenial;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpServletRequest;

/**
 * What a front's session token opens on a servlet of the application (RestFront#openSession): the
 * account, and the request to go on with — its session the front's — or the refusal to send.
 *
 * @param request      the request the servlet runs with — null for a refusal
 * @param idUser       whose session it is — null for a refusal
 * @param denial       why the token opens nothing — null when it opens a session
 */
public record SessionTokenAccess(@Nullable HttpServletRequest request, @Nullable String idUser,
                                 @Nullable ServletDenial denial) {

    public static SessionTokenAccess opened(HttpServletRequest request, String idUser) {
        return new SessionTokenAccess(request, idUser, null);
    }

    /**
     * The token designates no usable session any more (unknown, logged out, closed, of another realm), or
     * one that may not be used: a block, a step owed, a password to change.
     */
    public static SessionTokenAccess refused(ServletDenial denial) {
        return new SessionTokenAccess(null, null, denial);
    }
}
