package com.projectt48.T10.records;

/**
 * One row of an admin user-management search (see UserService#searchUsers,
 * view/part/UserManagement) — idUser + email (global identity, confUser) joined with username
 * (per-realm, confUserRealm).
 */
public record UserSearchResult(String idUser, String email, String username) {
}
