package com.ssau.chat.entity;

/** Length is measured in UTF-16 code units, as in String.length() and the web client. */
public record MessageContent(String value) {
    public static final int MAX_LENGTH = 10_000;

    public MessageContent {
        if (value == null || value.length() > MAX_LENGTH || value.codePoints().allMatch(MessageContent::blank)) {
            throw new Invalid();
        }
    }

    private static boolean blank(int c) {
        // Also reject non-breaking spaces and the byte order mark, as String.trim() does in JS.
        return c <= ' ' || Character.isWhitespace(c) || Character.isSpaceChar(c) || c == 0xFEFF;
    }

    public static final class Invalid extends IllegalArgumentException {
        private Invalid() {
            super("Нужен непустой текст длиной до " + MAX_LENGTH + " единиц UTF-16");
        }
    }
}
