package com.ssau.chat.exceptions;

import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static com.ssau.chat.exceptions.HttpProblem.*;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {
    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentNotValidException.class,
            ServletRequestBindingException.class, TypeMismatchException.class, ConstraintViolationException.class,
            HandlerMethodValidationException.class, IllegalArgumentException.class})
    public ResponseEntity<Body> invalidRequest() {
        return INVALID_REQUEST.response();
    }

    @ExceptionHandler(InsufficientAuthenticationException.class)
    public ResponseEntity<Body> authenticationRequired() {
        return AUTHENTICATION_REQUIRED.response();
    }

    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<Body> invalidCredentials() {
        return INVALID_CREDENTIALS.response();
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Body> forbidden() {
        return ACCESS_DENIED.response();
    }

    @ExceptionHandler({EntityNotFoundException.class, NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<Body> missing() {
        return NOT_FOUND.response();
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Body> failed(Exception ex) {
        log.error("HTTP request failed: {}", ex.getClass().getSimpleName());
        return INTERNAL_ERROR.response();
    }
}
