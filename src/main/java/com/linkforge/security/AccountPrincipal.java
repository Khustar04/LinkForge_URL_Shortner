package com.linkforge.security;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.springframework.security.core.userdetails.User;

public final class AccountPrincipal extends User {

    private final long userId;

    public AccountPrincipal(long userId, String email, String passwordHash) {
        super(email, passwordHash, List.of());
        this.userId = userId;
    }

    public long userId() {
        return userId;
    }

    @JsonIgnore
    @Override
    public String getPassword() {
        return super.getPassword();
    }

    @Override
    public String toString() {
        return "AccountPrincipal[userId=" + userId + "]";
    }
}
