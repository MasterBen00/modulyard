package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.DOCUMENT;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Assistant;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Proposes a name, a type and other details from the words of a file. It changes nothing: the person takes what is right. */
@RestController
@RequestMapping("/api/m/documents/{document}/suggestions")
class Suggestions {

    private static final int LETTERS = 20_000;

    /** @param typeName its name, for the page; each value is null when the text does not say it */
    record Suggested(String name, UUID typeId, String typeName, List<String> tags, LocalDate expiresOn, String note) {}
    private record Known(String text, Map<String, UUID> types, List<String> tags, LocalDate today) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Records records;
    private final Contents contents;
    private final Assistant assistant;
    private final Company.Current companies;
    private final Access access;

    Suggestions(DSLContext db, TransactionTemplate transaction, Records records, Contents contents, Assistant assistant, Company.Current companies, Access access) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.contents = contents;
        this.assistant = assistant;
        this.companies = companies;
        this.access = access;
    }

    @GetMapping
    Map<String, Boolean> ready(@PathVariable UUID document) {
        return transaction.execute(s -> Map.of("ready", assistant.ready() && access.mayEdit(DOCUMENT, document) && !contents.text(contents.versions(document).getFirst().id()).text().isBlank()));
    }

    @PostMapping
    Suggested suggest(@PathVariable UUID document) {
        Actor.current().require(DOCUMENT + ".edit");
        var known = transaction.execute(s -> {
            records.get(DOCUMENT, document);
            if (!access.mayEdit(DOCUMENT, document)) throw Problem.notAllowed("You may not change this document.");
            var types = new LinkedHashMap<String, UUID>();
            db.fetch("SELECT name, id FROM documents.type WHERE archived_at IS NULL ORDER BY name LIMIT 200").forEach(r -> types.put(r.get(0, String.class), r.get(1, UUID.class)));
            var tags = db.fetch("SELECT tag FROM (SELECT unnest(tags) AS tag FROM documents.document WHERE archived_at IS NULL) x GROUP BY tag ORDER BY count(*) DESC, tag LIMIT 100").getValues(0, String.class);
            return new Known(contents.text(contents.versions(document).getFirst().id()).text(), types, tags, companies.get().today());
        });
        if (known.text().isBlank()) throw Problem.invalid("There are no words in this file to go by.");
        var text = Map.<String, Object>of("type", "string");
        var values = new LinkedHashMap<String, Object>(Map.of("name", Map.of("type", "string", "description", "A short title that tells it apart: what it is, from or for whom, and its month or number"), "tags", Map.of("type", "array", "items", text, "description", "At most five, and those in use when they fit"),
                "expires", Map.of("type", "string", "description", "The last day it counts, as YYYY-MM-DD. Empty when the text does not say"), "about", Map.of("type", "string", "description", "One or two sentences on what it says")));
        var names = new ArrayList<>(known.types().keySet());
        names.add("");
        values.put("type", Map.of("type", "string", "enum", names, "description", "Empty when none fits"));
        var answer = assistant.draft("You help to file documents. Work out what this document is, in the language of the document. Today is " + known.today() + ". Tags in use: " + String.join(", ", known.tags()) + ".",
                known.text().substring(0, Math.min(LETTERS, known.text().length())), new Assistant.Shape("describe_document", "Says what the document is.", values, List.of("name", "type", "tags", "expires", "about")));
        var type = known.types().get(answer.path("type").asString(""));
        var tags = new ArrayList<String>();
        for (var t : answer.path("tags")) if (tags.size() < 5 && line(t.asString(""), 40) != null) tags.add(line(t.asString(""), 40));
        LocalDate expires = null;
        try {
            expires = LocalDate.parse(answer.path("expires").asString(""));
        } catch (DateTimeParseException none) {
            // Nothing said, or no date.
        }
        return new Suggested(line(answer.path("name").asString(""), 200), type, type == null ? null : answer.path("type").asString(), tags.isEmpty() ? null : tags, expires, line(answer.path("about").asString(""), 1000));
    }

    private static String line(String text, int most) {
        var clean = text.replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
        return clean.isEmpty() ? null : clean.length() > most ? clean.substring(0, most) : clean;
    }
}
