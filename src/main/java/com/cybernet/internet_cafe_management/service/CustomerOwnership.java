package com.cybernet.internet_cafe_management.service;

import com.cybernet.internet_cafe_management.entity.Account;
import org.springframework.security.access.AccessDeniedException;

public final class CustomerOwnership {
    private CustomerOwnership() {}
    public static void requireOwner(Account caller, Account owner) {
        requireOwner(caller == null ? null : caller.getId(), caller == null ? null : caller.getRole(), owner);
    }

    static void requireOwner(Long callerId, Account.Role callerRole, Account owner) {
        if (callerRole == null || (callerRole == Account.Role.CUSTOMER &&
                (owner == null || !callerId.equals(owner.getId())))) {
            throw new AccessDeniedException("You can only access your own orders and gaming session.");
        }
    }
}
