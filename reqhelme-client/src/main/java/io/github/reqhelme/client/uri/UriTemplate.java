package io.github.reqhelme.client.uri;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * URI template expansion with "template and values" encoding (same default as Spring's
 * {@code DefaultUriBuilderFactory}): literal template text is encoded only where characters are
 * illegal in a URI (including {@code %}, so templates are not expected to be pre-encoded), while
 * expanded variable values are strictly encoded (everything except RFC 3986 unreserved characters),
 * so a value can never inject {@code /}, {@code ?}, {@code &}, {@code #} or {@code =}.
 *
 * <p>Variables are written as {@code {name}}; an optional {@code {name:regex}} suffix is accepted and
 * ignored. {@code null} values expand to an empty string.
 */
public final class UriTemplate {

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private UriTemplate() {
    }

    /**
     * Expands {@code template}.
     *
     * @param resolver returns the value for a variable name; must throw for unknown names
     */
    public static String expand(String template, Function<String, Object> resolver) {
        StringBuilder out = new StringBuilder(template.length() + 16);
        int i = 0;
        int length = template.length();
        while (i < length) {
            char c = template.charAt(i);
            if (c == '{') {
                int end = findClose(template, i);
                if (end < 0) {
                    throw new IllegalArgumentException("Unclosed URI template variable at index " + i);
                }
                String expression = template.substring(i + 1, end);
                int colon = expression.indexOf(':');
                String name = (colon >= 0 ? expression.substring(0, colon) : expression).trim();
                if (name.isEmpty()) {
                    throw new IllegalArgumentException("Empty URI template variable name at index " + i);
                }
                Object value = resolver.apply(name);
                encodeStrict(value == null ? "" : value.toString(), out);
                i = end + 1;
            } else {
                int codePoint = template.codePointAt(i);
                if (codePoint < 0x80 && isLiteralAllowed((char) codePoint)) {
                    out.append((char) codePoint);
                } else {
                    percentEncode(codePoint, out);
                }
                i += Character.charCount(codePoint);
            }
        }
        return out.toString();
    }

    /** Whether the template contains at least one variable. */
    public static boolean hasVariables(String template) {
        int open = template.indexOf('{');
        return open >= 0 && findClose(template, open) > open;
    }

    /** Strict encoding: only RFC 3986 unreserved characters are kept. */
    public static String encodeStrict(String value) {
        StringBuilder out = new StringBuilder(value.length() + 8);
        encodeStrict(value, out);
        return out.toString();
    }

    /**
     * Resolver for positional values. Names present in {@code defaults} use the default value;
     * other distinct names consume positional values in order of first appearance.
     */
    public static Function<String, Object> positionalResolver(Object[] values, Map<String, ?> defaults,
                                                              Map<String, ?> synthetic) {
        Map<String, Object> assigned = new HashMap<>();
        int[] index = {0};
        return name -> {
            if (synthetic.containsKey(name)) {
                return synthetic.get(name);
            }
            if (assigned.containsKey(name)) {
                return assigned.get(name);
            }
            Object value;
            if (defaults.containsKey(name)) {
                value = defaults.get(name);
            } else if (values != null && index[0] < values.length) {
                value = values[index[0]++];
            } else {
                throw new IllegalArgumentException("Not enough variable values available to expand '" + name + "'");
            }
            assigned.put(name, value);
            return value;
        };
    }

    /** Resolver for named values: explicit values first, then defaults. */
    public static Function<String, Object> namedResolver(Map<String, ?> values, Map<String, ?> defaults,
                                                         Map<String, ?> synthetic) {
        return name -> {
            if (synthetic.containsKey(name)) {
                return synthetic.get(name);
            }
            if (values != null && values.containsKey(name)) {
                return values.get(name);
            }
            if (defaults.containsKey(name)) {
                return defaults.get(name);
            }
            throw new IllegalArgumentException("Map has no value for '" + name + "'");
        };
    }

    static int findClose(String template, int open) {
        int depth = 0;
        for (int j = open; j < template.length(); j++) {
            char c = template.charAt(j);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return j;
                }
            }
        }
        return -1;
    }

    /** Index of {@code ch} outside of {@code {...}} variables, or -1. */
    static int indexOfOutsideVariables(String template, char ch, int from) {
        int depth = 0;
        for (int j = from; j < template.length(); j++) {
            char c = template.charAt(j);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth = Math.max(0, depth - 1);
            } else if (c == ch && depth == 0) {
                return j;
            }
        }
        return -1;
    }

    private static boolean isUnreserved(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                || c == '-' || c == '.' || c == '_' || c == '~';
    }

    private static boolean isLiteralAllowed(char c) {
        return isUnreserved(c) || ":/?#[]@!$&'()*+,;=".indexOf(c) >= 0;
    }

    private static void encodeStrict(String value, StringBuilder out) {
        int i = 0;
        while (i < value.length()) {
            int codePoint = value.codePointAt(i);
            if (codePoint < 0x80 && isUnreserved((char) codePoint)) {
                out.append((char) codePoint);
            } else {
                percentEncode(codePoint, out);
            }
            i += Character.charCount(codePoint);
        }
    }

    private static void percentEncode(int codePoint, StringBuilder out) {
        byte[] bytes = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8);
        for (byte b : bytes) {
            out.append('%').append(HEX[(b >> 4) & 0xF]).append(HEX[b & 0xF]);
        }
    }
}
