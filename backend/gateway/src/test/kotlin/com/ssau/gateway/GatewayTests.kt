package com.ssau.gateway

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import reactor.core.publisher.Mono
import reactor.netty.http.server.HttpServer
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.net.http.WebSocketHandshakeException
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayTests {
    companion object {
        private val chatCalls = AtomicInteger()
        private val chat = HttpServer.create().host("127.0.0.1").port(0)
            .handle { request, response ->
                chatCalls.incrementAndGet()
                if (request.uri() == "/api/users/me") {
                    response.status(401)
                        .header("WWW-Authenticate", "Bearer")
                        .header("Content-Type", "application/problem+json")
                        .sendString(Mono.just("""{"status":401,"code":"authentication_required"}"""))
                } else {
                    val headers = request.requestHeaders()
                    response.header("Seen-Target", "${request.method()} ${request.uri()}")
                    for (name in listOf("Authorization", "Forwarded", "X-Forwarded-Proto",
                        "X-Forwarded-Host", "X-Forwarded-Port", "X-Forwarded-Prefix")) {
                        headers.get(name)?.let { response.header("Seen-$name", it) }
                    }
                    response.sendString(request.receive().asString())
                }
            }.bindNow()
        private val echo = HttpServer.create().host("127.0.0.1").port(0)
            .route { routes ->
                routes.ws("/ws/events") { input, output ->
                    val origin = input.headers().get("Origin")
                    output.sendString(input.receive().asString().map { "$origin $it" })
                }
            }.bindNow()

        @JvmStatic
        @DynamicPropertySource
        fun targets(properties: DynamicPropertyRegistry) {
            properties.add("gateway.chat-uri") { "http://127.0.0.1:${chat.port()}" }
            properties.add("gateway.events-uri") { "ws://127.0.0.1:${echo.port()}" }
        }

        @JvmStatic
        @AfterAll
        fun stop() {
            chat.disposeNow()
            echo.disposeNow()
        }
    }

    @LocalServerPort
    private var port: Int = 0
    private val client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()

    private fun http(path: String, configure: HttpRequest.Builder.() -> Unit = {}): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(5)).apply(configure).build()
        return client.send(request, HttpResponse.BodyHandlers.ofString())
    }

    @Test
    fun forwardsCommandOnceWithExternalAddress() {
        val before = chatCalls.get()
        val path = "/api/messages/chat/15?query=a%20b&limit=2"
        val body = """{"content":"Привет"}"""
        val response = http(path) {
            POST(HttpRequest.BodyPublishers.ofString(body))
            header("Content-Type", "application/json")
            header("Authorization", "Bearer test-only")
            header("Forwarded", "proto=http;host=invalid.test")
            header("X-Forwarded-Host", "invalid.test")
            header("X-Forwarded-Port", "81")
            header("X-Forwarded-Prefix", "/invalid")
            header("X-Forwarded-Proto", "https")
        }
        assertEquals(200, response.statusCode())
        assertEquals(before + 1, chatCalls.get())
        assertEquals(body, response.body())
        fun seen(name: String) = response.headers().firstValue("Seen-$name").orElse(null)
        assertEquals("POST $path", seen("Target"))
        assertEquals("Bearer test-only", seen("Authorization"))
        assertEquals("https", seen("X-Forwarded-Proto"))
        assertEquals("127.0.0.1:$port", seen("X-Forwarded-Host"))
        assertEquals("$port", seen("X-Forwarded-Port"))
        assertNull(seen("Forwarded"))
        assertNull(seen("X-Forwarded-Prefix"))
    }

    @Test
    fun preservesChatErrorsAndOpenApi() {
        val response = http("/api/users/me")
        assertEquals(401, response.statusCode())
        assertEquals("Bearer", response.headers().firstValue("WWW-Authenticate").orElseThrow())
        assertEquals("application/problem+json", response.headers().firstValue("Content-Type").orElseThrow())
        assertEquals("""{"status":401,"code":"authentication_required"}""", response.body())
        assertEquals(200, http("/v3/api-docs").statusCode())
        assertEquals(200, http("/actuator/health/readiness").statusCode())
        assertEquals(200, http("/actuator/health/liveness").statusCode())
    }

    private fun handshake(path: String, proto: String = "wss", origin: String? = "https://chat.localhost:8443",
                          listener: WebSocket.Listener = object : WebSocket.Listener {}) =
        client.newWebSocketBuilder().apply { origin?.let { header("Origin", it) } }
            .header("X-Forwarded-Proto", proto)
            .buildAsync(URI("ws://127.0.0.1:$port$path"), listener).get(5, TimeUnit.SECONDS)

    @Test
    fun rejectsUpgradesBeforeConnectingToChat() {
        val before = chatCalls.get()
        for (path in listOf("/api", "/api/users/me", "/v3/api-docs", "/v3/api-docs/config",
            "/ws/events?probe=1", "/ws/events/", "/ws/events/extra", "/ws/info")) {
            val failure = assertThrows(ExecutionException::class.java) { handshake(path) }
            assertEquals(404, (failure.cause as WebSocketHandshakeException).response.statusCode(), path)
        }
        for (proto in listOf("ws", "https", "wss, ws")) {
            val failure = assertThrows(ExecutionException::class.java) { handshake("/ws/events", proto) }
            assertEquals(404, (failure.cause as WebSocketHandshakeException).response.statusCode())
        }
        val foreign = assertThrows(ExecutionException::class.java) {
            handshake("/ws/events", origin = "https://invalid.test")
        }
        assertEquals(404, (foreign.cause as WebSocketHandshakeException).response.statusCode())
        assertEquals(404, http("/ws/events").statusCode())
        assertEquals(before, chatCalls.get())
    }

    @Test
    fun relaysFramesOnExactPath() {
        checkRelay(null)
        checkRelay("https://chat.localhost:8443")
    }

    private fun checkRelay(origin: String?) {
        val reply = CompletableFuture<String>()
        val connection = handshake("/ws/events", origin = origin, listener = object : WebSocket.Listener {
            override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletableFuture<*>? {
                reply.complete(data.toString())
                return null
            }
        })
        try {
            connection.sendText("gateway-test", true).get(5, TimeUnit.SECONDS)
            assertEquals("https://chat.localhost:8443 gateway-test", reply.get(5, TimeUnit.SECONDS))
        } finally {
            connection.sendClose(WebSocket.NORMAL_CLOSURE, "done")
        }
    }
}
