package io.github.reqhelme.client.http;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MediaTypeAndHeadersTest {

    @Test
    void parsesParametersAndCharset() {
        MediaType type = MediaType.parse("Application/JSON; charset=\"utf-8\"");
        assertThat(type.type()).isEqualTo("application");
        assertThat(type.subtype()).isEqualTo("json");
        assertThat(type.charset()).isEqualTo(StandardCharsets.UTF_8);
    }

    @Test
    void structuredSuffixWildcardIncludesProblemJson() {
        MediaType anyJson = MediaType.parse("application/*+json");
        assertThat(anyJson.includes(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        assertThat(anyJson.includes(MediaType.APPLICATION_XML)).isFalse();
        assertThat(MediaType.ALL.includes(MediaType.TEXT_PLAIN)).isTrue();
    }

    @Test
    void headersAreCaseInsensitiveAndKeepOrder() {
        HttpHeaders headers = new HttpHeaders();
        headers.add("X-Trace", "a").add("x-trace", "b").set("Accept", "text/plain");
        assertThat(headers.get("X-TRACE")).containsExactly("a", "b");
        assertThat(headers.names()).containsExactly("X-Trace", "Accept");
    }

    @Test
    void rejectsHeaderInjection() {
        HttpHeaders headers = new HttpHeaders();
        assertThatThrownBy(() -> headers.set("X-Test", "a\r\nInjected: yes"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> headers.set("Bad Name", "a")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void readOnlyCopyIsIndependent() {
        HttpHeaders headers = new HttpHeaders().set("A", "1");
        HttpHeaders snapshot = headers.readOnly();
        headers.set("A", "2");
        assertThat(snapshot.getFirst("A")).isEqualTo("1");
        assertThatThrownBy(() -> snapshot.set("A", "3")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void toStringDoesNotLeakValues() {
        HttpHeaders headers = new HttpHeaders().set(HttpHeaders.AUTHORIZATION, "Bearer secret-token");
        assertThat(headers.toString()).doesNotContain("secret-token");
    }

    @Test
    void acceptRoundTrip() {
        HttpHeaders headers = new HttpHeaders().setAccept(List.of(MediaType.APPLICATION_JSON, MediaType.TEXT_PLAIN));
        assertThat(headers.getAccept()).containsExactly(MediaType.APPLICATION_JSON, MediaType.TEXT_PLAIN);
    }
}
