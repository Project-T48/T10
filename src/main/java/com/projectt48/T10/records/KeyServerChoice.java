package com.projectt48.T10.records;

import jakarta.annotation.Nullable;

import java.io.Serializable;

/**
 * What T10 recorded of its key server, its secret sealed (KeyServerStore).
 *
 * @param settings null when an operator removed it: the application's code does not bring it back
 */
public record KeyServerChoice(@Nullable KeyServerSettings settings) implements Serializable {
}
