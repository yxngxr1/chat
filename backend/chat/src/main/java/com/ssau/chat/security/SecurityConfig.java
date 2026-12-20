package com.ssau.chat.security;

import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import lombok.AllArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.DefaultCorsProcessor;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import com.ssau.chat.security.service.JwtService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;

import java.io.IOException;
import java.util.List;

import static com.ssau.chat.exceptions.HttpProblem.*;

@Configuration
@AllArgsConstructor
@SecurityScheme(
        name = "bearerAuth",
        type = SecuritySchemeType.HTTP,
        scheme = "bearer",
        bearerFormat = "JWT"
)
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true, securedEnabled = true, jsr250Enabled = true)
public class SecurityConfig {

    // BearerTokenAuthenticationFilter rethrows AuthenticationServiceException by default.
    private static final class VerificationUnavailable extends AuthenticationException {
        VerificationUnavailable(Throwable cause) {
            super("Authentication unavailable", cause);
        }
    }

    private final TokenVerifier verifier;
    private final ObjectProvider<JwtService> legacy;
    private final ClientOrigins origins;
    private final SecurityProblemWriter problems;

    @Bean
    public RequestRejectedHandler requestRejectedHandler() {
        return (request, response, error) -> problems.write(response, INVALID_REQUEST);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        var cors = new CorsFilter(corsConfigurationSource());
        cors.setCorsProcessor(new DefaultCorsProcessor() {
            @Override
            protected void rejectRequest(ServerHttpResponse response) throws IOException {
                problems.write(response, ACCESS_DENIED);
            }
        });
        AuthenticationEntryPoint failure = (req, res, ex) -> problems.write(res,
                ex instanceof VerificationUnavailable ? INTERNAL_ERROR : AUTHENTICATION_REQUIRED);
        var refresh = new AntPathRequestMatcher("/api/auth/refresh_token", "POST");
        var local = legacy.getIfAvailable();
        http.addFilterAt(cors, CorsFilter.class)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(failure)
                        .accessDeniedHandler((req, res, ex) -> problems.write(res, ACCESS_DENIED)))
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers("/swagger-ui/**", "/v3/api-docs/**", "/swagger-resources/*",
                            "/ws/**", "/", "/index.html", "/*.ico", "/*.js", "/*.css").permitAll();
                    if (local != null) {
                        auth.requestMatchers(HttpMethod.POST, "/api/auth/access_token", "/api/users").permitAll();
                    } else {
                        auth.requestMatchers(HttpMethod.POST, "/api/auth/**", "/api/users").denyAll();
                        auth.requestMatchers(HttpMethod.PUT, "/api/users").denyAll();
                    }
                    auth.anyRequest().authenticated();
                })
                .oauth2ResourceServer(resource -> resource.authenticationEntryPoint(failure)
                        .authenticationManagerResolver(request -> authentication -> {
                            String token = ((BearerTokenAuthenticationToken) authentication).getToken();
                            try {
                                var principal = local != null && refresh.matches(request)
                                        ? local.refresh(token) : verifier.access(token);
                                return principal.authentication();
                            } catch (BadJwtException ex) {
                                throw new InvalidBearerTokenException("Invalid credentials");
                            } catch (AuthenticationException ex) {
                                throw ex;
                            } catch (RuntimeException ex) {
                                throw new VerificationUnavailable(ex);
                            }
                        }));
        return http.build();
    }

    private CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(origins.allowed());
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "X-Requested-With"));
        configuration.setAllowCredentials(false);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        // SockJS sends credentialed /info and XHR requests, only for the explicit origins above.
        var sockJs = new CorsConfiguration(configuration);
        sockJs.setAllowCredentials(true);
        source.registerCorsConfiguration("/ws/**", sockJs);
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
