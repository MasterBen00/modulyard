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

    /** What the store has, for the top of every page. @param search what somebody is looking for now, or null */
    record Aisles(List<Shop.Category> categories, String search) {}

    private static final Html FIND = Html.of("<svg viewBox=\"0 0 24 24\" aria-hidden=\"true\"><circle cx=\"11\" cy=\"11\" r=\"7\"/><path d=\"m20 20-4-4\"/></svg>"), PERSON = Html.of("<svg viewBox=\"0 0 24 24\" aria-hidden=\"true\"><circle cx=\"12\" cy=\"8\" r=\"4\"/><path d=\"M4 21c1-5 4-7 8-7s7 2 8 7\"/></svg>"),
            BAG = Html.of("<svg viewBox=\"0 0 24 24\" aria-hidden=\"true\"><path d=\"M5 8h14l1 13H4L5 8Z\"/><path d=\"M9 10V7a3 3 0 0 1 6 0v3\"/></svg>");
    /** More of them would fill the screen. The shop page shows all. */
    private static final int TOP = 24, UNDER = 8;

    private Layout() {}

    /** The categories, those inside others below them. Without scripts it opens like any other fold. */
    private static Html aisles(List<Shop.Category> all, String base) {
        var ids = all.stream().map(Shop.Category::id).collect(java.util.stream.Collectors.toSet());
        var top = all.stream().filter(c -> c.parent() == null || !ids.contains(c.parent())).toList();
        if (top.isEmpty()) return Html.NONE;
        return Html.of("<ul class=\"aisles\">{}</ul>{}", top.stream().limit(TOP).map(c -> {
            var under = all.stream().filter(x -> c.id().equals(x.parent())).toList();
            return Html.of("<li><a class=\"first\" href=\"{}/shop/{}\">{}</a>{}</li>", base, c.address(), c.name(), under.isEmpty() ? Html.NONE : Html.of("<ul>{}{}</ul>", under.stream().limit(UNDER).map(x -> Html.of("<li><a href=\"{}/shop/{}\">{}</a></li>", base, x.address(), x.name())).toList(),
                    under.size() > UNDER ? Html.of("<li><a href=\"{}/shop/{}\">All in {}</a></li>", base, c.address(), c.name()) : Html.NONE));
        }).toList(), Html.of("<p class=\"every\"><a href=\"{}/shop\">See every product</a></p>", base));
    }

    /** Black or white, whichever is easier to read on this colour. */
    static String on(String color) { return contrast(color, "#ffffff") >= 4.5 ? "#ffffff" : contrast(color, "#111111") >= contrast(color, "#ffffff") ? "#111111" : "#ffffff"; }

    /** The colour made darker until text in it can be read on this paper. */
    static String readable(String color, String paper) {
        int r = part(color, 1), g = part(color, 3), b = part(color, 5);
        while (contrast("#%02x%02x%02x".formatted(r, g, b), paper) < 4.5) {
            r = r * 92 / 100;
            g = g * 92 / 100;
            b = b * 92 / 100;
        }
        return "#%02x%02x%02x".formatted(r, g, b);
    }

    /** The paper of the dark look. */
    static final String NIGHT = "#14171b";

    /** The colour made lighter until text in it can be read on the dark paper. */
    static String shining(String color) {
        int r = part(color, 1), g = part(color, 3), b = part(color, 5);
        while (contrast("#%02x%02x%02x".formatted(r, g, b), NIGHT) < 5.5) {
            r += Math.max(1, (255 - r) * 8 / 100);
            g += Math.max(1, (255 - g) * 8 / 100);
            b += Math.max(1, (255 - b) * 8 / 100);
            r = Math.min(r, 255);
            g = Math.min(g, 255);
            b = Math.min(b, 255);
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

    private static String design(Site site) { return site.design() == null ? "CLEAN" : site.design(); }

    /** The first is sent by this website itself. The others are there on most devices, for signs it does not have. */
    private static String letters(String name) {
        return switch (String.valueOf(name)) {
            case "CLASSIC" -> "Georgia, 'Times New Roman', serif";
            case "FRIENDLY" -> "'Trebuchet MS', 'Segoe UI', Verdana, sans-serif";
            case "ELEGANT" -> "'Playfair Display', Georgia, 'Times New Roman', serif";
            case "WARM" -> "Fraunces, Georgia, 'Times New Roman', serif";
            case "ROUND" -> "Nunito, 'Trebuchet MS', 'Segoe UI', sans-serif";
            case "SHARP" -> "'Space Grotesk', 'Segoe UI', Roboto, sans-serif";
            default -> "Inter, system-ui, -apple-system, 'Segoe UI', Roboto, sans-serif";
        };
    }

    /** White with a little of the colour in it. @param parts of a hundred */
    private static String mixed(String color, int parts) {
        return "#%02x%02x%02x".formatted(255 - (255 - part(color, 1)) * parts / 100, 255 - (255 - part(color, 3)) * parts / 100, 255 - (255 - part(color, 5)) * parts / 100);
    }

    private static String tint(Site site) { return "TINT".equals(site.looks().paper()) ? ";--paper:" + mixed(site.color(), 4) + ";--shade:" + mixed(site.color(), 9) + ";--line:" + mixed(site.color(), 18) + ";--line-strong:" + mixed(site.color(), 30) : ""; }

    /** The darkest light paper of a design, as in site.css. Text in the colour of the company must be readable on it. */
    private static String paper(Site site) {
        return switch (String.valueOf(site.looks().paper())) { case "WHITE" -> "#f4f5f7"; case "WARM" -> "#f7ecdc"; case "COOL" -> "#e9eef5"; case "TINT" -> mixed(site.color(), 9); default -> own(site); };
    }
    private static String own(Site site) { return switch (design(site)) { case "FOOD" -> "#f7ecdc"; case "HOME" -> "#efebe4"; case "PLAY" -> "#f3eefc"; default -> "#ffffff"; }; }

    /** Only fixed words and a checked colour, so nothing from people ends up in the style. */
    static Html theme(Site site) {
        var font = letters(site.font());
        var head = site.looks().headings() == null ? font : letters(site.looks().headings());
        var round = switch (site.corners()) { case "SQUARE" -> "0px"; case "ROUND" -> "20px"; default -> "8px"; };
        // An escaped quote would break the style. These values hold no text from people.
        return Html.of(":root{--brand:" + colour(site.color()) + ";--on-brand:" + on(site.color()) + ";--ink-brand:" + readable(site.color(), paper(site)) + ";--round:" + round + ";--font:" + font + ";--head:" + head + tint(site) + "}" + dark(site));
    }

    private static String dark(Site site) {
        if (site.look() == null || site.look().equals("LIGHT")) return "";
        var rules = ":root{color-scheme:dark;--paper:" + NIGHT + ";--text:#eceff2;--soft:#c5ccd4;--quiet:#a2abb5;--line:#2b3138;--line-strong:#3a424b;--edge:#6f7a86;--shade:#1e2329;--lifted:#1b2026;--bad:#ff8f85;--gold:#e3b341;--bad-back:#34191a;--bad-line:#7d322d;"
                + "--say-back:#14263b;--say-line:#2b4c74;--good-back:#12291c;--good-line:#2a5c3e;--ink-brand:" + shining(site.color()) + "}";
        return site.look().equals("DARK") ? rules : "@media (prefers-color-scheme:dark){" + rules + "}";
    }

    private static String colour(String color) {
        if (!color.matches("#[0-9a-f]{6}")) throw new IllegalArgumentException("Not a colour");
        return color;
    }

    /** @param pictures the address in front of a picture's id; @param nonce lets this page's own style through; @param url of the website, for search engines and shared links */
    static String page(Site site, Page page, Aisles aisles, String pictures, String nonce, String url, String style, String script) {
        var base = site.base();
        var home = page.path().isEmpty();
        var title = home && page.title().equals(site.name()) ? site.name() + (site.tagline() == null ? "" : " - " + site.tagline()) : page.title().equals(site.name()) ? site.name() : page.title() + " - " + site.name();
        var menu = new ArrayList<Html>();
        var links = new ArrayList<>(site.header());
        if (site.shop() && links.stream().noneMatch(l -> l.to().equals("/shop"))) links.addFirst(new Link("Shop", "/shop"));
        for (var link : links) menu.add(Html.of("<li><a href=\"{}\"{}>{}</a></li>", Words.inside(link.to(), base), link.to().equals(home ? "/" : page.path()) ? Html.of(" aria-current=\"page\"") : Html.NONE, link.title()));
        var logo = site.logo() == null ? Html.of("<span>{}</span>", site.name()) : Html.of("<img src=\"{}\" alt=\"{}\">", pictures + site.logo(), site.name());
        var tools = !site.shop() ? Html.NONE : Html.of("""
                <a class="tool" href="{}/account">{}<span>{}</span></a><a class="tool" href="{}/basket">{}<span>Basket</span>{}</a>""", base, PERSON, page.signedIn() ? "My account" : "Sign in", base, BAG, page.basket() > 0 ? Html.of(" <b class=\"count\">{}</b>", page.basket()) : Html.NONE);
        var find = aisles == null ? Html.NONE : Html.of("""
                <form class="find" method="get" action="{}/shop" role="search"><label for="q" class="skip">Search</label><input id="q" name="q" type="search" value="{}" maxlength="100" placeholder="What are you looking for?" autocomplete="off" data-find="{}/find.json"><button>{}<span class="skip">Find</span></button></form>""", base, aisles.search(), base, FIND);
        var inside = aisles == null ? Html.NONE : aisles(aisles.categories(), base);
        var all = inside.empty() ? Html.NONE : Html.of("<details class=\"all\" data-close><summary>All categories</summary><div class=\"panel\"><div class=\"wide\">{}</div></div></details>", inside);
        var foot = List.of(Html.when(site.place(), "<div>{}</div>", Words.rich(site.place(), base)), Html.when(site.phone(), "<p><a href=\"tel:{}\">{}</a></p>", site.phone() == null ? "" : site.phone().replaceAll("[^+0-9]", ""), site.phone()),
                Html.when(site.email(), "<p><a href=\"mailto:{}\">{}</a></p>", site.email(), site.email()), Html.when(site.hours(), "<div>{}</div>", Words.rich(site.hours(), base)));
        return Html.of("""
                <!DOCTYPE html>
                <html lang="en" data-design="{}"{}><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>{}</title>{}{}
                <meta property="og:title" content="{}"><meta property="og:type" content="website"><meta property="og:site_name" content="{}">{}{}
                {}<link rel="stylesheet" href="{}"><style nonce="{}">{}</style>{}{}</head>
                <body><a class="skip" href="#main">Go to the content</a>{}
                <header class="top"><div class="wide first"><details class="menu" data-close><summary><span class="skip">Menu</span></summary><nav aria-label="Main"><ul>{}</ul>{}</nav></details><a class="brand" href="{}">{}</a>{}<div class="tools">{}</div></div>
                <div class="second"><div class="wide">{}<nav class="across" aria-label="Main"><ul>{}</ul></nav></div></div></header>
                <main id="main">{}</main>
                <footer class="foot"><div class="wide"><div><strong>{}</strong>{}</div><div>{}</div><nav aria-label="Footer"><ul>{}<li><a href="{}/cookies">Cookies</a></li></ul></nav></div></footer></body></html>""",
                design(site).toLowerCase(java.util.Locale.ROOT), site.looks().marks(), title, Html.when(page.description(), "<meta name=\"description\" content=\"{}\">"), page.hidden() ? Html.of("<meta name=\"robots\" content=\"noindex\">") : Html.of("<link rel=\"canonical\" href=\"{}\">", url + page.path()),
                page.title(), site.name(), Html.when(page.description(), "<meta property=\"og:description\" content=\"{}\">"), Html.when(page.picture(), "<meta property=\"og:image\" content=\"{}\">"),
                site.logo() == null ? Html.NONE : Html.of("<link rel=\"icon\" href=\"{}\">", pictures + site.logo()), style, nonce, theme(site), Html.when(script, "<script defer src=\"{}\"></script>"), page.data() == null ? Html.NONE : data(page.data()),
                site.looks().news() == null ? Html.NONE : site.looks().newsTo() == null ? Html.of("<p class=\"news\">{}</p>", site.looks().news()) : Html.of("<p class=\"news\"><a href=\"{}\">{}</a></p>", Words.inside(site.looks().newsTo(), base), site.looks().news()),
                menu, inside.empty() ? Html.NONE : Html.of("<p class=\"kicker\">Categories</p>{}", inside), base, logo, find, tools, all, menu, page.body(), site.name(), Html.when(site.footerText(), "<div>{}</div>", Words.rich(site.footerText(), base)), foot,
                site.footer().stream().map(l -> Html.of("<li><a href=\"{}\">{}</a></li>", Words.inside(l.to(), base), l.title())).toList(), base).toString();
    }

    /** JSON inside a script element. Without these signs it cannot end the element or start another. */
    private static Html data(String json) {
        return Html.of("<script type=\"application/ld+json\">" + json.replace("<", "\\u003c").replace(">", "\\u003e").replace("&", "\\u0026").replace("{}", "{ }") + "</script>");
    }
}
