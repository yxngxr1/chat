package com.ssau.chat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

final class StompProbe implements WebSocket.Listener, AutoCloseable {
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private final WebSocket ws;
    private final StringBuilder buffer = new StringBuilder();
    private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
    private final CountDownLatch closed = new CountDownLatch(1);

    StompProbe(int port, String token) {
        ws = CLIENT.newWebSocketBuilder().subprotocols("v12.stomp")
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/websocket"), this).join();
        send("CONNECT\naccept-version:1.2\nhost:localhost\nAuthorization:Bearer " + token + "\n\n");
    }

    void send(String frame) {
        ws.sendText(frame + "\0", true).join();
    }

    void subscribe(long id) throws InterruptedException {
        assertThat(read()).startsWith("CONNECTED");
        send("SUBSCRIBE\nid:messages\ndestination:/user/" + id + "/queue/messages\n\n");
    }

    void publish(long chat, long fake) {
        send("SEND\ndestination:/app/chat\ncontent-type:application/json\n\n" +
                """
                {"chatId":%d,"senderId":%d,"content":"from socket"}
                """.formatted(chat, fake));
    }

    String read() throws InterruptedException {
        return frames.poll(5, TimeUnit.SECONDS);
    }

    void expectClosed() throws InterruptedException {
        assertThat(closed.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(frames).noneMatch(frame -> frame.startsWith("MESSAGE") || frame.startsWith("CONNECTED"));
    }

    @Override
    public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
        buffer.append(data);
        if (last) {
            frames.add(buffer.toString());
            buffer.setLength(0);
        }
        socket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket socket, int code, String reason) {
        closed.countDown();
        return null;
    }

    @Override
    public void close() {
        ws.abort();
    }
}
