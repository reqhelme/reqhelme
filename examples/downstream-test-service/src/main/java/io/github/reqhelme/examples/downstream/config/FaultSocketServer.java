package io.github.reqhelme.examples.downstream.config;

import io.github.reqhelme.examples.downstream.service.ScenarioState;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * Raw TCP faults that an HTTP framework cannot produce: the connection is accepted, the request
 * line is read, and the socket is closed with an RST (no response at all). Listens on loopback only.
 * A port of 0 picks a free port (used by the end-to-end tests).
 */
@Component
public class FaultSocketServer implements SmartLifecycle {

    static final String COUNTER = "faults.connection-reset";
    private static final int REQUEST_BYTES_TO_READ = 16;

    private final int configuredPort;
    private final ScenarioState state;
    private volatile ServerSocket socket;
    private volatile boolean running;

    public FaultSocketServer(@Value("${downstream.fault-port:8082}") int port, ScenarioState state) {
        this.configuredPort = port;
        this.state = state;
    }

    /** The port actually bound. */
    public int port() {
        return socket == null ? configuredPort : socket.getLocalPort();
    }

    @Override
    public void start() {
        try {
            socket = new ServerSocket(configuredPort, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new IllegalStateException("Fault socket server could not bind port " + configuredPort, e);
        }
        running = true;
        Thread.ofVirtual().name("fault-socket").start(this::accept);
    }

    private void accept() {
        while (running) {
            try {
                Socket client = socket.accept();
                Thread.ofVirtual().start(() -> reset(client));
            } catch (IOException e) {
                if (running) {
                    continue;
                }
                return;
            }
        }
    }

    private void reset(Socket client) {
        state.hit(COUNTER);
        try (client) {
            InputStream in = client.getInputStream();
            in.readNBytes(REQUEST_BYTES_TO_READ);
            client.setSoLinger(true, 0);
        } catch (IOException ignored) {
            // the point is to break the connection
        }
    }

    @Override
    public void stop() {
        running = false;
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
            // shutting down
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
