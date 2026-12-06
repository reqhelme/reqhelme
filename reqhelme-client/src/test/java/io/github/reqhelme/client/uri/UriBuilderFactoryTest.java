package io.github.reqhelme.client.uri;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UriBuilderFactoryTest {

    private final DefaultUriBuilderFactory factory =
            new DefaultUriBuilderFactory("https://api.example.com/v1/", Map.of("tenant", "acme"));

    @Test
    void joinsBaseUrlAndRelativeTemplate() {
        assertThat(factory.expand("/customers/{id}", 42))
                .isEqualTo(URI.create("https://api.example.com/v1/customers/42"));
        assertThat(factory.expand("orders", new Object[0]))
                .isEqualTo(URI.create("https://api.example.com/v1/orders"));
    }

    @Test
    void absoluteTemplateIgnoresBaseUrl() {
        assertThat(factory.expand("http://other.test/x/{id}", 1)).isEqualTo(URI.create("http://other.test/x/1"));
    }

    @Test
    void variableValuesAreStrictlyEncoded() {
        URI uri = factory.expand("/search/{q}", "a/b?c&d=e#f g");
        assertThat(uri.getRawPath()).isEqualTo("/v1/search/a%2Fb%3Fc%26d%3De%23f%20g");
    }

    @Test
    void defaultsResolveTheirOwnNamesAndPositionalFillTheRest() {
        assertThat(factory.expand("/{tenant}/users/{id}", 7))
                .isEqualTo(URI.create("https://api.example.com/v1/acme/users/7"));
    }

    @Test
    void namedVariables() {
        assertThat(factory.expand("/users/{id}/{part}", Map.of("id", 5, "part", "profile")))
                .isEqualTo(URI.create("https://api.example.com/v1/users/5/profile"));
    }

    @Test
    void missingVariableFails() {
        assertThatThrownBy(() -> factory.expand("/users/{id}")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void builderEncodesQueryValuesAndSegments() {
        URI uri = factory.uriString("/files").pathSegment("a b/c").queryParam("q", "x&y=z")
                .queryParam("flag").fragment("top").build();
        assertThat(uri.toString()).isEqualTo("https://api.example.com/v1/files/a%20b%2Fc?q=x%26y%3Dz&flag#top");
    }

    @Test
    void builderQueryTemplatesAreExpanded() {
        URI uri = factory.builder().path("/items").queryParam("page", "{page}").build(Map.of("page", 3));
        assertThat(uri.toString()).isEqualTo("https://api.example.com/v1/items?page=3");
    }

    @Test
    void relativeUriObjectIsResolvedAgainstBase() {
        assertThat(factory.resolve(URI.create("/ping"))).isEqualTo(URI.create("https://api.example.com/v1/ping"));
        assertThat(factory.resolve(URI.create("http://x.test/a"))).isEqualTo(URI.create("http://x.test/a"));
    }

    @Test
    void relativeBaseUrlIsRejected() {
        assertThatThrownBy(() -> new DefaultUriBuilderFactory("/relative", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
