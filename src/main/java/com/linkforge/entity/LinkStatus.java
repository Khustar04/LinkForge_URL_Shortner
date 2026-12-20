package com.linkforge.entity;

import java.time.Instant;

public enum LinkStatus {
    ACTIVE,
    EXPIRED,
    DELETED;

    public static LinkStatus at(Instant expiresAt, Instant deletedAt, Instant now) {
        if (deletedAt != null) {
            return DELETED;
        }
        if (expiresAt != null && !now.isBefore(expiresAt)) {
            return EXPIRED;
        }
        return ACTIVE;
    }
}
