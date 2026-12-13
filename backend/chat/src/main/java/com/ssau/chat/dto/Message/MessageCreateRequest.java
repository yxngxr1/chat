package com.ssau.chat.dto.Message;

import com.ssau.chat.entity.MessageContent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "Запрос на создание нового сообщения в чате")
public class MessageCreateRequest {

    @Schema(description = "Непустой текст, до 10 000 единиц UTF-16. Пробелы по краям сохраняются.",
            pattern = "\\S", example = "Привет, как дела?")
    @NotBlank(message = "Введите текст сообщения")
    @Size(min = 1, max = MessageContent.MAX_LENGTH, message = "Допустимо до {max} единиц UTF-16")
    private String content;
}
