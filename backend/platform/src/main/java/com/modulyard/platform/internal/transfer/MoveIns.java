package com.modulyard.platform.internal.transfer;

import com.modulyard.platform.Actor;
import com.modulyard.platform.MoveIn;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

/** What we know of files from other software. */
@Component
class MoveIns {

    private final List<MoveIn> all;

    MoveIns(ObjectProvider<MoveIn> all) {
        this.all = all.stream().sorted(Comparator.comparing(MoveIn::order)).toList();
    }

    static String plain(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    Optional<MoveIn.From> from(String type, String key) {
        return all.stream().filter(m -> m.type().equals(type)).flatMap(m -> m.from().stream()).filter(f -> f.key().equals(key)).findFirst();
    }

    Optional<MoveIn.Extra> extra(String type) {
        return all.stream().filter(m -> m.type().equals(type)).map(MoveIn::extra).filter(java.util.Objects::nonNull).findFirst();
    }

    /** The program whose headings fit best, if they fit better than our own. */
    Optional<MoveIn.From> guess(String type, List<String> headers, Set<String> fields, int ours) {
        return all.stream().filter(m -> m.type().equals(type)).flatMap(m -> m.from().stream())
                .max(Comparator.comparingInt(f -> match(f, headers, fields).size())).filter(f -> match(f, headers, fields).size() > ours);
    }

    /** Column numbers to fields. */
    static Map<String, String> match(MoveIn.From from, List<String> headers, Set<String> fields) {
        var result = new LinkedHashMap<String, String>();
        var used = new HashSet<String>();
        from.columns().forEach((heading, field) -> {
            if (!fields.contains(field) || used.contains(field)) return;
            for (int i = 0; i < headers.size(); i++) {
                if (plain(headers.get(i)).equals(plain(heading)) && !result.containsKey(String.valueOf(i))) {
                    result.put(String.valueOf(i), field);
                    used.add(field);
                    return;
                }
            }
        });
        return result;
    }

    /** One cell in our words. */
    static String ours(MoveIn.From from, String field, String text) {
        if (from == null || text.isEmpty()) return text;
        if (from.lastPart().contains(field)) text = text.substring(text.lastIndexOf(" / ") < 0 ? 0 : text.lastIndexOf(" / ") + 3).strip();
        var words = from.values().get(field);
        if (words != null) text = words.getOrDefault(text.toLowerCase(Locale.ROOT), words.getOrDefault("*", text));
        // Both programs keep longer texts as a web page.
        if (text.matches("(?s).*</?[a-zA-Z][^>]*>.*")) {
            text = HtmlUtils.htmlUnescape(text.replaceAll("(?i)<br\\s*/?>|</(p|div|li|h[1-6]|tr)>", "\n").replaceAll("(?s)<[^>]*>", "")).replaceAll("\n{3,}", "\n\n").strip();
        }
        return text;
    }

    @RestController
    static class Web {
        record From(String key, String title, String how) {}
        record Step(String type, String title, String about, String to, List<From> from) {}

        private final MoveIns moves;

        Web(MoveIns moves) {
            this.moves = moves;
        }

        @GetMapping("/api/move-in")
        @Transactional(readOnly = true)
        public List<Step> steps() {
            var actor = Actor.current();
            actor.requireCompany();
            return moves.all.stream().filter(m -> m.to() == null ? actor.can(m.type() + ".create") : actor.can(m.type() + ".settings.manage"))
                    .map(m -> new Step(m.type(), m.title(), m.about(), m.to(), m.from().stream().map(f -> new From(f.key(), f.title(), f.how())).toList())).toList();
        }
    }
}
