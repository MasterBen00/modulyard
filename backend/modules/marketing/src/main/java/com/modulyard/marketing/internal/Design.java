package com.modulyard.marketing.internal;

import com.modulyard.platform.Problem;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.web.util.HtmlUtils;

/**
 * A mail made of blocks. Blocks are kept as plain data, and only this class turns them into HTML and text.
 * Everything typed is escaped. In a text, **words** are bold and [words](https://example.com) is a link; nothing else has a meaning.
 */
final class Design {

    /** @param type HEADING, TEXT, IMAGE, BUTTON, COLUMNS, DIVIDER or SPACE; @param size SMALL, MEDIUM or LARGE; @param align LEFT or CENTER */
    record Block(String type, String text, String align, String size, UUID picture, String src, String alt, String link, List<Block> left, List<Block> right) {}
    /** @param stop the campaign cannot start with it; @param block its place, such as "3" or "3 left 1", or null */
    record Issue(boolean stop, String text, String letter, String block) {}
    /** @param link turns a web address into the one to use; @param picture gives the address of an uploaded picture; @param dark draws it as a dark mail program does */
    record Look(String brand, boolean dark, UnaryOperator<String> link, Function<UUID, String> picture) {}
    /** @param why the reason this person gets the mail; @param leave where they stop it; @param pixel or null */
    record Foot(String company, String address, String why, String leave, String pixel) {

        /** The address usually starts with the name already. */
        Foot {
            var lines = address.strip().split("\\R", 2);
            if (lines.length == 2 && lines[0].strip().equalsIgnoreCase(company.strip())) address = lines[1].strip();
        }
    }
    record Mail(String subject, String html, String text) {}

    private static final int MOST = 60, LONGEST = 10_000;
    private static final Pattern FIELD = Pattern.compile("\\{([a-z_]+)(?:\\|([^{}|]*))?}");
    private static final Pattern LINK = Pattern.compile("\\[([^\\[\\]]+)]\\(([^()\\s]+)\\)");
    private static final Pattern BOLD = Pattern.compile("\\*\\*([^*]+)\\*\\*");
    /** Everybody has these. The others need words to use instead. */
    private static final Set<String> ALWAYS = Set.of("name", "company", "email");
    static final List<String> FIELDS = List.of("first_name", "name", "organisation", "job_title", "city", "email", "company");

    private Design() {}

    // Checking

    /** Stops on anything the designer never makes. What a person may still have to finish is told by {@link #issues}. */
    static List<Block> clean(List<Block> blocks) {
        if (blocks == null) return List.of();
        if (blocks.size() > MOST) throw Problem.invalid("Use at most " + MOST + " blocks.");
        return blocks.stream().map(b -> clean(b, false)).toList();
    }

    private static Block clean(Block b, boolean inside) {
        if (b == null || b.type() == null || !b.type().matches(inside ? "HEADING|TEXT|IMAGE|BUTTON" : "HEADING|TEXT|IMAGE|BUTTON|COLUMNS|DIVIDER|SPACE")) throw Problem.invalid("One of the blocks is not known.");
        var text = b.type().equals("TEXT") ? Texts.lines(b.text()) : Texts.line(b.text());
        if (text != null && text.length() > (b.type().equals("TEXT") ? LONGEST : 300)) throw Problem.invalid("One of the texts is too long.");
        for (var more : new String[] {b.src(), b.alt(), b.link()}) if (more != null && more.length() > 2000) throw Problem.invalid("One of the addresses is too long.");
        var align = "CENTER".equals(b.align()) ? "CENTER" : "LEFT";
        var size = b.size() != null && b.size().matches("SMALL|LARGE") ? b.size() : "MEDIUM";
        var columns = b.type().equals("COLUMNS");
        for (var side : columns ? List.of(b.left() == null ? List.<Block>of() : b.left(), b.right() == null ? List.<Block>of() : b.right()) : List.<List<Block>>of()) if (side.size() > 10) throw Problem.invalid("Use at most 10 blocks in a column.");
        return new Block(b.type(), text, align, size, b.picture(), Texts.line(b.src()), Texts.line(b.alt()), Texts.line(b.link()), columns ? side(b.left()) : null, columns ? side(b.right()) : null);
    }

    private static List<Block> side(List<Block> blocks) { return blocks == null ? List.of() : blocks.stream().map(b -> clean(b, true)).toList(); }

    private interface Visit { void see(Block block, String place); }

