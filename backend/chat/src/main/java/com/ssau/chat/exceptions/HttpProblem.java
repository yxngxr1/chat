package com.ssau.chat.exceptions;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.Locale;

public enum HttpProblem {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "Некорректный запрос"),
    AUTHENTICATION_REQUIRED(HttpStatus.UNAUTHORIZED, "Требуется вход"),
    INVALID_CREDENTIALS(HttpStatus.FORBIDDEN, "Неверное имя пользователя или пароль"),
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "Нет доступа"),
    NOT_FOUND(HttpStatus.NOT_FOUND, "Ресурс не найден"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Внутренняя ошибка сервера");

    public record Body(String type, String title, int status, String code) {}

    private final Body body;

    HttpProblem(HttpStatus status, String title) {
        String code = name().toLowerCase(Locale.ROOT);
        body = new Body("/problems/" + code, title, status.value(), code);
    }

    public Body body() {
        return body;
    }

    public ResponseEntity<Body> response() {
        var builder = ResponseEntity.status(body.status()).contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (this == AUTHENTICATION_REQUIRED) {
            builder.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return builder.body(body);
    }
}
