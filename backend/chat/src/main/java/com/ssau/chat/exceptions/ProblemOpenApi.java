package com.ssau.chat.exceptions;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Set;

import static com.ssau.chat.exceptions.HttpProblem.*;
import static org.springframework.http.HttpHeaders.WWW_AUTHENTICATE;
import static org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE;

@Configuration
public class ProblemOpenApi {
    private static final Set<String> CHECKS_ACCESS = Set.of(
            "getAllChats", "getChatById", "updateChat", "deleteChat", "joinUserInChat", "leaveUserFromChat",
            "sendMessage", "getAllMessagesByChatId", "getMessagesBefore", "updateMessage", "deleteMessage",
            "getUsersByChatId", "deleteUser", "markRead", "receipts");
    private static final Set<String> LOOKS_UP_RESOURCE = Set.of(
            "getChatById", "createChat", "updateChat", "deleteChat", "joinUserInChat", "leaveUserFromChat",
            "sendMessage", "updateMessage", "deleteMessage", "getMe", "getUserById", "updateUser",
            "deleteUser", "deleteUser_1", "markRead");

    @Bean
    OpenApiCustomizer problemResponses() {
        return api -> {
            for (HttpProblem problem : HttpProblem.values()) {
                register(api.getComponents(), problem);
            }
            api.getPaths().values().forEach(path -> path.readOperations().forEach(op -> {
                // Firewall and Bearer checks precede authorization, even on public routes.
                add(op, INVALID_REQUEST);
                add(op, AUTHENTICATION_REQUIRED);
                add(op, INTERNAL_ERROR);
                String id = op.getOperationId();
                if (id.equals("login")) add(op, INVALID_CREDENTIALS);
                if (CHECKS_ACCESS.contains(id)) add(op, ACCESS_DENIED);
                if (LOOKS_UP_RESOURCE.contains(id)) add(op, NOT_FOUND);
            }));
        };
    }

    private void register(Components components, HttpProblem problem) {
        var body = problem.body();
        var schema = new ObjectSchema();
        schema.addProperty("type", new StringSchema()._enum(List.of(body.type())));
        schema.addProperty("title", new StringSchema().minLength(1));
        schema.addProperty("status", new IntegerSchema()._enum(List.of(body.status())));
        schema.addProperty("code", new StringSchema()._enum(List.of(body.code())));
        schema.setRequired(List.of("type", "title", "status", "code"));
        schema.setAdditionalProperties(false);
        components.addSchemas(body.code(), schema);
        var media = new MediaType().schema(new Schema<>().$ref("#/components/schemas/" + body.code()));
        var response = new ApiResponse().description(body.title())
                .content(new Content().addMediaType(APPLICATION_PROBLEM_JSON_VALUE, media));
        if (problem == AUTHENTICATION_REQUIRED) {
            response.addHeaderObject(WWW_AUTHENTICATE, new Header().required(true)
                    .schema(new StringSchema()._enum(List.of("Bearer"))));
        }
        components.addResponses(body.code(), response);
    }

    private void add(Operation operation, HttpProblem problem) {
        operation.getResponses().addApiResponse(Integer.toString(problem.body().status()),
                new ApiResponse().$ref("#/components/responses/" + problem.body().code()));
    }
}
