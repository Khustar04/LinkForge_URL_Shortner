package com.linkforge.service;

import com.linkforge.entity.User;
import com.linkforge.exception.AuthenticationFailure;
import com.linkforge.exception.AuthenticationFailure.Reason;
import com.linkforge.repository.UserRepository;
import org.springframework.stereotype.Service;

@Service
public class CurrentAccountService {

    private final UserRepository users;

    public CurrentAccountService(UserRepository users) {
        this.users = users;
    }

    User requireUser(long id) {
        return users.findById(id).orElseThrow(() -> new AuthenticationFailure(Reason.INVALID_TOKEN));
    }

    public void requireExisting(long id) {
        if (!users.existsById(id)) {
            throw new AuthenticationFailure(Reason.INVALID_TOKEN);
        }
    }

    User reference(long id) {
        return users.getReferenceById(id);
    }
}
