package io.github.reqhelme.client.convert;

import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.MediaType;

import java.io.InputStream;
import java.lang.reflect.Type;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Parts of a {@code multipart/form-data} body. Part values may be {@code String}, {@code byte[]},
 * {@link Path} (streamed from disk), {@link InputStream} (non-repeatable) or any object that a
 * registered converter can write (e.g. JSON).
 *
 * <pre>{@code
 * MultipartData form = MultipartData.create()
 *     .part("description", "Invoice")
 *     .file("file", Path.of("invoice.pdf"), MediaType.parse("application/pdf"))
 *     .part("meta", metadata, MediaType.APPLICATION_JSON);
 * }</pre>
 */
public final class MultipartData {

    /** One part. {@code filename} and {@code contentType} are optional. */
    public record Part(String name, Object value, Type type, String filename, MediaType contentType,
                       HttpHeaders headers) {
        public Part {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(value, "value");
            headers = headers == null ? HttpHeaders.empty() : headers.readOnly();
        }
    }

    private final List<Part> parts = new ArrayList<>();

    public static MultipartData create() {
        return new MultipartData();
    }

    public MultipartData part(String name, Object value) {
        return add(new Part(name, value, value.getClass(), null, null, null));
    }

    public MultipartData part(String name, Object value, MediaType contentType) {
        return add(new Part(name, value, value.getClass(), null, contentType, null));
    }

    public <T> MultipartData part(String name, T value, TypeRef<T> type, MediaType contentType) {
        return add(new Part(name, value, type.getType(), null, contentType, null));
    }

    public MultipartData file(String name, Path file, MediaType contentType) {
        Path fileName = file.getFileName();
        return add(new Part(name, file, Path.class, fileName == null ? name : fileName.toString(), contentType, null));
    }

    public MultipartData file(String name, String filename, Object content, MediaType contentType) {
        return add(new Part(name, content, content.getClass(), filename, contentType, null));
    }

    public MultipartData add(Part part) {
        parts.add(Objects.requireNonNull(part, "part"));
        return this;
    }

    public List<Part> parts() {
        return Collections.unmodifiableList(parts);
    }

    /** Whether every part can be sent more than once. */
    public boolean isRepeatable() {
        return parts.stream().noneMatch(p -> p.value() instanceof InputStream);
    }

    @Override
    public String toString() {
        return "MultipartData" + parts.stream().map(Part::name).toList();
    }
}
