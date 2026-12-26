package com.projectt48.T10.records;

import jakarta.annotation.Nullable;

/**
 * What the application says of the key server it carries (KeyServerSupport#keyServerHealth): shown to
 * the operator, never what T10 decides on — T10 tries the server itself.
 *
 * @param ready whether the key server says it can serve
 * @param summary its own words, holding no secret
 */
public record KeyServerHealth(boolean ready, @Nullable String summary) {
}
