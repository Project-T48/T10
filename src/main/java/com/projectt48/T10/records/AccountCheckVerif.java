package com.projectt48.T10.records;

import com.projectt48.T10.enums.StatusAccountInVerify;

public record AccountCheckVerif(String idRequest,
                                String email,
                                String blobAccount,
                                StatusAccountInVerify StatusRequest,
                                Long createdAt,
                                Long lastModif) {
}
