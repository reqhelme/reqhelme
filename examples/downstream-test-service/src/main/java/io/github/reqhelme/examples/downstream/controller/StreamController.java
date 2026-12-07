package io.github.reqhelme.examples.downstream.controller;

import io.github.reqhelme.examples.downstream.service.ScenarioState;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Server-sent events and NDJSON with configurable pacing, interruption and in-stream errors. */
@RestController
@RequestMapping("/stream")
public class StreamController {

    private static final String NDJSON = "application/x-ndjson";

    private final ScenarioState state;

    public StreamController(ScenarioState state) {
        this.state = state;
    }

    /**
     * {@code count} price events every {@code delayMs}; after {@code failAfter} events an
     * {@code error} event is sent, and with {@code cut=true} the connection just ends there instead.
     */
    @GetMapping("/sse")
    public ResponseEntity<StreamingResponseBody> sse(@RequestParam(defaultValue = "5") int count,
                                                     @RequestParam(defaultValue = "200") long delayMs,
                                                     @RequestParam(defaultValue = "0") long firstDelayMs,
                                                     @RequestParam(defaultValue = "-1") int failAfter,
                                                     @RequestParam(defaultValue = "false") boolean cut) {
        state.hit("stream.sse");
        StreamingResponseBody body = out -> {
            FaultController.sleep(firstDelayMs);
            write(out, ": stream open\n\n");
            for (int i = 1; i <= count; i++) {
                if (i - 1 == failAfter) {
                    if (cut) {
                        return;
                    }
                    write(out, "event: error\ndata: {\"code\":\"UPSTREAM_FAILURE\"}\n\n");
                    return;
                }
                write(out, "id: " + i + "\nevent: price\ndata: {\"seq\":" + i + ",\"usdAzn\":1.70}\n\n");
                FaultController.sleep(delayMs);
            }
        };
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).body(body);
    }

    @GetMapping("/ndjson")
    public ResponseEntity<StreamingResponseBody> ndjson(@RequestParam(defaultValue = "5") int count,
                                                        @RequestParam(defaultValue = "100") long delayMs) {
        state.hit("stream.ndjson");
        StreamingResponseBody body = out -> {
            for (int i = 1; i <= count; i++) {
                write(out, "{\"seq\":" + i + "}\n");
                FaultController.sleep(delayMs);
            }
        };
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(NDJSON)).body(body);
    }

    private static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
