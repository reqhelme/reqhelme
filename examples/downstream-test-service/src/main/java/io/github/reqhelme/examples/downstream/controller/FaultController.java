package io.github.reqhelme.examples.downstream.controller;

import io.github.reqhelme.examples.downstream.service.ScenarioState;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Latency and failure simulation. Every endpoint counts its calls under {@code faults.<name>}, so a
 * test can check how many attempts ReqHelme made.
 */
@RestController
@RequestMapping("/faults")
public class FaultController {

    private static final String PREFIX = "faults.";

    private final ScenarioState state;

    public FaultController(ScenarioState state) {
        this.state = state;
    }

    /** Answers after {@code ms} milliseconds (headers and body together). */
    @GetMapping("/delay")
    public Map<String, Object> delay(@RequestParam(defaultValue = "1000") long ms) {
        int call = state.hit(PREFIX + "delay");
        sleep(ms);
        return Map.of("delayedMs", ms, "call", call);
    }

    /** Any status; 429 and 503 carry {@code Retry-After} when {@code retryAfter} is given. */
    @GetMapping("/status/{code}")
    public ResponseEntity<Map<String, Object>> status(@PathVariable int code,
                                                      @RequestParam(required = false) Integer retryAfter) {
        state.hit(PREFIX + "status." + code);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(code);
        if (retryAfter != null) {
            response.header(HttpHeaders.RETRY_AFTER, retryAfter.toString());
        }
        return response.body(Map.of("status", code));
    }

    /**
     * Answers with the given statuses in order, then repeats the last one. A separate sequence per
     * {@code name}; reset with {@code POST /scenario/reset}.
     */
    @GetMapping("/sequence/{name}")
    public ResponseEntity<Map<String, Object>> sequence(@PathVariable String name,
                                                        @RequestParam(defaultValue = "503,503,200") String statuses) {
        int call = state.hit(PREFIX + "sequence." + name);
        List<Integer> codes = Arrays.stream(statuses.split(",")).map(String::trim).map(Integer::valueOf).toList();
        int status = codes.get(Math.min(call, codes.size()) - 1);
        return ResponseEntity.status(status).body(Map.of("call", call, "status", status));
    }

    /** The first call per {@code name} takes {@code ms}; later calls answer at once (hedging demo). */
    @GetMapping("/slow-first/{name}")
    public Map<String, Object> slowFirst(@PathVariable String name, @RequestParam(defaultValue = "2000") long ms) {
        int call = state.hit(PREFIX + "slow-first." + name);
        if (call == 1) {
            sleep(ms);
        }
        return Map.of("call", call);
    }

    /** Fails every second call with 503. */
    @GetMapping("/intermittent")
    public ResponseEntity<Map<String, Object>> intermittent() {
        int call = state.hit(PREFIX + "intermittent");
        return ResponseEntity.status(call % 2 == 1 ? 503 : 200).body(Map.of("call", call));
    }

    @GetMapping(value = "/invalid-json", produces = MediaType.APPLICATION_JSON_VALUE)
    public String invalidJson() {
        state.hit(PREFIX + "invalid-json");
        return "{\"id\": 1, \"name\": ";
    }

    @GetMapping(value = "/wrong-content-type", produces = MediaType.TEXT_HTML_VALUE)
    public String wrongContentType() {
        state.hit(PREFIX + "wrong-content-type");
        return "<html><body>maintenance</body></html>";
    }

    /** A body of {@code kb} kilobytes, for response size limits. */
    @GetMapping(value = "/large", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public StreamingResponseBody large(@RequestParam(defaultValue = "4096") int kb) {
        state.hit(PREFIX + "large");
        byte[] chunk = new byte[1024];
        return out -> {
            for (int i = 0; i < kb; i++) {
                out.write(chunk);
            }
        };
    }

    /** Headers immediately, then one byte every {@code intervalMs}: evades read-inactivity limits. */
    @GetMapping(value = "/trickle", produces = MediaType.TEXT_PLAIN_VALUE)
    public StreamingResponseBody trickle(@RequestParam(defaultValue = "50") int bytes,
                                         @RequestParam(defaultValue = "200") long intervalMs) {
        state.hit(PREFIX + "trickle");
        return out -> {
            for (int i = 0; i < bytes; i++) {
                out.write('.');
                out.flush();
                sleep(intervalMs);
            }
        };
    }

    /** Headers immediately, body after {@code ms}. */
    @GetMapping(value = "/delayed-body", produces = MediaType.TEXT_PLAIN_VALUE)
    public StreamingResponseBody delayedBody(@RequestParam(defaultValue = "1000") long ms) {
        state.hit(PREFIX + "delayed-body");
        return out -> {
            out.flush();
            sleep(ms);
            out.write("late body".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        };
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
