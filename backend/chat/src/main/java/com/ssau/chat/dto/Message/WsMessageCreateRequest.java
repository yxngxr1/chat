package com.ssau.chat.dto.Message;

import com.ssau.chat.entity.MessageContent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class WsMessageCreateRequest {

    @NotNull(message = "Chat ID is required")
    private Long chatId;

    @NotNull(message = "Sender ID is required")
    private Long senderId;

    @Schema(description = "Непустой текст, до 10 000 единиц UTF-16. Пробелы по краям сохраняются.",
            pattern = "\\S", example = "Привет, как дела?")
    @NotBlank(message = "Введите текст сообщения")
    @Size(min = 1, max = MessageContent.MAX_LENGTH, message = "Допустимо до {max} единиц UTF-16")
    private String content;
}
