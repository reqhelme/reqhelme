package io.github.reqhelme.client.http;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Case-insensitive, order-preserving, multi-value HTTP headers.
 *
 * <p>Names are validated as RFC 9110 tokens; values must not contain CR, LF or NUL (header
 * injection protection). Instances are mutable and not thread-safe; {@link #readOnly()} returns
 * an immutable snapshot suitable for sharing.
 */
public class HttpHeaders {

    public static final String ACCEPT = "Accept";
    public static final String ACCEPT_CHARSET = "Accept-Charset";
    public static final String AUTHORIZATION = "Authorization";
    public static final String CACHE_CONTROL = "Cache-Control";
    public static final String CONTENT_LENGTH = "Content-Length";
    public static final String CONTENT_TYPE = "Content-Type";
    public static final String COOKIE = "Cookie";
    public static final String ETAG = "ETag";
    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    public static final String IF_MODIFIED_SINCE = "If-Modified-Since";
    public static final String IF_NONE_MATCH = "If-None-Match";
    public static final String LAST_MODIFIED = "Last-Modified";
    public static final String LOCATION = "Location";
    public static final String PROXY_AUTHORIZATION = "Proxy-Authorization";
    public static final String RETRY_AFTER = "Retry-After";
    public static final String SET_COOKIE = "Set-Cookie";
    public static final String VARY = "Vary";

    /** Headers that carry credentials or session identity (lower case). */
    public static final Set<String> CREDENTIAL_HEADER_KEYS = Set.of(
            AUTHORIZATION.toLowerCase(Locale.ROOT), PROXY_AUTHORIZATION.toLowerCase(Locale.ROOT),
            COOKIE.toLowerCase(Locale.ROOT));

    private static final HttpHeaders EMPTY = new HttpHeaders().readOnly();

    private final Map<String, Entry> entries;

    public HttpHeaders() {
        this.entries = new LinkedHashMap<>(8);
    }

    private HttpHeaders(Map<String, Entry> entries) {
        this.entries = entries;
    }

    /** An empty immutable instance. */
    public static HttpHeaders empty() {
        return EMPTY;
    }

    /** Adds a value, keeping existing values. */
    public HttpHeaders add(String name, String value) {
        validateValue(value);
        entry(name).values.add(value);
        return this;
    }

    /** Adds all values. */
    public HttpHeaders addAll(String name, List<String> values) {
        Entry entry = entry(name);
        for (String value : values) {
            validateValue(value);
            entry.values.add(value);
        }
        return this;
    }

    /** Replaces all values of {@code name} with a single value. */
    public HttpHeaders set(String name, String value) {
        validateValue(value);
        Entry entry = entry(name);
        entry.values.clear();
        entry.values.add(value);
        return this;
    }

    /** Replaces all values of {@code name}. An empty list removes the header. */
    public HttpHeaders set(String name, List<String> values) {
        if (values.isEmpty()) {
            remove(name);
            return this;
        }
        values.forEach(HttpHeaders::validateValue);
        Entry entry = entry(name);
        entry.values.clear();
        entry.values.addAll(values);
        return this;
    }

    /** Copies all headers from {@code other}, replacing headers with the same name. */
    public HttpHeaders setAll(HttpHeaders other) {
        other.forEach(this::set);
        return this;
    }

    public HttpHeaders remove(String name) {
        entries.remove(key(name));
        return this;
    }

    public void clear() {
        entries.clear();
    }

    /** All values for {@code name} (unmodifiable, empty if absent). */
    public List<String> get(String name) {
        Entry entry = entries.get(key(name));
        return entry == null ? List.of() : Collections.unmodifiableList(entry.values);
    }

    /** First value or {@code null}. */
    public String getFirst(String name) {
        Entry entry = entries.get(key(name));
        return entry == null || entry.values.isEmpty() ? null : entry.values.getFirst();
    }

    public boolean contains(String name) {
        return entries.containsKey(key(name));
    }

    /** Header names in insertion order, with their original case. */
    public Set<String> names() {
        LinkedHashMap<String, Boolean> names = new LinkedHashMap<>();
        entries.values().forEach(e -> names.put(e.name, Boolean.TRUE));
        return Collections.unmodifiableSet(names.keySet());
    }

    public void forEach(BiConsumer<String, List<String>> action) {
        for (Entry entry : entries.values()) {
            action.accept(entry.name, Collections.unmodifiableList(entry.values));
        }
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public int size() {
        return entries.size();
    }

    public MediaType getContentType() {
        String value = getFirst(CONTENT_TYPE);
        return value == null ? null : MediaType.parse(value);
    }

    public HttpHeaders setContentType(MediaType mediaType) {
        if (mediaType == null) {
            return remove(CONTENT_TYPE);
        }
        return set(CONTENT_TYPE, mediaType.toString());
    }

    /** Content length, or {@code -1} if absent or invalid. */
    public long getContentLength() {
        String value = getFirst(CONTENT_LENGTH);
        if (value == null) {
            return -1L;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    public HttpHeaders setAccept(List<MediaType> mediaTypes) {
        return set(ACCEPT, MediaType.toString(mediaTypes));
    }

    public List<MediaType> getAccept() {
        List<MediaType> result = new ArrayList<>();
        for (String value : get(ACCEPT)) {
            result.addAll(MediaType.parseList(value));
        }
        return result;
    }

    /** Deep mutable copy. */
    public HttpHeaders copy() {
        HttpHeaders copy = new HttpHeaders();
        for (Entry entry : entries.values()) {
            Entry target = new Entry(entry.name);
            target.values.addAll(entry.values);
            copy.entries.put(key(entry.name), target);
        }
        return copy;
    }

    /** Immutable snapshot. Returns {@code this} if already read-only. */
    public HttpHeaders readOnly() {
        if (this instanceof ReadOnly) {
            return this;
        }
        Map<String, Entry> snapshot = new LinkedHashMap<>(Math.max(4, entries.size() * 2));
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            Entry target = new Entry(e.getValue().name);
            target.values.addAll(e.getValue().values);
            snapshot.put(e.getKey(), target);
        }
        return new ReadOnly(snapshot);
    }

    /** RFC 9110 token check. */
    public static boolean isToken(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || "!#$%&'*+-.^_`|~".indexOf(c) >= 0;
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    static void validateValue(String value) {
        Objects.requireNonNull(value, "header value");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\r' || c == '\n' || c == '\0') {
                throw new IllegalArgumentException("Header value contains a forbidden control character");
            }
        }
    }

    private Entry entry(String name) {
        if (!isToken(name)) {
            throw new IllegalArgumentException("Invalid header name: " + name);
        }
        return entries.computeIfAbsent(key(name), k -> new Entry(name));
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof HttpHeaders other) || other.entries.size() != entries.size()) {
            return false;
        }
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            Entry theirs = other.entries.get(e.getKey());
            if (theirs == null || !theirs.values.equals(e.getValue().values)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int hashCode() {
        int h = 0;
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            h += e.getKey().hashCode() ^ e.getValue().values.hashCode();
        }
        return h;
    }

    /** Header names only; values are omitted because they may contain secrets. */
    @Override
    public String toString() {
        return "HttpHeaders" + names();
    }

    private static final class Entry {
        final String name;
        final List<String> values = new ArrayList<>(1);

        Entry(String name) {
            this.name = name;
        }
    }

    private static final class ReadOnly extends HttpHeaders {
        ReadOnly(Map<String, Entry> entries) {
            super(entries);
        }

        @Override
        public HttpHeaders add(String name, String value) {
            throw unsupported();
        }

        @Override
        public HttpHeaders addAll(String name, List<String> values) {
            throw unsupported();
        }

        @Override
        public HttpHeaders set(String name, String value) {
            throw unsupported();
        }

        @Override
        public HttpHeaders set(String name, List<String> values) {
            throw unsupported();
        }

        @Override
        public HttpHeaders setAll(HttpHeaders other) {
            throw unsupported();
        }

        @Override
        public HttpHeaders remove(String name) {
            throw unsupported();
        }

        @Override
        public void clear() {
            throw unsupported();
        }

        private static UnsupportedOperationException unsupported() {
            return new UnsupportedOperationException("Headers are read-only");
        }
    }
}
