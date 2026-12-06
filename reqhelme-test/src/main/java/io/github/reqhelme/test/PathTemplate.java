package io.github.reqhelme.test;

import java.util.regex.Pattern;

/** Path matcher: {@code {name}} or {@code *} match one segment, everything else literally. */
final class PathTemplate {

    private final String template;
    private final Pattern pattern;

    private PathTemplate(String template, Pattern pattern) {
        this.template = template;
        this.pattern = pattern;
    }

    static PathTemplate parse(String template) {
        if (template == null || !template.startsWith("/")) {
            throw new IllegalArgumentException("Path templates must start with '/': " + template);
        }
        StringBuilder regex = new StringBuilder();
        for (String segment : template.substring(1).split("/", -1)) {
            regex.append('/');
            if (segment.equals("*") || (segment.startsWith("{") && segment.endsWith("}"))) {
                regex.append("[^/]+");
            } else {
                regex.append(Pattern.quote(segment));
            }
        }
        return new PathTemplate(template, Pattern.compile(regex.toString()));
    }

    boolean matches(String rawPath) {
        return rawPath != null && pattern.matcher(rawPath).matches();
    }

    @Override
    public String toString() {
        return template;
    }
}