    private static void each(List<Block> blocks, Visit visit) {
        for (int i = 0; i < blocks.size(); i++) {
            var b = blocks.get(i);
            visit.see(b, String.valueOf(i + 1));
            if (!b.type().equals("COLUMNS")) continue;
            for (int k = 0; k < b.left().size(); k++) visit.see(b.left().get(k), (i + 1) + " left " + (k + 1));
            for (int k = 0; k < b.right().size(); k++) visit.see(b.right().get(k), (i + 1) + " right " + (k + 1));
        }
    }

    /** @param letter the version, or null for a page or template */
    static List<Issue> issues(String subject, String preview, List<Block> blocks, String letter, boolean mail) {
        var found = new ArrayList<Issue>();
        if (mail && (subject == null || subject.isBlank())) found.add(new Issue(true, "There is no subject.", letter, null));
        if (mail) {
            fields(subject, "The subject", letter, null, found);
            fields(preview, "The line beside the subject", letter, null, found);
            if (subject != null && subject.length() > 70) found.add(new Issue(false, "The subject is long. Many phones show only the first 40 to 70 letters.", letter, null));
            if (blocks.stream().noneMatch(b -> !b.type().matches("DIVIDER|SPACE"))) found.add(new Issue(true, "The mail is empty.", letter, null));
        }
        each(blocks, (b, place) -> {
            var at = "Block " + place + ": ";
            if (b.text() != null) {
                if (mail) fields(b.text(), "Block " + place, letter, place, found);
                var links = LINK.matcher(b.text());
                while (links.find()) if (!Texts.isLink(links.group(2))) found.add(new Issue(true, at + "\"" + links.group(2) + "\" is not a complete link. Start it with https:// or mailto:.", letter, place));
            }
            if (b.link() != null && !Texts.isLink(b.link())) found.add(new Issue(true, at + "\"" + b.link() + "\" is not a complete link. Start it with https:// or mailto:.", letter, place));
            switch (b.type()) {
                case "HEADING", "TEXT" -> { if (b.text() == null) found.add(new Issue(false, at + "it has no words yet.", letter, place)); }
                case "BUTTON" -> {
                    if (b.text() == null) found.add(new Issue(true, at + "the button has no words.", letter, place));
                    if (b.link() == null) found.add(new Issue(true, at + "the button has no link.", letter, place));
                }
                case "IMAGE" -> {
                    if (b.picture() == null && b.src() == null) found.add(new Issue(true, at + "no picture was chosen.", letter, place));
                    if (b.picture() == null && b.src() != null && !b.src().startsWith("https://") | !Texts.isWebAddress(b.src())) found.add(new Issue(true, at + "the address of the picture must start with https://.", letter, place));
                    if (b.alt() == null) found.add(new Issue(false, at + "say what is in the picture, for people who cannot see it.", letter, place));
                }
                default -> { }
            }
        });
        return found;
    }

    private static void fields(String text, String where, String letter, String place, List<Issue> found) {
        if (text == null) return;
        var fields = FIELD.matcher(text);
        while (fields.find()) {
            var name = fields.group(1);
            if (!FIELDS.contains(name)) found.add(new Issue(true, where + ": {" + name + "} is not known.", letter, place));
            else if (!ALWAYS.contains(name) && (fields.group(2) == null || fields.group(2).isBlank())) found.add(new Issue(true, where + ": {" + name + "} needs words for people without one, such as {" + name + "|there}.", letter, place));
        }
    }

    /** Every web address people can press, once. */
    static Set<String> links(List<Block> blocks) {
        var urls = new LinkedHashSet<String>();
        each(blocks, (b, place) -> {
            if (b.text() != null && b.type().equals("TEXT")) for (var m = LINK.matcher(b.text()); m.find(); ) if (Texts.isWebAddress(m.group(2))) urls.add(m.group(2));
            if (b.link() != null && b.type().matches("BUTTON|IMAGE") && Texts.isWebAddress(b.link())) urls.add(b.link());
        });
        return urls;
    }

    // Drawing

    /** Filled in last, and in one go, so what a person is called can never become a link or another field. */
    private static String fill(String text, Map<String, String> person, UnaryOperator<String> escape) {
        return FIELD.matcher(text).replaceAll(m -> {
            var value = Texts.line(person.get(m.group(1)));
            return Matcher.quoteReplacement(value != null ? escape.apply(value) : m.group(2) == null ? "" : m.group(2));
        });
    }

    private static String escape(String text) { return HtmlUtils.htmlEscape(text, "UTF-8"); }

    static String line(String text, Map<String, String> person) {
        var filled = text == null ? null : Texts.line(fill(text, person, v -> v));
        return filled == null ? "" : filled;
    }

