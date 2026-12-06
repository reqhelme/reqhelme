package io.github.reqhelme.openapi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Picks or generates a response body. Order: explicit {@code example}, first entry of
 * {@code examples}, schema {@code example}, then a deterministic value built from the schema.
 */
final class Examples {

    private static final String CONTENT = "content";
    private static final String EXAMPLE = "example";
    private static final String EXAMPLES = "examples";
    private static final String VALUE = "value";
    private static final String SCHEMA = "schema";
    private static final String TYPE = "type";
    private static final String PROPERTIES = "properties";
    private static final String ITEMS = "items";
    private static final String ENUM = "enum";
    private static final String DEFAULT = "default";
    private static final String FORMAT = "format";
    private static final String ALL_OF = "allOf";
    private static final String ONE_OF = "oneOf";
    private static final String ANY_OF = "anyOf";
    private static final String JSON_SUFFIX = "json";
    private static final int MAX_DEPTH = 8;

    private Examples() {
    }

    static Object forResponse(Map<?, ?> response, Refs refs, boolean swagger2) {
        if (swagger2) {
            Map<?, ?> examples = OpenApiMock.map(response.get(EXAMPLES));
            for (Map.Entry<?, ?> entry : examples.entrySet()) {
                if (String.valueOf(entry.getKey()).contains(JSON_SUFFIX)) {
                    return entry.getValue();
                }
            }
            Object schema = response.get(SCHEMA);
            return schema == null ? null : fromSchema(schema, refs, 0);
        }
        Map<?, ?> content = OpenApiMock.map(response.get(CONTENT));
        Map<?, ?> media = null;
        for (Map.Entry<?, ?> entry : content.entrySet()) {
            if (String.valueOf(entry.getKey()).contains(JSON_SUFFIX)) {
                media = refs.resolveMap(entry.getValue());
                break;
            }
        }
        if (media == null) {
            return null;
        }
        if (media.containsKey(EXAMPLE)) {
            return media.get(EXAMPLE);
        }
        Map<?, ?> examples = OpenApiMock.map(media.get(EXAMPLES));
        if (!examples.isEmpty()) {
            Map<?, ?> first = refs.resolveMap(examples.values().iterator().next());
            return first.get(VALUE);
        }
        Object schema = media.get(SCHEMA);
        return schema == null ? null : fromSchema(schema, refs, 0);
    }

    /** Deterministic value for a schema: examples, defaults and enums first, then type placeholders. */
    static Object fromSchema(Object rawSchema, Refs refs, int depth) {
        Map<?, ?> schema = refs.resolveMap(rawSchema);
        if (depth > MAX_DEPTH) {
            return null;
        }
        if (schema.containsKey(EXAMPLE)) {
            return schema.get(EXAMPLE);
        }
        if (schema.containsKey(DEFAULT)) {
            return schema.get(DEFAULT);
        }
        List<Object> enumValues = OpenApiMock.list(schema.get(ENUM));
        if (!enumValues.isEmpty()) {
            return enumValues.getFirst();
        }
        List<Object> allOf = OpenApiMock.list(schema.get(ALL_OF));
        if (!allOf.isEmpty()) {
            Map<String, Object> merged = new LinkedHashMap<>();
            for (Object part : allOf) {
                if (fromSchema(part, refs, depth + 1) instanceof Map<?, ?> partValue) {
                    partValue.forEach((k, v) -> merged.put(String.valueOf(k), v));
                }
            }
            return merged;
        }
        for (String alternative : List.of(ONE_OF, ANY_OF)) {
            List<Object> options = OpenApiMock.list(schema.get(alternative));
            if (!options.isEmpty()) {
                return fromSchema(options.getFirst(), refs, depth + 1);
            }
        }
        String type = schema.get(TYPE) instanceof String t ? t
                : schema.containsKey(PROPERTIES) ? SchemaType.OBJECT : SchemaType.STRING;
        return switch (type) {
            case SchemaType.OBJECT -> {
                Map<String, Object> object = new LinkedHashMap<>();
                OpenApiMock.map(schema.get(PROPERTIES)).forEach((name, property) ->
                        object.put(String.valueOf(name), fromSchema(property, refs, depth + 1)));
                yield object;
            }
            case SchemaType.ARRAY -> {
                List<Object> array = new ArrayList<>();
                Object item = fromSchema(schema.get(ITEMS), refs, depth + 1);
                if (item != null) {
                    array.add(item);
                }
                yield array;
            }
            case SchemaType.INTEGER -> 0;
            case SchemaType.NUMBER -> 0.0;
            case SchemaType.BOOLEAN -> false;
            default -> SchemaType.placeholder(schema.get(FORMAT));
        };
    }

    /** JSON Schema type names and string placeholders by format. */
    static final class SchemaType {
        static final String OBJECT = "object";
        static final String ARRAY = "array";
        static final String INTEGER = "integer";
        static final String NUMBER = "number";
        static final String BOOLEAN = "boolean";
        static final String STRING = "string";

        private static final Map<String, String> FORMAT_PLACEHOLDERS = Map.of(
                "date", "2026-01-01",
                "date-time", "2026-01-01T00:00:00Z",
                "uuid", "00000000-0000-0000-0000-000000000000",
                "email", "user@example.com",
                "uri", "https://example.com");

        private SchemaType() {
        }

        static String placeholder(Object format) {
            return format instanceof String f ? FORMAT_PLACEHOLDERS.getOrDefault(f, STRING) : STRING;
        }
    }
}
