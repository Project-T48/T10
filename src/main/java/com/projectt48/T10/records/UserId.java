package com.projectt48.T10.records;

import java.io.Serializable;

/** Serializable: kept in the session, which a container may write to disk (one value it cannot write loses them all). */
public record UserId(String idUser) implements Serializable {
}
