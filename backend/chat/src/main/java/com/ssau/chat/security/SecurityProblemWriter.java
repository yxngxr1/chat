package com.ssau.chat.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ssau.chat.exceptions.HttpProblem;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
@RequiredArgsConstructor
public class SecurityProblemWriter {
    private final ObjectMapper json;

    public void write(HttpServletResponse response, HttpProblem problem) throws IOException {
        write(new ServletServerHttpResponse(response), problem);
    }

    public void write(ServerHttpResponse response, HttpProblem problem) throws IOException {
        var entity = problem.response();
        response.setStatusCode(entity.getStatusCode());
        response.getHeaders().putAll(entity.getHeaders());
        json.writeValue(response.getBody(), entity.getBody());
    }
}
