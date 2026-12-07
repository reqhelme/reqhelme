package io.github.reqhelme.client.websocket;

import io.github.reqhelme.client.auth.Auth;
import io.github.reqhelme.client.stream.StreamFormatException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class WebSocketConnectorTest {

    private static final String ACCEPT_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int OP_TEXT = 1;
    private static final int OP_CLOSE = 8;

    private ServerSocket server;
    private final Map<String, String> handshakeHeaders = new ConcurrentHashMap<>();

    @BeforeEach
    void start() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread.ofVirtual().start(() -> {
            while (!server.isClosed()) {
                try {
                    Socket socket = server.accept();
                    Thread.ofVirtual().start(() -> serve(socket));
                } catch (IOException e) {
                    return;
                }
            }
        });
    }

    @AfterEach
    void stop() throws IOException {
        server.close();
    }

    private URI uri(String path) {
        return URI.create("ws://127.0.0.1:" + server.getLocalPort() + path);
    }

    /** Minimal RFC 6455 server: /echo echoes text, /silent never sends, /big sends a 4 KiB message. */
    private void serve(Socket socket) {
        try (socket; InputStream in = socket.getInputStream(); OutputStream out = socket.getOutputStream()) {
            String path = handshake(in, out);
            if (path.equals("/big")) {
                writeFrame(out, OP_TEXT, "x".repeat(4096).getBytes(StandardCharsets.UTF_8));
            }
            DataInputStream data = new DataInputStream(in);
            while (true) {
                int first = data.readUnsignedByte();
                int second = data.readUnsignedByte();
                int opcode = first & 0x0F;
                long length = second & 0x7F;
                if (length == 126) {
                    length = data.readUnsignedShort();
                } else if (length == 127) {
                    length = data.readLong();
                }
                byte[] mask = new byte[4];
                data.readFully(mask);
                byte[] payload = new byte[(int) length];
                data.readFully(payload);
                for (int i = 0; i < payload.length; i++) {
                    payload[i] ^= mask[i % 4];
                }
                if (opcode == OP_CLOSE) {
                    writeFrame(out, OP_CLOSE, payload);
                    return;
                }
                if (opcode == OP_TEXT && path.equals("/echo")) {
                    writeFrame(out, OP_TEXT, ("echo:" + new String(payload, StandardCharsets.UTF_8))
                            .getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (IOException ignored) {
            // client went away
        }
    }

    private String handshake(InputStream in, OutputStream out) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        while (!head.toString(StandardCharsets.ISO_8859_1).endsWith("\r\n\r\n")) {
            int b = in.read();
            if (b < 0) {
                throw new IOException("closed during handshake");
            }
            head.write(b);
        }
        List<String> lines = List.of(head.toString(StandardCharsets.ISO_8859_1).split("\r\n"));
        String path = lines.getFirst().split(" ")[1];
        String key = null;
        for (String line : lines.subList(1, lines.size())) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String value = line.substring(colon + 1).trim();
                handshakeHeaders.put(name, value);
                if (name.equals("sec-websocket-key")) {
                    key = value;
                }
            }
        }
        String accept;
        try {
            accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                    .digest((key + ACCEPT_GUID).getBytes(StandardCharsets.ISO_8859_1)));
        } catch (Exception e) {
            throw new IOException(e);
        }
        out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
        return path;
    }

    private static void writeFrame(OutputStream out, int opcode, byte[] payload) throws IOException {
        out.write(0x80 | opcode);
        if (payload.length < 126) {
            out.write(payload.length);
        } else {
            out.write(126);
            out.write(payload.length >>> 8);
            out.write(payload.length & 0xFF);
        }
        out.write(payload);
        out.flush();
    }

    static final class Recorder implements WebSocketHandler {
        final BlockingQueue<String> texts = new LinkedBlockingQueue<>();
        final List<Throwable> errors = new CopyOnWriteArrayList<>();
        final BlockingQueue<Integer> closes = new LinkedBlockingQueue<>();

        @Override
        public void onText(WebSocketSession session, String message) {
            texts.add(message);
        }

        @Override
        public void onError(WebSocketSession session, Throwable error) {
            errors.add(error);
        }

        @Override
        public void onClose(WebSocketSession session, int statusCode, String reason) {
            closes.add(statusCode);
        }
    }

    @Test
    void sendsAndReceivesWithCredentialsOnTheHandshake() throws Exception {
        Recorder recorder = new Recorder();
        WebSocketConnector connector = WebSocketConnector.builder()
                .auth(Auth.bearer("ws-token"))
                .headerProvider((destination, headers) -> headers.accept("X-Correlation-Id", "c-1"))
                .build();
        try (WebSocketSession session = connector.connect(uri("/echo"), recorder)) {
            session.sendText("hello");
            assertThat(recorder.texts.poll(5, TimeUnit.SECONDS)).isEqualTo("echo:hello");
        }
        assertThat(recorder.closes.poll(5, TimeUnit.SECONDS)).isEqualTo(WebSocketSession.NORMAL_CLOSURE);
        assertThat(handshakeHeaders).containsEntry("authorization", "Bearer ws-token")
                .containsEntry("x-correlation-id", "c-1");
    }

    @Test
    void idleSessionsAreClosedWithATimeout() throws Exception {
        Recorder recorder = new Recorder();
        WebSocketConnector connector = WebSocketConnector.builder().idleTimeout(Duration.ofMillis(200)).build();
        WebSocketSession session = connector.connect(uri("/silent"), recorder);
        assertThat(recorder.closes.poll(5, TimeUnit.SECONDS)).isNotNull();
        assertThat(recorder.errors).anySatisfy(e -> assertThat(e).isInstanceOfSatisfying(ReqHelmeTimeoutException.class,
                timeout -> assertThat(timeout.getKind()).isEqualTo(TimeoutKind.STREAM_IDLE)));
        assertThat(session.isOpen()).isFalse();
    }

    @Test
    void oversizedMessagesCloseTheSession() throws Exception {
        Recorder recorder = new Recorder();
        WebSocketConnector connector = WebSocketConnector.builder().maxMessageBytes(1024).build();
        connector.connect(uri("/big"), recorder);
        assertThat(recorder.closes.poll(5, TimeUnit.SECONDS)).isNotNull();
        assertThat(recorder.texts).isEmpty();
        assertThat(recorder.errors).anySatisfy(e -> assertThat(e).isInstanceOf(StreamFormatException.class));
    }
}
