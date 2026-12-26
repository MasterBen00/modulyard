package com.modulyard.website.internal;

import com.modulyard.platform.Problem;
import com.modulyard.website.internal.Sites.Site;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** The ready-made parts a page is built from. */
final class Blocks {

    /** @param to where a button or a card goes; @param look depends on the kind; @param most how many products */
    record Block(String kind, String title, String text, UUID picture, String about, String button, String to, String look, UUID category, Integer most, List<Item> items) {}
    /** @param about says what is in the picture, for people who cannot see it */
    record Item(String title, String text, UUID picture, String about, String to) {}

    /** @param pictures the address in front of a picture's id; @param products makes the cards of a products block; @param form where a form block is sent, or null in a preview */
    record View(Site site, String pictures, Function<Block, Html> products, Function<String, List<com.modulyard.platform.SiteOffers.Offer>> offers, String form) {
        String picture(UUID id) { return pictures + id; }
        String link(String to) { return Words.inside(to, site.base()); }
    }

    private static final int MOST = 40;
    private static final Map<String, Set<String>> KINDS = Map.ofEntries(Map.entry("HERO", Set.of("CENTER", "SIDE", "COVER")), Map.entry("TEXT", Set.of("LEFT", "CENTER")), Map.entry("PICTURE", Set.of("NORMAL", "WIDE")),
            Map.entry("COLUMNS", Set.of("CARDS", "PLAIN")), Map.entry("PRODUCTS", Set.of("FEATURED", "POPULAR", "NEWEST", "CATEGORY")), Map.entry("CATEGORIES", Set.of("NORMAL")), Map.entry("OFFERS", Set.of("PLANS", "BOOKINGS", "RENTALS")), Map.entry("QUESTIONS", Set.of("NORMAL")), Map.entry("QUOTE", Set.of("NORMAL")),
            Map.entry("GALLERY", Set.of("NORMAL")), Map.entry("BUTTON", Set.of("LEFT", "CENTER")), Map.entry("FORM", Set.of("NORMAL")), Map.entry("CONTACT", Set.of("NORMAL")));
    private static final Map<String, String> USUAL = Map.of("HERO", "CENTER", "TEXT", "LEFT", "COLUMNS", "CARDS", "PRODUCTS", "FEATURED", "OFFERS", "PLANS", "BUTTON", "CENTER");

    private Blocks() {}

    /** Keeps only what a block of its kind has, and says what is wrong. */
    static List<Block> clean(List<Block> blocks) {
        var wrong = new HashMap<String, String>();
        var clean = clean(blocks, wrong);
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        return clean;
    }

    /** For the preview of a page that somebody is still writing: what is not right yet is left out. */
    static List<Block> rough(List<Block> blocks) { return clean(blocks, new HashMap<>()); }

    private static List<Block> clean(List<Block> blocks, Map<String, String> wrong) {
        if (blocks == null) return List.of();
        if (blocks.size() > MOST) throw Problem.invalid("Use at most " + MOST + " blocks on a page.");
        var clean = new ArrayList<Block>();
        for (int i = 0; i < blocks.size(); i++) {
            var b = blocks.get(i);
            var at = "blocks." + i + ".";
            var looks = KINDS.get(String.valueOf(b.kind()));
            if (looks == null) throw Problem.invalid("Block " + (i + 1) + " is of a kind this website does not know.");
            var look = b.look() != null && looks.contains(b.look()) ? b.look() : USUAL.getOrDefault(b.kind(), "NORMAL");
            var items = new ArrayList<Item>();
            var given = b.items() == null ? List.<Item>of() : b.items();
            if (given.size() > 30) throw Problem.invalid("Use at most 30 parts in one block.");
            for (int j = 0; j < given.size(); j++) {
                var x = given.get(j);
                items.add(new Item(Words.line(x.title(), 200), Words.text(x.text(), 5000), x.picture(), Words.line(x.about(), 300), link(x.to(), at + "items." + j + ".to", wrong)));
            }
            var button = Words.line(b.button(), 60);
            var to = link(b.to(), at + "to", wrong);
            if (button != null && to == null && !b.kind().equals("FORM") && !wrong.containsKey(at + "to")) wrong.put(at + "to", "Say where this button goes.");
            if (b.kind().equals("PRODUCTS") && look.equals("CATEGORY") && b.category() == null) wrong.put(at + "category", "Choose a category.");
            clean.add(new Block(b.kind(), Words.line(b.title(), 200), Words.text(b.text(), 20_000), b.picture(), Words.line(b.about(), 300), button, to, look, b.category(),
                    b.most() == null ? null : Math.clamp(b.most(), 1, 24), items));
        }
        return clean;
    }

