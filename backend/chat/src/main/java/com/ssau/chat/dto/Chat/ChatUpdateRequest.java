package com.ssau.chat.dto.Chat;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;

@Getter
@Schema(description = "Запрос для обновления информации о чате")
public class ChatUpdateRequest {
    @Schema(description = "Новое название чата", example = "Обновленный чат")
    @Setter
    private String name;

    @Schema(types = {"string", "null"}, description = "Без поля описание сохраняется, null очищает описание", example = "Чат для обсуждения актуальных вопросов")
    private String description;

    @Getter(AccessLevel.NONE)
    @JsonIgnore
    private boolean descriptionPresent;

    public void setDescription(String description) {
        this.description = description;
        this.descriptionPresent = true;
    }

    public boolean hasDescription() {
        return descriptionPresent;
    }
}
