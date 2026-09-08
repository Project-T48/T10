package com.projectt48.T10.records;

import java.io.Serializable;

public record DbCredentials(String filePasswordHex, String userPassword) implements Serializable {
}