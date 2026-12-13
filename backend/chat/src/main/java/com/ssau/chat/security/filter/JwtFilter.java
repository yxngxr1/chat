package com.ssau.chat.security.filter;

import com.ssau.chat.security.SecurityProblemWriter;
import com.ssau.chat.security.service.JwtService;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

import static com.ssau.chat.exceptions.HttpProblem.*;

@Component
@RequiredArgsConstructor
public class JwtFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final SecurityProblemWriter problems;
    private final UserDetailsService userDetailsService;

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    ) throws ServletException, IOException {

        String authorizationHeader = request.getHeader("Authorization");
        if (authorizationHeader != null && authorizationHeader.startsWith("Bearer ")) {
            String username;
            try {
                username = jwtService.extractUsername(authorizationHeader.substring(7));
            } catch (JwtException | IllegalArgumentException e) {
                problems.write(response, AUTHENTICATION_REQUIRED);
                return;
            }
            if (username == null || username.isBlank()) {
                problems.write(response, AUTHENTICATION_REQUIRED);
                return;
            }

            if (SecurityContextHolder.getContext().getAuthentication() == null) {
                UserDetails user;
                try {
                    user = userDetailsService.loadUserByUsername(username);
                } catch (UsernameNotFoundException ex) {
                    problems.write(response, AUTHENTICATION_REQUIRED);
                    return;
                } catch (RuntimeException ex) {
                    problems.write(response, INTERNAL_ERROR);
                    return;
                }
                var authentication = new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
                authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                SecurityContextHolder.getContext().setAuthentication(authentication);
            }
        }
        filterChain.doFilter(request, response);
    }
}
