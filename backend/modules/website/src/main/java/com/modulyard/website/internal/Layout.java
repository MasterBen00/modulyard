package com.modulyard.website.internal;

import com.modulyard.website.internal.Sites.Link;
import com.modulyard.website.internal.Sites.Site;
import java.util.ArrayList;
import java.util.List;

/** What is around every page: the head, the menu and the foot. */
final class Layout {

    /**
     * @param description for search engines; @param path of the page itself, such as "/about"; @param hidden asks search engines to stay away
     * @param data for search engines, as JSON; @param basket how many things are in it, or -1 without a store
     */
    record Page(String title, String description, String path, String picture, boolean hidden, String data, int basket, boolean signedIn, Html body) {}

    private Layout() {}

    /** Black or white, whichever is easier to read on this colour. */
    static String on(String color) { return contrast(color, "#ffffff") >= 4.5 ? "#ffffff" : contrast(color, "#111111") >= contrast(color, "#ffffff") ? "#111111" : "#ffffff"; }

    /** The colour made darker until text in it can be read on white. */
    static String readable(String color) {
        int r = part(color, 1), g = part(color, 3), b = part(color, 5);
        while (contrast("#%02x%02x%02x".formatted(r, g, b), "#ffffff") < 4.5) {
            r = r * 92 / 100;
            g = g * 92 / 100;
            b = b * 92 / 100;
        }
        return "#%02x%02x%02x".formatted(r, g, b);
    }

    private static int part(String color, int from) { return Integer.parseInt(color.substring(from, from + 2), 16); }
    private static double light(int part) { double c = part / 255.0; return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4); }
    private static double light(String color) { return 0.2126 * light(part(color, 1)) + 0.7152 * light(part(color, 3)) + 0.0722 * light(part(color, 5)); }
    static double contrast(String a, String b) {
        double x = light(a), y = light(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    /** Only fixed words and a checked colour, so nothing from people ends up in the style. */
    static Html theme(Site site) {
        var font = switch (site.font()) {
            case "CLASSIC" -> "Georgia, 'Times New Roman', serif";
            case "FRIENDLY" -> "'Trebuchet MS', 'Segoe UI', Verdana, sans-serif";
            default -> "system-ui, -apple-system, 'Segoe UI', Roboto, sans-serif";
        };
        var round = switch (site.corners()) { case "SQUARE" -> "0px"; case "ROUND" -> "20px"; default -> "8px"; };
        // An escaped quote would break the style. These values hold no text from people.
        return Html.of(":root{--brand:" + colour(site.color()) + ";--on-brand:" + on(site.color()) + ";--ink-brand:" + readable(site.color()) + ";--round:" + round + ";--font:" + font + "}");
    }

    private static String colour(String color) {
        if (!color.matches("#[0-9a-f]{6}")) throw new IllegalArgumentException("Not a colour");
        return color;
    }

    /** @param pictures the address in front of a picture's id; @param nonce lets this page's own style through; @param url of the website, for search engines and shared links */
    static String page(Site site, Page page, String pictures, String nonce, String url, String style, String script) {
        var base = site.base();
        var home = page.path().isEmpty();
        var title = home && page.title().equals(site.name()) ? site.name() + (site.tagline() == null ? "" : " - " + site.tagline()) : page.title().equals(site.name()) ? site.name() : page.title() + " - " + site.name();
        var menu = new ArrayList<Html>();
        var links = new ArrayList<>(site.header());
        if (site.shop() && links.stream().noneMatch(l -> l.to().equals("/shop"))) links.addFirst(new Link("Shop", "/shop"));
        for (var link : links) menu.add(Html.of("<li><a href=\"{}\"{}>{}</a></li>", Words.inside(link.to(), base), link.to().equals(home ? "/" : page.path()) ? Html.of(" aria-current=\"page\"") : Html.NONE, link.title()));
        var logo = site.logo() == null ? Html.of("<span>{}</span>", site.name()) : Html.of("<img src=\"{}\" alt=\"{}\">", pictures + site.logo(), site.name());
        var tools = !site.shop() ? Html.NONE : Html.of("""
                <a class="tool" href="{}/account">{}</a><a class="tool" href="{}/basket">Basket{}</a>""", base, page.signedIn() ? "My account" : "Sign in", base, page.basket() > 0 ? Html.of(" <span class=\"count\">{}</span>", page.basket()) : Html.NONE);
        var foot = List.of(Html.when(site.place(), "<div>{}</div>", Words.rich(site.place(), base)), Html.when(site.phone(), "<p><a href=\"tel:{}\">{}</a></p>", site.phone() == null ? "" : site.phone().replaceAll("[^+0-9]", ""), site.phone()),
                Html.when(site.email(), "<p><a href=\"mailto:{}\">{}</a></p>", site.email(), site.email()), Html.when(site.hours(), "<div>{}</div>", Words.rich(site.hours(), base)));
        return Html.of("""
                <!DOCTYPE html>
                <html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>{}</title>{}{}
                <meta property="og:title" content="{}"><meta property="og:type" content="website"><meta property="og:site_name" content="{}">{}{}
                <link rel="stylesheet" href="{}"><style nonce="{}">{}</style>{}{}</head>
                <body><a class="skip" href="#main">Go to the content</a>
                <header class="top"><div class="wide"><a class="brand" href="{}">{}</a>
                <details class="menu"><summary>Menu</summary><nav aria-label="Main"><ul>{}</ul></nav></details><nav class="across" aria-label="Main"><ul>{}</ul></nav><div class="tools">{}</div></div></header>
                <main id="main">{}</main>
                <footer class="foot"><div class="wide"><div><strong>{}</strong>{}</div><div>{}</div><nav aria-label="Footer"><ul>{}<li><a href="{}/cookies">Cookies</a></li></ul></nav></div></footer></body></html>""",
                title, Html.when(page.description(), "<meta name=\"description\" content=\"{}\">"), page.hidden() ? Html.of("<meta name=\"robots\" content=\"noindex\">") : Html.of("<link rel=\"canonical\" href=\"{}\">", url + page.path()),
                page.title(), site.name(), Html.when(page.description(), "<meta property=\"og:description\" content=\"{}\">"), Html.when(page.picture(), "<meta property=\"og:image\" content=\"{}\">"),
                style, nonce, theme(site), Html.when(script, "<script defer src=\"{}\"></script>"), page.data() == null ? Html.NONE : data(page.data()),
                base, logo, menu, menu, tools, page.body(), site.name(), Html.when(site.footerText(), "<div>{}</div>", Words.rich(site.footerText(), base)), foot,
                site.footer().stream().map(l -> Html.of("<li><a href=\"{}\">{}</a></li>", Words.inside(l.to(), base), l.title())).toList(), base).toString();
    }

    /** JSON inside a script element. Without these signs it cannot end the element or start another. */
    private static Html data(String json) {
        return Html.of("<script type=\"application/ld+json\">" + json.replace("<", "\\u003c").replace(">", "\\u003e").replace("&", "\\u0026").replace("{}", "{ }") + "</script>");
    }
}