    static Mail mail(String subject, String preview, List<Block> blocks, Map<String, String> person, Look look, Foot foot) {
        var html = new StringBuilder();
        var title = escape(line(subject, person));
        html.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><meta name=\"color-scheme\" content=\"light dark\"><meta name=\"supported-color-schemes\" content=\"light dark\"><title>")
                .append(title).append("</title><style>")
                .append("@media (max-width:520px){.col{display:block!important;width:100%!important;padding-left:0!important;padding-right:0!important}.box{padding:20px!important}}")
                .append(look.dark() ? DARK : "@media (prefers-color-scheme:dark){" + DARK + "}")
                .append("</style></head><body class=\"page\" style=\"margin:0;padding:0;background:#f3f4f6\">");
        var line = line(preview, person);
        if (!line.isEmpty()) html.append("<div style=\"display:none;max-height:0;overflow:hidden;font-size:1px;line-height:1px;opacity:0\">").append(escape(line)).append("</div>");
        html.append("<table role=\"presentation\" class=\"page\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"background:#f3f4f6\"><tr><td align=\"center\" style=\"padding:24px 8px\">")
                .append("<table role=\"presentation\" width=\"600\" cellpadding=\"0\" cellspacing=\"0\" style=\"width:100%;max-width:600px\"><tr><td class=\"box card\" style=\"background:#ffffff;border-radius:8px;padding:32px;font-family:Arial,Helvetica,sans-serif;font-size:16px;line-height:1.5;color:#1f2937\">");
        for (var b : blocks) draw(b, html, person, look, 536);
        html.append("</td></tr><tr><td class=\"foot\" align=\"center\" style=\"padding:20px 16px;font-family:Arial,Helvetica,sans-serif;font-size:13px;line-height:1.5;color:#5b6472\"><strong>")
                .append(escape(foot.company())).append("</strong><br>").append(escape(foot.address()).replace("\n", "<br>")).append("<br><br>").append(escape(foot.why()))
                .append("<br><a class=\"foot\" href=\"").append(escape(foot.leave())).append("\" style=\"color:#5b6472;text-decoration:underline\">Stop these emails or choose what you get</a>");
        if (foot.pixel() != null) html.append("<img src=\"").append(escape(foot.pixel())).append("\" width=\"1\" height=\"1\" alt=\"\" style=\"display:block;border:0\">");
        html.append("</td></tr></table></td></tr></table></body></html>");

        var text = new StringBuilder();
        for (var b : blocks) plain(b, text, person, look);
        text.append("--\n").append(foot.company()).append('\n').append(foot.address()).append("\n\n").append(foot.why()).append("\nStop these emails or choose what you get: ").append(foot.leave()).append('\n');
        return new Mail(line(subject, person), html.toString(), text.toString());
    }

    private static final String DARK = ".page{background:#111318!important}.card{background:#1b1e25!important;color:#e7e9ee!important}.head{color:#ffffff!important}.foot{color:#a5adba!important}.link{color:#8ec0ff!important}.rule{border-color:#3a404c!important}";

