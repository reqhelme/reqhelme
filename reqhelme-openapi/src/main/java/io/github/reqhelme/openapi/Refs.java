package io.github.reqhelme.openapi;

import java.util.Map;

/** Resolves local JSON pointers ({@code #/components/schemas/X}); anything else is rejected. */
final class Refs {

    static final String REF = "$ref";
    private static final String LOCAL_PREFIX = "#/";
    private static final int MAX_DEPTH = 32;

    private final Map<?, ?> root;

    Refs(Map<?, ?> root) {
        this.root = root;
    }

    Map<?, ?> resolveMap(Object node) {
        return OpenApiMock.map(resolve(node));
    }

    Object resolve(Object node) {
        Object current = node;
        for (int depth = 0; depth < MAX_DEPTH; depth++) {
            if (!(current instanceof Map<?, ?> map) || !(map.get(REF) instanceof String ref)) {
                return current;
            }
            current = pointer(ref);
        }
        throw new IllegalArgumentException("$ref chain too deep or circular");
    }

    private Object pointer(String ref) {
        if (!ref.startsWith(LOCAL_PREFIX)) {
            throw new IllegalArgumentException("Only local $refs are supported (remote and file references are not "
                    + "fetched): " + ref);
        }
        Object current = root;
        for (String token : ref.substring(LOCAL_PREFIX.length()).split("/")) {
            String key = token.replace("~1", "/").replace("~0", "~");
            current = current instanceof Map<?, ?> map ? map.get(key) : null;
            if (current == null) {
                throw new IllegalArgumentException("Unresolvable $ref: " + ref);
            }
        }
        return current;
    }
}
