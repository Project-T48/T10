package com.projectt48.T10.records;

import java.io.Serializable;
import java.util.List;

public record InfoAdminUser(String idUser, String realmId, String email, String password,
                            List<String> rescuesKey) implements Serializable {
}
