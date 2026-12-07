package io.github.reqhelme.examples.downstream.controller;

import io.github.reqhelme.examples.downstream.dto.Customer;
import io.github.reqhelme.examples.downstream.service.ScenarioState;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicLong;

/** Basic HTTP: CRUD, query parameters, headers, cookies, conditional GET and different content types. */
@RestController
public class CustomerController {

    static final String COUNTER = "customers";
    private static final String ALWAYS_REVALIDATE = "max-age=0";
    private static final String TENANT_HEADER = "X-Tenant";
    private static final String REQUEST_ID_HEADER = "X-Request-Id";
    private static final String API_VERSION_HEADER = "API-Version";

    private final ScenarioState state;
    private final Map<Long, Customer> customers = new ConcurrentSkipListMap<>();
    private final Map<Long, Long> versions = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong(100);

    public CustomerController(ScenarioState state) {
        this.state = state;
        customers.put(1L, new Customer(1, "Aysel Mammadova", "gold"));
        customers.put(2L, new Customer(2, "Rauf Aliyev", "silver"));
        customers.put(3L, new Customer(3, "Leyla Huseynova", "bronze"));
    }

    @GetMapping("/customers")
    public List<Customer> list(@RequestParam(required = false) String tier) {
        state.hit(COUNTER);
        List<Customer> result = new ArrayList<>();
        for (Customer customer : customers.values()) {
            if (tier == null || tier.equals(customer.tier())) {
                result.add(customer);
            }
        }
        return result;
    }

    /** Supports {@code If-None-Match}: the ETag is the customer's version. */
    @GetMapping("/customers/{id}")
    public ResponseEntity<Customer> get(@PathVariable long id,
                                        @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String etag) {
        state.hit(COUNTER);
        Customer customer = customers.get(id);
        if (customer == null) {
            return ResponseEntity.notFound().build();
        }
        String current = "\"" + versions.getOrDefault(id, 1L) + "\"";
        if (current.equals(etag)) {
            state.hit(COUNTER + ".not-modified");
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(current).build();
        }
        return ResponseEntity.ok().eTag(current).header(HttpHeaders.CACHE_CONTROL, ALWAYS_REVALIDATE).body(customer);
    }

    @PostMapping("/customers")
    public ResponseEntity<Customer> create(@RequestBody Customer request) {
        state.hit(COUNTER);
        long id = ids.incrementAndGet();
        Customer created = new Customer(id, request.name(), request.tier());
        customers.put(id, created);
        return ResponseEntity.status(HttpStatus.CREATED).header(HttpHeaders.LOCATION, "/customers/" + id).body(created);
    }

    @PutMapping("/customers/{id}")
    public Customer replace(@PathVariable long id, @RequestBody Customer request) {
        state.hit(COUNTER);
        Customer replaced = new Customer(id, request.name(), request.tier());
        customers.put(id, replaced);
        versions.merge(id, 2L, (old, ignored) -> old + 1);
        return replaced;
    }

    @PatchMapping("/customers/{id}")
    public ResponseEntity<Customer> patch(@PathVariable long id, @RequestBody Map<String, String> changes) {
        state.hit(COUNTER);
        Customer current = customers.get(id);
        if (current == null) {
            return ResponseEntity.notFound().build();
        }
        Customer patched = new Customer(id, changes.getOrDefault("name", current.name()),
                changes.getOrDefault("tier", current.tier()));
        customers.put(id, patched);
        versions.merge(id, 2L, (old, ignored) -> old + 1);
        return ResponseEntity.ok(patched);
    }

    @DeleteMapping("/customers/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        state.hit(COUNTER);
        return customers.remove(id) == null ? ResponseEntity.notFound().build() : ResponseEntity.noContent().build();
    }

    /** Echoes method, query, selected headers and cookies so callers can see what was sent. */
    @RequestMapping("/echo")
    public Map<String, Object> echo(HttpServletRequest request) {
        state.hit("echo");
        Map<String, Object> echo = new LinkedHashMap<>();
        echo.put("method", request.getMethod());
        echo.put("query", request.getQueryString());
        echo.put("tenant", request.getHeader(TENANT_HEADER));
        echo.put("requestId", request.getHeader(REQUEST_ID_HEADER));
        echo.put("apiVersion", request.getHeader(API_VERSION_HEADER));
        echo.put("cookies", request.getHeader(HttpHeaders.COOKIE));
        echo.put("headers", Collections.list(request.getHeaderNames()));
        return echo;
    }

    @PostMapping(value = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> upload(@RequestParam("file") MultipartFile file,
                                      @RequestParam(value = "description", required = false) String description) {
        state.hit("files");
        return Map.of("name", String.valueOf(file.getOriginalFilename()), "size", file.getSize(),
                "description", String.valueOf(description));
    }

    @PostMapping(value = "/forms", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public Map<String, String> form(@RequestParam Map<String, String> fields) {
        state.hit("forms");
        return fields;
    }

    @GetMapping(value = "/binary", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public byte[] binary(@RequestParam(defaultValue = "1024") int size) {
        state.hit("binary");
        byte[] bytes = new byte[size];
        for (int i = 0; i < size; i++) {
            bytes[i] = (byte) i;
        }
        return bytes;
    }

    @GetMapping(value = "/xml", produces = MediaType.APPLICATION_XML_VALUE)
    public String xml() {
        state.hit("xml");
        return "<customer><id>1</id><name>Aysel Mammadova</name></customer>";
    }

    @GetMapping(value = "/vendor", produces = "application/vnd.example.customer+json")
    public Customer vendor() {
        state.hit("vendor");
        return customers.get(1L);
    }

    @GetMapping("/empty")
    public ResponseEntity<Void> empty() {
        state.hit("empty");
        return ResponseEntity.noContent().build();
    }
}
