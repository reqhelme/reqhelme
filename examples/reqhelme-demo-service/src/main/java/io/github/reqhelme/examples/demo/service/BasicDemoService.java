package io.github.reqhelme.examples.demo.service;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.RequestTemplate;
import io.github.reqhelme.client.convert.FormData;
import io.github.reqhelme.client.convert.MultipartData;
import io.github.reqhelme.client.convert.TypeRef;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.MediaType;
import io.github.reqhelme.client.http.ResponseEntity;
import io.github.reqhelme.examples.demo.dto.Customer;
import io.github.reqhelme.examples.demo.dto.DemoResult;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Basic HTTP with the named "customers" client and the general client. */
@Service
public class BasicDemoService {

    private static final TypeRef<List<Customer>> CUSTOMER_LIST = new TypeRef<>() {
    };
    private static final TypeRef<Map<String, Object>> JSON_OBJECT = new TypeRef<>() {
    };
    private static final String TENANT_HEADER = "X-Tenant";

    private final ReqHelmeClient customers;
    private final ReqHelmeClient general;
    private final String downstreamUrl;
    /** Reusable, immutable request settings; each use creates an independent request. */
    private final RequestTemplate tenantRequests;

    public BasicDemoService(@Qualifier("customers") ReqHelmeClient customers, ReqHelmeClient general,
                            @Value("${external.downstream.base-url}") String downstreamUrl) {
        this.customers = customers;
        this.general = general;
        this.downstreamUrl = downstreamUrl;
        this.tenantRequests = customers.template().header(TENANT_HEADER, "acme").timeout(Duration.ofSeconds(2));
    }

    public DemoResult getCustomer(long id) {
        long start = System.nanoTime();
        Customer customer = customers.get().uri("/customers/{id}", id).retrieve().body(Customer.class);
        return DemoResult.of("BASIC-001", start, customer, "URI variable, JSON into a record");
    }

    public DemoResult listCustomers(String tier) {
        long start = System.nanoTime();
        List<Customer> list = customers.get().uri(b -> b.path("/customers").queryParam("tier", tier).build())
                .retrieve().body(CUSTOMER_LIST);
        return DemoResult.of("BASIC-002", start, list, "query parameter, generic List<Customer>");
    }

    public DemoResult createCustomer(String name) {
        long start = System.nanoTime();
        ResponseEntity<Customer> created = customers.post().uri("/customers")
                .body(new Customer(0, name, "bronze")).retrieve().toEntity(Customer.class);
        return DemoResult.of("BASIC-003", start, Map.of("status", created.status().value(),
                "location", String.valueOf(created.headers().getFirst(HttpHeaders.LOCATION)), "body", created.body()),
                "POST with a JSON body, full ResponseEntity");
    }

    public DemoResult patchCustomer(long id, String tier) {
        long start = System.nanoTime();
        Customer patched = customers.patch().uri("/customers/{id}", id).body(Map.of("tier", tier)).retrieve()
                .body(Customer.class);
        return DemoResult.of("BASIC-004", start, patched, "PATCH with a map body");
    }

    public DemoResult deleteCustomer(long id) {
        long start = System.nanoTime();
        ResponseEntity<Void> deleted = customers.delete().uri("/customers/{id}", id).retrieve()
                .onStatus(status -> status.value() == 404, (request, response) -> { })
                .toBodilessEntity();
        return DemoResult.of("BASIC-005", start, deleted.status().value(), "DELETE; 404 accepted as already gone");
    }

    public DemoResult echoWithHeadersAndCookies() {
        long start = System.nanoTime();
        Map<String, Object> echo = tenantRequests.get().uri("/echo?source=demo").cookie("session", "local")
                .retrieve().body(JSON_OBJECT);
        return DemoResult.of("BASIC-006", start, echo, "template header, cookie, query string; X-Client from YAML");
    }

    /** Absolute URL with the general client, as for a dynamic destination. */
    public DemoResult absoluteUrl() {
        long start = System.nanoTime();
        Map<String, Object> echo = general.get().uri(downstreamUrl + "/echo").retrieve().body(JSON_OBJECT);
        return DemoResult.of("BASIC-007", start, echo, "absolute URL on the general client");
    }

    public DemoResult binaryAndXml() {
        long start = System.nanoTime();
        byte[] bytes = customers.get().uri("/binary?size=256").retrieve().body(byte[].class);
        String xml = customers.get().uri("/xml").accept(MediaType.APPLICATION_XML).retrieve().body(String.class);
        return DemoResult.of("BASIC-008", start, Map.of("binaryBytes", bytes.length, "xml", xml),
                "byte[] and text conversions");
    }

    public DemoResult uploadAndForm() {
        long start = System.nanoTime();
        Map<String, Object> upload = customers.post().uri("/files")
                .body(MultipartData.create()
                        .file("file", "report.txt", "quarterly numbers".getBytes(StandardCharsets.UTF_8),
                                MediaType.TEXT_PLAIN)
                        .part("description", "Q3"))
                .retrieve().body(JSON_OBJECT);
        Map<String, Object> form = customers.post().uri("/forms")
                .body(FormData.of("name", "Aysel").add("city", "Baku")).retrieve().body(JSON_OBJECT);
        return DemoResult.of("BASIC-009", start, Map.of("multipart", upload, "form", form),
                "multipart upload and url-encoded form");
    }

    public DemoResult async() {
        long start = System.nanoTime();
        CompletableFuture<Customer> first = customers.get().uri("/customers/1").retrieve().bodyAsync(Customer.class);
        CompletableFuture<Customer> second = customers.get().uri("/customers/2").retrieve().bodyAsync(Customer.class);
        return DemoResult.of("ASYNC-001", start, List.of(first.join(), second.join()),
                "two async calls on virtual threads; wall time close to one call");
    }
}