    private static String link(String to, String field, Map<String, String> wrong) {
        if (to == null || to.isBlank()) return null;
        var link = Words.link(to);
        if (link == null) wrong.put(field, "Enter an address such as /about or https://example.com.");
        return link;
    }

    static Html show(List<Block> blocks, View view) {
        var out = new ArrayList<Html>();
        for (int i = 0; i < blocks.size(); i++) out.add(show(blocks.get(i), view, i == 0, i));
        return Html.of("{}", out);
    }

    /** Only the first block of a page may have its main heading. */
    private static Html title(String title, boolean first) { return first ? Html.when(title, "<h1>{}</h1>") : Html.when(title, "<h2>{}</h2>"); }

    /** @param eager for the first picture, which people see at once */
    private static Html picture(View view, UUID id, String about, boolean eager) {
        return id == null ? Html.NONE : Html.of("<img src=\"{}?w=1600\" srcset=\"{}?w=800 800w, {}?w=1600 1600w\" sizes=\"(max-width: 1200px) 100vw, 1200px\" alt=\"{}\"{}>", view.picture(id), view.picture(id), view.picture(id), about, eager ? Html.of(" fetchpriority=\"high\"") : Html.of(" loading=\"lazy\""));
    }

    private static Html button(View view, String text, String to) { return text == null || to == null ? Html.NONE : Html.of("<a class=\"button\" href=\"{}\">{}</a>", view.link(to), text); }

    private static Html show(Block b, View view, boolean first, int index) {
        var base = view.site().base();
        var text = Words.rich(b.text(), base);
        return switch (b.kind()) {
            case "HERO" -> {
                var words = Html.of("<div class=\"words\">{}{}{}</div>", title(b.title(), first), text, button(view, b.button(), b.to()));
                var look = b.picture() == null ? "center" : b.look().toLowerCase(java.util.Locale.ROOT);
                yield Html.of("<section class=\"hero {}\"><div class=\"wide\">{}{}</div></section>", look, words, picture(view, b.picture(), b.about(), first));
            }
            case "TEXT" -> Html.of("<section class=\"part {}\"><div class=\"narrow text\">{}{}</div></section>", b.look().equals("CENTER") ? "center" : "", title(b.title(), first), text);
            case "PICTURE" -> b.picture() == null ? Html.NONE : Html.of("<section class=\"part\"><figure class=\"{}\">{}{}</figure></section>", b.look().equals("WIDE") ? "wide" : "narrow", picture(view, b.picture(), b.about(), first), Html.when(b.text(), "<figcaption>{}</figcaption>", text));
            case "COLUMNS" -> Html.of("<section class=\"part\"><div class=\"wide\">{}{}<div class=\"columns {}\">{}</div></div></section>", title(b.title(), first), text, b.look().equals("PLAIN") ? "plain" : "",
                    b.items().stream().map(x -> Html.of("<div class=\"column\">{}{}{}{}</div>", picture(view, x.picture(), x.about(), false), Html.when(x.title(), "<h3>{}</h3>"), Words.rich(x.text(), base),
                            x.to() == null ? Html.NONE : Html.of("<p><a href=\"{}\">{}</a></p>", view.link(x.to()), x.title() == null ? "Read more" : "More about " + x.title()))).toList());
            case "PRODUCTS" -> {
                var cards = view.products().apply(b);
                yield cards.empty() ? Html.NONE : Html.of("<section class=\"part\"><div class=\"wide\"><div class=\"over\">{}{}</div>{}</div></section>", title(b.title(), first), b.button() == null || b.to() == null ? Html.NONE : Html.of("<a href=\"{}\">{}</a>", view.link(b.to()), b.button()), cards);
            }
            case "CATEGORIES" -> {
                var tiles = view.products().apply(b);
                yield tiles.empty() ? Html.NONE : Html.of("<section class=\"part\"><div class=\"wide\">{}{}</div></section>", title(b.title(), first), tiles);
            }
            case "OFFERS" -> {
                var offers = view.offers().apply(b.look()).stream().limit(b.most() == null ? 12 : b.most()).toList();
                var go = switch (b.look()) { case "PLANS" -> "Choose "; case "BOOKINGS" -> "Book "; default -> "Rent "; };
                yield offers.isEmpty() ? Html.NONE : Html.of("<section class=\"part\"><div class=\"wide\">{}{}<div class=\"columns\">{}</div></div></section>", title(b.title(), first), text,
                        offers.stream().map(o -> Html.of("<div class=\"column\"><h3>{}</h3>{}{}<p><a class=\"button\" href=\"{}\" aria-label=\"{}\">{}</a></p></div>", o.name(), Html.when(o.price(), "<p><strong>{}</strong></p>"), Words.rich(o.about(), base), o.address(), go + o.name(), go.strip())).toList());
            }
            case "QUESTIONS" -> Html.of("<section class=\"part\"><div class=\"narrow\">{}{}</div></section>", title(b.title(), first),
                    b.items().stream().filter(x -> x.title() != null).map(x -> Html.of("<details><summary>{}</summary><div class=\"text\">{}</div></details>", x.title(), Words.rich(x.text(), base))).toList());
            case "QUOTE" -> Html.of("<section class=\"part\"><figure class=\"narrow quote\"><blockquote>{}</blockquote>{}</figure></section>", text, Html.when(b.title(), "<figcaption>{}</figcaption>"));
            case "GALLERY" -> Html.of("<section class=\"part\"><div class=\"wide\">{}<div class=\"gallery\">{}</div></div></section>", title(b.title(), first), b.items().stream().filter(x -> x.picture() != null)
                    .map(x -> Html.of("<figure>{}{}</figure>", picture(view, x.picture(), x.about(), false), Html.when(x.title(), "<figcaption>{}</figcaption>"))).toList());
            case "BUTTON" -> Html.of("<section class=\"part {}\"><div class=\"narrow\">{}</div></section>", b.look().equals("CENTER") ? "center" : "", button(view, b.button(), b.to()));
            case "FORM" -> form(b, view, first, index);
            case "CONTACT" -> contact(b, view, first);
            default -> Html.NONE;
        };
    }

