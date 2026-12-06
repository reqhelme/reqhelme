package io.github.reqhelme.client.http;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Immutable media type ({@code type/subtype;param=value}). Type, subtype and parameter names are case-insensitive. */
public final class MediaType {

    public static final String PARAM_CHARSET = "charset";
    public static final String PARAM_BOUNDARY = "boundary";

    public static final MediaType ALL = new MediaType("*", "*");
    public static final MediaType APPLICATION_JSON = new MediaType("application", "json");
    public static final MediaType APPLICATION_NDJSON = new MediaType("application", "x-ndjson");
    public static final MediaType APPLICATION_OCTET_STREAM = new MediaType("application", "octet-stream");
    public static final MediaType APPLICATION_FORM_URLENCODED = new MediaType("application", "x-www-form-urlencoded");
    public static final MediaType APPLICATION_PROBLEM_JSON = new MediaType("application", "problem+json");
    public static final MediaType APPLICATION_XML = new MediaType("application", "xml");
    public static final MediaType MULTIPART_FORM_DATA = new MediaType("multipart", "form-data");
    public static final MediaType TEXT_PLAIN = new MediaType("text", "plain");
    public static final MediaType TEXT_HTML = new MediaType("text", "html");
    public static final MediaType TEXT_EVENT_STREAM = new MediaType("text", "event-stream");

    private final String type;
    private final String subtype;
    private final Map<String, String> parameters;

    public MediaType(String type, String subtype) {
        this(type, subtype, Map.of());
    }

    public MediaType(String type, String subtype, Map<String, String> parameters) {
        if (!HttpHeaders.isToken(type) || !HttpHeaders.isToken(subtype)) {
            throw new IllegalArgumentException("Invalid media type: " + type + "/" + subtype);
        }
        this.type = type.toLowerCase(Locale.ROOT);
        this.subtype = subtype.toLowerCase(Locale.ROOT);
        Map<String, String> params = new LinkedHashMap<>();
        parameters.forEach((k, v) -> {
            if (!HttpHeaders.isToken(k)) {
                throw new IllegalArgumentException("Invalid media type parameter: " + k);
            }
            HttpHeaders.validateValue(v);
            params.put(k.toLowerCase(Locale.ROOT), v);
        });
        this.parameters = Collections.unmodifiableMap(params);
    }

    /** Parses a single media type. */
    public static MediaType parse(String value) {
        Objects.requireNonNull(value, "value");
        String[] parts = value.split(";");
        String full = parts[0].trim();
        if ("*".equals(full)) {
            full = "*/*";
        }
        int slash = full.indexOf('/');
        if (slash <= 0 || slash == full.length() - 1) {
            throw new IllegalArgumentException("Invalid media type: " + value);
        }
        Map<String, String> params = new LinkedHashMap<>();
        for (int i = 1; i < parts.length; i++) {
            String param = parts[i].trim();
            if (param.isEmpty()) {
                continue;
            }
            int eq = param.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("Invalid media type parameter in: " + value);
            }
            String paramValue = param.substring(eq + 1).trim();
            if (paramValue.length() >= 2 && paramValue.startsWith("\"") && paramValue.endsWith("\"")) {
                paramValue = paramValue.substring(1, paramValue.length() - 1);
            }
            params.put(param.substring(0, eq).trim(), paramValue);
        }
        return new MediaType(full.substring(0, slash).trim(), full.substring(slash + 1).trim(), params);
    }

    /** Parses a comma-separated list (e.g. an Accept header). Quoted commas are not supported. */
    public static List<MediaType> parseList(String value) {
        List<MediaType> result = new ArrayList<>();
        for (String token : value.split(",")) {
            if (!token.isBlank()) {
                result.add(parse(token.trim()));
            }
        }
        return result;
    }

    public static String toString(List<MediaType> mediaTypes) {
        StringBuilder sb = new StringBuilder();
        for (MediaType mediaType : mediaTypes) {
            if (!sb.isEmpty()) {
                sb.append(", ");
            }
            sb.append(mediaType);
        }
        return sb.toString();
    }

    public String type() {
        return type;
    }

    public String subtype() {
        return subtype;
    }

    public Map<String, String> parameters() {
        return parameters;
    }

    public String parameter(String name) {
        return parameters.get(name.toLowerCase(Locale.ROOT));
    }

    /** The charset parameter, or {@code null}. */
    public Charset charset() {
        String charset = parameter(PARAM_CHARSET);
        return charset == null ? null : Charset.forName(charset);
    }

    public MediaType withParameter(String name, String value) {
        Map<String, String> params = new LinkedHashMap<>(parameters);
        params.put(name, value);
        return new MediaType(type, subtype, params);
    }

    public MediaType withCharset(Charset charset) {
        return withParameter(PARAM_CHARSET, charset.name());
    }

    /** Type and subtype only, without parameters. */
    public MediaType withoutParameters() {
        return parameters.isEmpty() ? this : new MediaType(type, subtype);
    }

    public boolean isWildcardType() {
        return "*".equals(type);
    }

    public boolean isWildcardSubtype() {
        return "*".equals(subtype) || subtype.startsWith("*+");
    }

    /** Structured syntax suffix ({@code json} for {@code application/problem+json}), or {@code null}. */
    public String suffix() {
        int plus = subtype.lastIndexOf('+');
        return plus >= 0 && plus < subtype.length() - 1 ? subtype.substring(plus + 1) : null;
    }

    /** Whether this media type (possibly a wildcard) includes {@code other}. */
    public boolean includes(MediaType other) {
        if (other == null) {
            return false;
        }
        if (isWildcardType()) {
            return true;
        }
        if (!type.equals(other.type)) {
            return false;
        }
        if (subtype.equals(other.subtype) || "*".equals(subtype)) {
            return true;
        }
        if (subtype.startsWith("*+")) {
            String suffix = subtype.substring(2);
            return suffix.equals(other.suffix()) || suffix.equals(other.subtype);
        }
        return false;
    }

    /** Symmetric compatibility check honoring wildcards and structured suffixes. */
    public boolean isCompatibleWith(MediaType other) {
        return other != null && (includes(other) || other.includes(this));
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof MediaType m && type.equals(m.type) && subtype.equals(m.subtype)
                && parameters.equals(m.parameters));
    }

    @Override
    public int hashCode() {
        return Objects.hash(type, subtype, parameters);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(type).append('/').append(subtype);
        parameters.forEach((k, v) -> {
            sb.append(';').append(k).append('=');
            if (HttpHeaders.isToken(v)) {
                sb.append(v);
            } else {
                sb.append('"').append(v.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
            }
        });
        return sb.toString();
    }
}
