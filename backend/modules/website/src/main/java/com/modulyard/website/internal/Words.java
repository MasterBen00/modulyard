package com.modulyard.website.internal;

import java.net.URI;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Text that people type for the website. */
final class Words {

    private static final Pattern MARKS = Pattern.compile("\\*\\*(.+?)\\*\\*|\\*(.+?)\\*|\\[([^\\]]+)]\\(([^)\\s]+)\\)");
    private static final Set<String> SCHEMES = Set.of("http", "https", "mailto", "tel");

    private Words() {}

    /** Letters and digits with dashes, for a web address. */
    static String address(String text) {
        var plain = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return plain.length() > 80 ? plain.substring(0, 80).replaceAll("-+$", "") : plain;
    }

    /** One clean line, or null. */
    static String line(String text, int most) {
        if (text == null) return null;
        var clean = text.replaceAll("[\\p{Cntrl}\\u2028\\u2029]+", " ").strip();
        return clean.isEmpty() ? null : clean.length() > most ? clean.substring(0, most) : clean;
    }

    static String text(String text, int most) {
        if (text == null) return null;
        var clean = text.replace("\r\n", "\n").replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "").strip();
        return clean.isEmpty() ? null : clean.length() > most ? clean.substring(0, most) : clean;
    }

    /** @return the link when it is safe, or null. "/about" means a page of this website. */
    static String link(String link) {
        var clean = line(link, 1000);
        if (clean == null) return null;
        if (clean.startsWith("#") && clean.matches("#[A-Za-z0-9-]*")) return clean;
        if (clean.startsWith("/")) return clean.startsWith("//") || clean.contains("\\") || clean.contains("..") ? null : clean;
        try {
            var uri = URI.create(clean);
            if (uri.getScheme() == null) return clean.matches("[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(/.*)?") ? "https://" + clean : null;
            return SCHEMES.contains(uri.getScheme().toLowerCase(Locale.ROOT)) ? clean : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** The first words, cut at a word. */
    static String start(String text, int most) {
        if (text == null) return null;
        var plain = text.replaceAll("\\[([^\\]]+)]\\([^)]*\\)", "$1").replaceAll("[*#]+", "").replaceAll("(?m)^- ", "").replaceAll("\\s+", " ").strip();
        if (plain.length() <= most) return plain;
        int space = plain.lastIndexOf(' ', most - 1);
        return plain.substring(0, space < most / 2 ? most - 1 : space) + "…";
    }

    /** Empty lines make paragraphs, "- " a list, "# " a heading, **bold**, *leaning* and [text](link). Nothing else becomes markup. */
    static Html rich(String text, String base) {
        if (text == null || text.isBlank()) return Html.NONE;
        var out = new ArrayList<Html>();
        for (var part : text.replace("\r\n", "\n").split("\n\\s*\n")) {
            var lines = part.strip().split("\n");
            var plain = new ArrayList<Html>();
            var items = new ArrayList<Html>();
            for (var line : lines) {
                if (line.startsWith("- ")) {
                    paragraph(out, plain);
                    items.add(Html.of("<li>{}</li>", inline(line.substring(2), base)));
                    continue;
                }
                list(out, items);
                if (line.startsWith("### ") || line.startsWith("## ") || line.startsWith("# ")) {
                    paragraph(out, plain);
                    int level = line.indexOf(' ');
                    out.add(level == 3 ? Html.of("<h3>{}</h3>", inline(line.substring(4), base)) : Html.of("<h2>{}</h2>", inline(line.substring(level + 1), base)));
                } else {
                    if (!plain.isEmpty()) plain.add(Html.of("<br>"));
                    plain.add(inline(line, base));
                }
            }
            paragraph(out, plain);
            list(out, items);
        }
        return Html.join(out.toArray(Html[]::new));
    }

    private static void paragraph(ArrayList<Html> out, ArrayList<Html> plain) {
        if (!plain.isEmpty()) out.add(Html.of("<p>{}</p>", plain));
        plain.clear();
    }

    private static void list(ArrayList<Html> out, ArrayList<Html> items) {
        if (!items.isEmpty()) out.add(Html.of("<ul>{}</ul>", items));
        items.clear();
    }

    private static Html inline(String text, String base) {
        var out = new ArrayList<Html>();
        var match = MARKS.matcher(text);
        int from = 0;
        while (match.find()) {
            out.add(Html.of("{}", text.substring(from, match.start())));
            if (match.group(1) != null) out.add(Html.of("<strong>{}</strong>", inline(match.group(1), base)));
            else if (match.group(2) != null) out.add(Html.of("<em>{}</em>", inline(match.group(2), base)));
            else {
                var link = link(match.group(4));
                out.add(link == null ? Html.of("{}", match.group(3)) : Html.of("<a href=\"{}\">{}</a>", inside(link, base), match.group(3)));
            }
            from = match.end();
        }
        return Html.of("{}{}", out, text.substring(from));
    }

    /** Puts the website's own address in front of a link to one of its pages. */
    static String inside(String link, String base) { return link != null && link.startsWith("/") ? base + (link.equals("/") ? "" : link) : link; }
}
