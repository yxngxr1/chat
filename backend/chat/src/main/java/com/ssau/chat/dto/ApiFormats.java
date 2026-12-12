package com.ssau.chat.dto;

public final class ApiFormats {
    private ApiFormats() {}

    // Jackson serializes LocalDateTime without an offset. OpenAPI date-time requires one.
    public static final String LOCAL_DATE_TIME =
            "^[0-9]{4}-(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])T([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9]([.][0-9]{1,9})?$";
}
