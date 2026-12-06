package io.github.reqhelme.client.auth;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SimpleJsonTest {

    @Test
    void parsesNestedStructuresAndPaths() {
        Object json = SimpleJson.parse("""
                {"a": {"b": [ {"c": "x\\u0041\\n"}, 2.5, true, null ]}, "n": -12}
                """);
        assertThat(SimpleJson.path(json, "a.b[0].c")).isEqualTo("xA\n");
        assertThat(SimpleJson.path(json, "a.b[1]")).isEqualTo(2.5);
        assertThat(SimpleJson.path(json, "a.b[2]")).isEqualTo(Boolean.TRUE);
        assertThat(SimpleJson.path(json, "a.b[3]")).isNull();
        assertThat(SimpleJson.path(json, "n")).isEqualTo(-12L);
        assertThat(SimpleJson.path(json, "missing.path")).isNull();
        assertThat(json).isInstanceOf(Map.class);
        assertThat(SimpleJson.path(json, "a.b")).isInstanceOf(List.class);
    }

    @Test
    void rejectsMalformedInputWithoutEchoingIt() {
        assertThatThrownBy(() -> SimpleJson.parse("{\"token\":\"secret\""))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret"));
        assertThatThrownBy(() -> SimpleJson.parse("[1,]")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SimpleJson.parse("[".repeat(100) + "]".repeat(100)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
