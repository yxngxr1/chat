package com.ssau.chat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@org.springframework.test.context.ActiveProfiles("legacy-auth")
@SpringBootTest
class ChatApplicationTests extends PostgresTest {

    @Test
    void contextLoads() {
    }

}
