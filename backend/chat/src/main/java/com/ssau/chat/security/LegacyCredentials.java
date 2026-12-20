package com.ssau.chat.security;

import com.ssau.chat.repository.UserRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@Profile("legacy-auth")
public class LegacyCredentials implements UserDetailsService {
    private final UserRepository users;
    private final DaoAuthenticationProvider provider;

    public LegacyCredentials(UserRepository users, PasswordEncoder encoder) {
        this.users = users;
        provider = new DaoAuthenticationProvider(encoder);
        provider.setUserDetailsService(this);
    }

    private static final class Credentials extends User {
        final long id;

        Credentials(long id, String username, String password) {
            super(username, password, List.of());
            this.id = id;
        }
    }

    @Override
    public UserDetails loadUserByUsername(String username) {
        var user = users.findByUsername(username).orElseThrow(() -> new UsernameNotFoundException("Invalid credentials"));
        return new Credentials(user.getId(), user.getUsername(), user.getPassword());
    }

    public long authenticate(String username, String password) {
        var auth = provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(username, password));
        return ((Credentials) auth.getPrincipal()).id;
    }
}
