package com.modulyard.website.internal;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The smaller choices about the look of a website. Null leaves a thing to the design.
 *
 * @param headings the letters of headings; @param top the colour of the bar at the top; @param menu where the menu stands; @param row products beside each other on a computer
 * @param still nothing moves; @param loose the bar at the top scrolls away; @param news one line above everything; @param newsTo where it leads
 */
record Looks(String headings, String width, String top, String menu, String cards, String pictures, String row, String space, String buttons, String paper, String foot, String size, boolean still, boolean loose, String news, String newsTo) {

    static final Set<String> LETTERS = Set.of("MODERN", "CLASSIC", "FRIENDLY", "ELEGANT", "WARM", "ROUND", "SHARP");
    static final Looks NONE = new Looks(null, null, null, null, null, null, null, null, null, null, null, null, false, false, null, null);

    private static final Map<String, Set<String>> CHOICES = Map.ofEntries(Map.entry("headings", LETTERS), Map.entry("width", Set.of("WIDE", "FULL")), Map.entry("top", Set.of("LIGHT", "DARK", "BRAND")), Map.entry("menu", Set.of("LEFT", "CENTER")),
            Map.entry("cards", Set.of("PLAIN", "LINE", "SHADOW")), Map.entry("pictures", Set.of("SQUARE", "TALL", "WIDE")), Map.entry("row", Set.of("TWO", "THREE", "FOUR", "FIVE")), Map.entry("space", Set.of("TIGHT", "AIRY")),
            Map.entry("buttons", Set.of("PLAIN", "OUTLINE", "PILL", "RAISED")), Map.entry("paper", Set.of("WHITE", "WARM", "COOL", "TINT")), Map.entry("foot", Set.of("LIGHT", "DARK", "BRAND")), Map.entry("size", Set.of("SMALL", "LARGE")));

    /** What somebody chose, by name, without what is left to the design. */
    private Map<String, String> chosen() {
        var all = new LinkedHashMap<String, String>();
        String[] names = {"headings", "width", "top", "menu", "cards", "pictures", "row", "space", "buttons", "paper", "foot", "size"};
        String[] values = {headings, width, top, menu, cards, pictures, row, space, buttons, paper, foot, size};
        for (int i = 0; i < names.length; i++) if (values[i] != null && !values[i].isBlank()) all.put(names[i], values[i]);
        return all;
    }

    /** Only known words are kept, as they end up in the page. @param wrong gets what is not right, by the name of the field */
    Looks clean(Map<String, String> wrong) {
        var known = chosen();
        known.entrySet().removeIf(e -> {
            boolean bad = !CHOICES.get(e.getKey()).contains(e.getValue());
            if (bad) wrong.put("looks." + e.getKey(), "Choose one from the list.");
            return bad;
        });
        var to = newsTo == null || newsTo.isBlank() ? null : Words.link(newsTo);
        if (to == null && newsTo != null && !newsTo.isBlank()) wrong.put("looks.newsTo", "Enter an address such as /shop or https://example.com.");
        return new Looks(known.get("headings"), known.get("width"), known.get("top"), known.get("menu"), known.get("cards"), known.get("pictures"), known.get("row"), known.get("space"), known.get("buttons"), known.get("paper"), known.get("foot"), known.get("size"), still, loose, Words.line(news, 160), to);
    }

    /** What the style sheet looks at. */
    Html marks() {
        var all = new java.util.ArrayList<Html>();
        chosen().forEach((name, value) -> { if (!name.equals("headings")) all.add(Html.of(" data-{}=\"{}\"", name, value.toLowerCase(Locale.ROOT))); });
        if (still) all.add(Html.of(" data-still"));
        if (loose) all.add(Html.of(" data-loose"));
        return Html.of("{}", all);
    }
}
