package com.modulyard.crm.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Assistant;
import com.modulyard.platform.PaperText;
import com.modulyard.platform.Problem;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;

/** Turns a photo of a business card into the start of a lead. Nothing is saved, and the photo is not kept. */
@RestController
class CardReader {

    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+"), PHONE = Pattern.compile("\\+?\\(?\\d[\\d ().\\-/]{6,18}\\d");
    private static final List<String> FIELDS = List.of("name", "organisation", "jobTitle", "email", "phone", "city");

    /** @param values for a new lead; @param text all words of the card, to copy from; @param guessed whether no AI helped */
    record Card(Map<String, String> values, String text, boolean guessed) {}

    private final PaperText papers;
    private final Assistant assistant;

    CardReader(PaperText papers, Assistant assistant) {
        this.papers = papers;
        this.assistant = assistant;
    }

    @PostMapping("/api/m/crm/card")
    Card read(@RequestParam("file") MultipartFile file) throws IOException {
        Actor.current().require("crm.lead.create");
        var text = papers.read(file.getBytes(), 1);
        if (text.isBlank()) throw Problem.invalidField("file", "No words were found. Take the photo from close by, straight from above and in good light.");
        text = text.substring(0, Math.min(3000, text.length()));
        if (!assistant.ready()) return new Card(guess(text), text, true);
        var shape = new LinkedHashMap<String, Object>();
        for (var f : FIELDS) shape.put(f, Map.of("type", "string"));
        JsonNode card;
        try {
            card = assistant.draft("You copy a business card into a form. Leave empty what the card does not say. The words come from a photo, so correct obvious reading mistakes in names, but never in numbers and addresses.", text, new Assistant.Shape("fill_card", "Fills in the form.", shape, FIELDS));
        } catch (Problem unanswered) {
            // The service is away or the limit is reached. The words are there all the same.
            return new Card(guess(text), text, true);
        }
        var values = new LinkedHashMap<String, String>();
        for (var f : FIELDS) put(values, f, card.path(f).asString(""));
        return new Card(values, text, false);
    }

    /** What can be told without understanding: addresses and numbers by their form, and the name when the email address holds a part of it. */
    static Map<String, String> guess(String text) {
        var values = new LinkedHashMap<String, String>();
        var email = EMAIL.matcher(text);
        if (email.find()) put(values, "email", email.group());
        var phone = PHONE.matcher(text);
        if (phone.find()) put(values, "phone", phone.group());
        if (values.containsKey("email")) {
            var parts = values.get("email").toLowerCase().split("@");
            for (var line : text.lines().map(String::strip).filter(l -> l.matches("[\\p{L} .'-]{3,60}")).toList()) {
                var words = line.toLowerCase().split("[ .-]+");
                if (!values.containsKey("name") && words.length > 1 && has(words, parts[0])) put(values, "name", line);
                else if (!values.containsKey("organisation") && has(words, parts[1])) put(values, "organisation", line);
            }
        }
        return values;
    }

    private static boolean has(String[] words, String in) {
        for (var w : words) if (w.length() > 2 && in.contains(w)) return true;
        return false;
    }

    private static void put(Map<String, String> values, String field, String value) {
        var clean = value.replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
        if (!clean.isEmpty() && clean.length() <= 200) values.put(field, clean);
    }
}
