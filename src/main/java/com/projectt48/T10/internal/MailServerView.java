package com.projectt48.T10.internal;


import com.projectt48.T10.records.MailServerSettings;
import java.io.Serializable;
import java.util.Set;

/**
 * An outgoing mail server as the DevCenter shows it.
 *
 * @param settings without its password, which is never shown
 * @param password where its password stands: NONE for a server that asks for none
 * @param realms the realms that carry it
 */
public record MailServerView(String serverId, MailServerSettings settings, SecretState password,
                             Set<String> realms) implements Serializable {
}