    private static Html form(Block b, View view, boolean first, int index) {
        var id = "f" + index + "-";
        var questions = new ArrayList<Html>();
        for (int i = 0; i < b.items().size(); i++) if (b.items().get(i).title() != null) questions.add(Html.of("<label for=\"{}q{}\">{}</label><input id=\"{}q{}\" name=\"q{}\" maxlength=\"500\">", id, i, b.items().get(i).title(), id, i, i));
        return Html.of("""
                <section class="part" id="form-{}"><div class="narrow">{}<div class="text">{}</div><form class="form" method="post"{}>
                <input type="hidden" name="block" value="{}"><div class="trap" aria-hidden="true"><label for="{}w">Leave this empty</label><input id="{}w" name="website" tabindex="-1" autocomplete="off"></div>
                <label for="{}name">Your name</label><input id="{}name" name="name" required maxlength="120" autocomplete="name">
                <label for="{}email">Email</label><input id="{}email" name="email" type="email" required maxlength="200" autocomplete="email">{}
                <label for="{}message">Message</label><textarea id="{}message" name="message" rows="5" required maxlength="5000"></textarea>
                <button class="button"{}>{}</button></form></div></section>""", index, title(b.title(), first), Words.rich(b.text(), view.site().base()), view.form() == null ? Html.NONE : Html.of(" action=\"{}\"", view.form()),
                index, id, id, id, id, id, id, questions, id, id, view.form() == null ? Html.of(" type=\"button\"") : Html.NONE, b.button() == null ? "Send" : b.button());
    }

    private static Html contact(Block b, View view, boolean first) {
        var site = view.site();
        return Html.of("<section class=\"part\"><div class=\"narrow text\">{}{}<dl class=\"facts\">{}{}{}{}</dl></div></section>", title(b.title(), first), Words.rich(b.text(), site.base()),
                Html.when(site.place(), "<div><dt>Address</dt><dd>{}</dd></div>", Words.rich(site.place(), site.base())), Html.when(site.hours(), "<div><dt>Opening hours</dt><dd>{}</dd></div>", Words.rich(site.hours(), site.base())),
                Html.when(site.phone(), "<div><dt>Phone</dt><dd><a href=\"tel:{}\">{}</a></dd></div>", site.phone() == null ? "" : site.phone().replaceAll("[^+0-9]", ""), site.phone()),
                Html.when(site.email(), "<div><dt>Email</dt><dd><a href=\"mailto:{}\">{}</a></dd></div>", site.email(), site.email()));
    }
}
