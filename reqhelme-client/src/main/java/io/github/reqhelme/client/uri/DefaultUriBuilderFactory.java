package io.github.reqhelme.client.uri;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Default {@link UriBuilderFactory}: optional base URL (may contain variables resolved from the
 * defaults), default URI variables, and "template and values" encoding (see {@link UriTemplate}).
 */
public final class DefaultUriBuilderFactory implements UriBuilderFactory {

    private static final Pattern ABSOLUTE = Pattern.compile("^([A-Za-z][A-Za-z0-9+.\\-]*|\\{[^}]+})://.*", Pattern.DOTALL);

    private final String baseUrl;
    private final Map<String, Object> defaultVariables;

    public DefaultUriBuilderFactory() {
        this(null, Map.of());
    }

    public DefaultUriBuilderFactory(String baseUrl, Map<String, ?> defaultVariables) {
        if (baseUrl != null && !ABSOLUTE.matcher(baseUrl).matches()) {
            throw new IllegalArgumentException("Base URL must be absolute (scheme://...): " + baseUrl);
        }
        this.baseUrl = baseUrl;
        this.defaultVariables = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(defaultVariables));
    }

    public String baseUrl() {
        return baseUrl;
    }

    public Map<String, Object> defaultVariables() {
        return defaultVariables;
    }

    /** A copy with a different base URL. */
    public DefaultUriBuilderFactory withBaseUrl(String newBaseUrl) {
        return new DefaultUriBuilderFactory(newBaseUrl, defaultVariables);
    }

    /** A copy with different default variables. */
    public DefaultUriBuilderFactory withDefaultVariables(Map<String, ?> variables) {
        return new DefaultUriBuilderFactory(baseUrl, variables);
    }

    @Override
    public UriBuilder uriString(String uriTemplate) {
        return new Builder(join(uriTemplate == null ? "" : uriTemplate));
    }

    @Override
    public UriBuilder builder() {
        return uriString("");
    }

    @Override
    public URI expand(String uriTemplate, Object... uriVariables) {
        return uriString(uriTemplate).build(uriVariables);
    }

    @Override
    public URI expand(String uriTemplate, Map<String, ?> uriVariables) {
        return uriString(uriTemplate).build(uriVariables);
    }

    @Override
    public URI resolve(URI uri) {
        if (uri.isAbsolute() || baseUrl == null) {
            return uri;
        }
        String base = UriTemplate.expand(baseUrl,
                UriTemplate.namedResolver(Map.of(), defaultVariables, Map.of()));
        return URI.create(joinRaw(base, uri.toString()));
    }

    private String join(String template) {
        if (baseUrl == null || ABSOLUTE.matcher(template).matches()) {
            return template;
        }
        return joinRaw(baseUrl, template);
    }

    private static String joinRaw(String base, String relative) {
        if (relative.isEmpty()) {
            return base;
        }
        String trimmedBase = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        if (relative.startsWith("/") || relative.startsWith("?") || relative.startsWith("#")) {
            return trimmedBase + relative;
        }
        return trimmedBase + '/' + relative;
    }

    /** Builder state; values added through the API become synthetic, strictly encoded variables. */
    private final class Builder implements UriBuilder {
        private static final String SYNTHETIC_PREFIX = "__reqhelme_";

        private final StringBuilder path;
        private final String initialQuery;
        private final Map<String, List<String>> queryParams = new LinkedHashMap<>();
        private final Map<String, Object> synthetic = new LinkedHashMap<>();
        private String fragment;

        Builder(String template) {
            int hash = UriTemplate.indexOfOutsideVariables(template, '#', 0);
            String beforeFragment = template;
            if (hash >= 0) {
                fragment = template.substring(hash + 1);
                beforeFragment = template.substring(0, hash);
            }
            int question = UriTemplate.indexOfOutsideVariables(beforeFragment, '?', 0);
            if (question >= 0) {
                path = new StringBuilder(beforeFragment.substring(0, question));
                String query = beforeFragment.substring(question + 1);
                initialQuery = query.isEmpty() ? null : query;
            } else {
                path = new StringBuilder(beforeFragment);
                initialQuery = null;
            }
        }

        @Override
        public UriBuilder path(String pathTemplate) {
            if (pathTemplate == null || pathTemplate.isEmpty()) {
                return this;
            }
            boolean endsWithSlash = !path.isEmpty() && path.charAt(path.length() - 1) == '/';
            if (endsWithSlash && pathTemplate.startsWith("/")) {
                path.append(pathTemplate, 1, pathTemplate.length());
            } else {
                path.append(pathTemplate);
            }
            return this;
        }

        @Override
        public UriBuilder pathSegment(String... segments) {
            for (String segment : segments) {
                if (path.isEmpty() || path.charAt(path.length() - 1) != '/') {
                    path.append('/');
                }
                path.append(templateOrSynthetic(segment));
            }
            return this;
        }

        @Override
        public UriBuilder queryParam(String name, Object... values) {
            List<String> list = queryParams.computeIfAbsent(name, k -> new ArrayList<>(1));
            if (values == null || values.length == 0) {
                list.add(null);
            } else {
                for (Object value : values) {
                    list.add(templateOrSynthetic(value));
                }
            }
            return this;
        }

        @Override
        public UriBuilder queryParam(String name, Collection<?> values) {
            return queryParam(name, values == null ? new Object[0] : values.toArray());
        }

        @Override
        public UriBuilder queryParamIfPresent(String name, Optional<?> value) {
            value.ifPresent(v -> {
                if (v instanceof Collection<?> collection) {
                    queryParam(name, collection);
                } else {
                    queryParam(name, v);
                }
            });
            return this;
        }

        @Override
        public UriBuilder replaceQueryParam(String name, Object... values) {
            queryParams.remove(name);
            if (values != null && values.length > 0) {
                queryParam(name, values);
            }
            return this;
        }

        @Override
        public UriBuilder fragment(String newFragment) {
            this.fragment = newFragment;
            return this;
        }

        @Override
        public URI build(Object... uriVariables) {
            return URI.create(UriTemplate.expand(template(),
                    UriTemplate.positionalResolver(uriVariables, defaultVariables, synthetic)));
        }

        @Override
        public URI build(Map<String, ?> uriVariables) {
            return URI.create(UriTemplate.expand(template(),
                    UriTemplate.namedResolver(uriVariables, defaultVariables, synthetic)));
        }

        private String template() {
            StringBuilder sb = new StringBuilder(path);
            boolean first = true;
            if (initialQuery != null) {
                sb.append('?').append(initialQuery);
                first = false;
            }
            for (Map.Entry<String, List<String>> param : queryParams.entrySet()) {
                String name = templateOrSynthetic(param.getKey());
                for (String value : param.getValue()) {
                    sb.append(first ? '?' : '&').append(name);
                    first = false;
                    if (value != null) {
                        sb.append('=').append(value);
                    }
                }
            }
            if (fragment != null) {
                sb.append('#').append(fragment);
            }
            return sb.toString();
        }

        /** Templates are kept as-is; plain values become synthetic variables so they are strictly encoded. */
        private String templateOrSynthetic(Object value) {
            String text = value == null ? "" : value.toString();
            if (value instanceof String s && UriTemplate.hasVariables(s)) {
                return s;
            }
            String key = SYNTHETIC_PREFIX + synthetic.size();
            synthetic.put(key, text);
            return '{' + key + '}';
        }
    }
}