    private static void draw(Block b, StringBuilder out, Map<String, String> person, Look look, int width) {
        var align = "text-align:" + ("CENTER".equals(b.align()) ? "center" : "left");
        switch (b.type()) {
            case "HEADING" -> {
                if (b.text() == null) return;
                var size = switch (b.size()) { case "LARGE" -> 30; case "SMALL" -> 18; default -> 24; };
                out.append("<h2 class=\"head\" style=\"margin:0 0 12px;font-size:").append(size).append("px;line-height:1.25;color:#111827;").append(align).append("\">").append(fill(escape(b.text()), person, Design::escape)).append("</h2>");
            }
            case "TEXT" -> {
                if (b.text() == null) return;
                for (var part : b.text().split("\n{2,}")) out.append("<p style=\"margin:0 0 16px;").append(align).append("\">").append(rich(part, person, look)).append("</p>");
            }
            case "IMAGE" -> {
                var src = b.picture() != null ? look.picture().apply(b.picture()) : b.src() != null && b.src().startsWith("https://") && Texts.isWebAddress(b.src()) ? b.src() : null;
                if (src == null) return;
                var wide = switch (b.size()) { case "SMALL" -> width / 3; case "LARGE" -> width; default -> width * 2 / 3; };
                var image = "<img src=\"" + escape(src) + "\" width=\"" + wide + "\" alt=\"" + escape(b.alt() == null ? "" : b.alt()) + "\" style=\"display:inline-block;width:" + wide + "px;max-width:100%;height:auto;border:0;border-radius:6px\">";
                out.append("<div style=\"margin:0 0 16px;").append(align).append("\">").append(Texts.isLink(b.link()) ? "<a href=\"" + escape(look.link().apply(b.link())) + "\">" + image + "</a>" : image).append("</div>");
            }
            case "BUTTON" -> {
                if (b.text() == null || !Texts.isLink(b.link())) return;
                out.append("<table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\"").append("CENTER".equals(b.align()) ? " align=\"center\" style=\"margin:0 auto 16px\"" : " style=\"margin:0 0 16px\"")
                        .append("><tr><td style=\"border-radius:6px;background:").append(look.brand()).append("\"><a href=\"").append(escape(look.link().apply(b.link()))).append("\" style=\"display:inline-block;padding:12px 22px;font-weight:bold;text-decoration:none;color:")
                        .append(onTop(look.brand())).append("\">").append(fill(escape(b.text()), person, Design::escape)).append("</a></td></tr></table>");
            }
            case "COLUMNS" -> {
                out.append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\"><tr>");
                for (int side = 0; side < 2; side++) {
                    out.append("<td class=\"col\" width=\"50%\" valign=\"top\" style=\"width:50%;vertical-align:top;padding-").append(side == 0 ? "right" : "left").append(":12px\">");
                    for (var inner : side == 0 ? b.left() : b.right()) draw(inner, out, person, look, width / 2 - 12);
                    out.append("</td>");
                }
                out.append("</tr></table>");
            }
            case "DIVIDER" -> out.append("<div class=\"rule\" style=\"margin:8px 0 24px;border-top:1px solid #d9dde3;font-size:0;line-height:0\">&nbsp;</div>");
            default -> out.append("<div style=\"font-size:0;line-height:0;height:").append(space(b.size())).append("px\">&nbsp;</div>");
        }
    }

    private static int space(String size) { return switch (size) { case "SMALL" -> 12; case "LARGE" -> 48; default -> 24; }; }

    /** The typed text is escaped first, and only our own two signs are turned into tags after that. */
    private static String rich(String text, Map<String, String> person, Look look) {
        var html = LINK.matcher(escape(text)).replaceAll(m -> {
            var url = HtmlUtils.htmlUnescape(m.group(2));
            return Matcher.quoteReplacement(Texts.isLink(url) ? "<a class=\"link\" href=\"" + escape(look.link().apply(url)) + "\" style=\"color:#045ede\">" + m.group(1) + "</a>" : m.group(1));
        });
        return fill(BOLD.matcher(html).replaceAll("<strong>$1</strong>").replace("\n", "<br>"), person, Design::escape);
    }

    private static void plain(Block b, StringBuilder out, Map<String, String> person, Look look) {
        switch (b.type()) {
            case "HEADING" -> { if (b.text() != null) out.append(fill(b.text(), person, v -> v).toUpperCase(java.util.Locale.ROOT)).append("\n\n"); }
            case "TEXT" -> {
                if (b.text() == null) return;
                var links = LINK.matcher(b.text()).replaceAll(m -> Matcher.quoteReplacement(Texts.isLink(m.group(2)) ? m.group(1) + " (" + look.link().apply(m.group(2)) + ")" : m.group(1)));
                out.append(fill(BOLD.matcher(links).replaceAll("$1"), person, v -> v)).append("\n\n");
            }
            case "IMAGE" -> { if (b.alt() != null) out.append('[').append(b.alt()).append("]").append(Texts.isLink(b.link()) ? " " + look.link().apply(b.link()) : "").append("\n\n"); }
            case "BUTTON" -> { if (b.text() != null && Texts.isLink(b.link())) out.append(fill(b.text(), person, v -> v)).append(": ").append(look.link().apply(b.link())).append("\n\n"); }
            case "COLUMNS" -> { for (var side : List.of(b.left(), b.right())) for (var inner : side) plain(inner, out, person, look); }
            default -> { }
        }
    }

    /** Black or white, whichever is easier to read on this colour. */
    private static String onTop(String colour) {
        int rgb = Integer.parseInt(colour.substring(1), 16);
        double light = 0;
        for (var part : new double[][] {{rgb >> 16 & 255, 0.2126}, {rgb >> 8 & 255, 0.7152}, {rgb & 255, 0.0722}}) {
            double c = part[0] / 255;
            light += part[1] * (c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
        }
        return light > 0.2 ? "#111827" : "#ffffff";
    }
}
