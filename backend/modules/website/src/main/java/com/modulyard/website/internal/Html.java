package com.modulyard.website.internal;

import java.util.Collection;
import java.util.stream.Collectors;
import org.springframework.web.util.HtmlUtils;

/**
 * A piece of a page that is safe to show. The only way to put a value into one is a {} in {@link #of}, which escapes it. So text
 * from people cannot become markup, even by mistake.
 */
final class Html {

    static final Html NONE = new Html("");

    private final String text;

    private Html(String text) { this.text = text; }

    /** @param template written in the code, never made from data; each {} takes the next value */
    static Html of(String template, Object... values) {
        var out = new StringBuilder();
        int from = 0;
        for (var value : values) {
            int at = template.indexOf("{}", from);
            if (at < 0) throw new IllegalArgumentException("More values than places in: " + template);
            out.append(template, from, at).append(safe(value));
            from = at + 2;
        }
        if (template.indexOf("{}", from) >= 0) throw new IllegalArgumentException("Fewer values than places in: " + template);
        return new Html(out.append(template.substring(from)).toString());
    }

    private static String safe(Object value) {
        return switch (value) {
            case null -> "";
            case Html html -> html.text;
            case Collection<?> many -> many.stream().map(Html::safe).collect(Collectors.joining());
            default -> HtmlUtils.htmlEscape(value.toString(), "UTF-8");
        };
    }

    /** The template only when the value is there. */
    static Html when(Object value, String template, Object... values) {
        return value == null || Boolean.FALSE.equals(value) || value instanceof String s && s.isBlank() ? NONE : of(template, values.length == 0 && template.contains("{}") ? new Object[] {value} : values);
    }

    static Html join(Html... parts) {
        var out = new StringBuilder();
        for (var part : parts) out.append(part.text);
        return new Html(out.toString());
    }

    boolean empty() { return text.isEmpty(); }

    @Override public String toString() { return text; }
}
