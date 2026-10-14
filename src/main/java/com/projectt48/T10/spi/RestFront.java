package com.projectt48.T10.spi;

import com.projectt48.T10.enums.ServletDenial;
import jakarta.annotation.Nullable;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/**
 * The REST front (T10-rest), found through ServiceLoader: its calls pass T10's filter like every
 * request, and the filter hands them over — what a session is, who is calling and how a refusal is
 * written are the front's. Without one, no realm is reached by REST, whatever it declares.
 */
public interface RestFront {

    /**
     * Whether requests to this servlet class are the front's own calls: it then decides them
     * ({@link #filter}), and the servlet needs no {@code @AccountRealm}.
     */
    boolean serves(@Nullable Class<?> servletClass);

    /**
     * Decides one call to a servlet it {@link #serves}. The request is held for the thread
     * (CurrentHttpRequest); no container session is read or created for it.
     */
    void filter(HttpServletRequest request, HttpServletResponse response, FilterChain chain, long now)
            throws IOException, ServletException;

    /**
     * Writes a refusal T10's filter settled before handing the call over — a start refused, T10 not
     * up yet, the databases failing — in the front's own format.
     */
    void deny(HttpServletResponse response, ServletDenial denial) throws IOException;
}
