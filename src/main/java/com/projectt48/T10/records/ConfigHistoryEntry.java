package com.projectt48.T10.records;

import com.projectt48.T10.enums.ConfigOrigin;
import jakarta.annotation.Nullable;

import java.util.List;

/**
 * One change of configuration (confConfigHistory).
 *
 * @param realmId the realm changed, or ConfigHistory#INSTALLATION for the whole installation
 * @param configId the identifier applied, for {@link ConfigOrigin#CODE}; null for the first start
 * and for an administrator's change
 * @param actor who changed it from a screen or the API — the account, "code" outside a request;
 * null for {@link ConfigOrigin#CODE}
 * @param application the application that applied its realm class, when it gave its name
 */
public record ConfigHistoryEntry(String realmId, String instance, ConfigOrigin origin, @Nullable String configId,
                                 @Nullable String actor, @Nullable String application, long changedAt,
                                 List<ConfigChange> changes) {
}
