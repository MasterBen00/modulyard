package com.modulyard.marketing.internal;

import static com.modulyard.marketing.Marketing.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/** Questions to anybody who has the address. Who answered is not kept, not even for the owner. */
@Component
class Surveys {

    record Question(UUID id, String question, String kind, List<String> choices, boolean needed) {}
    record Survey(UUID id, String title, String about, String thanks, List<Question> questions) {}
    /** @param answers by the id of the question @param website a trap for programs */
    record Sent(Map<String, String> answers, String website) {}
    record Count(String answer, long number) {}
    /** @param score the customer score of a 0 to 10 question, from -100 to 100 @param texts the newest written answers */
    record Result(String question, String kind, long answers, BigDecimal average, Integer score, List<Count> counts, List<String> texts) {}
    record Results(String address, boolean open, long replies, List<Result> questions) {}

    private static final int MOST_TEXTS = 100;

    private final DSLContext db;
    private final Company.Current companies;
    private final Addresses addresses;

    Surveys(DSLContext db, Company.Current companies, Addresses addresses) {
        this.db = db;
        this.companies = companies;
        this.addresses = addresses;
    }

    private static List<String> choices(String kind, String own) {
        return switch (kind) {
            case "SCORE" -> IntStream.rangeClosed(0, 10).mapToObj(String::valueOf).toList();
            case "STARS" -> List.of("1", "2", "3", "4", "5");
            case "YES_NO" -> List.of("Yes", "No");
            case "CHOICE" -> own == null ? List.of() : Arrays.stream(own.split(",")).map(String::strip).filter(c -> !c.isEmpty()).distinct().toList();
            default -> List.of();
        };
    }

    private static void check(Draft d) {
        if (d.isNew()) d.set("code", Addresses.code());
        d.setIfEmpty("thanks", "Thank you for your answers.");
        var questions = d.lines("questions");
        if (questions.isEmpty()) d.problem("questions", "Add at least one question.");
        if (questions.size() > 30) d.problem("questions", "Use at most 30 questions.");
        for (int i = 0; i < questions.size(); i++) {
            var q = questions.get(i);
            boolean choice = "CHOICE".equals(q.get("kind"));
            if (choice && choices("CHOICE", (String) q.get("choices")).size() < 2) d.problem("questions." + i + ".choices", "Write at least two, with a comma between them.");
            if (!choice && q.get("choices") != null) d.problem("questions." + i + ".choices", "Only a question with choices has these.");
        }
    }

    Survey open(String code) {
        var r = db.fetchOne("SELECT id, title, about, thanks FROM marketing.survey WHERE code = ? AND open AND archived_at IS NULL", code);
        if (r == null) throw Problem.notFound();
        return new Survey(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class),
                db.resultQuery("SELECT id, question, kind, choices, needed FROM marketing.survey_question WHERE parent_id = ?::uuid ORDER BY position", r.get(0))
                        .fetch(q -> new Question(q.get(0, UUID.class), q.get(1, String.class), q.get(2, String.class), choices(q.get(2, String.class), q.get(3, String.class)), q.get(4, Boolean.class))));
    }

    void receive(Survey survey, Sent sent) {
        var problems = new LinkedHashMap<String, String>();
        var answers = new LinkedHashMap<Question, String>();
        for (var q : survey.questions()) {
            var text = sent.answers() == null ? null : sent.answers().get(q.id().toString());
            if (text == null || text.isBlank()) {
                if (q.needed()) problems.put(q.id().toString(), "Please answer this.");
            } else if (!q.kind().equals("TEXT") && !q.choices().contains(text)) problems.put(q.id().toString(), "Choose one of the answers.");
            else if (text.length() > 5000) problems.put(q.id().toString(), "Use at most 5,000 characters.");
            else answers.put(q, text.strip().replace("\u0000", ""));
        }
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        if (answers.isEmpty()) throw Problem.invalid("Please answer at least one question.");
        var reply = UUID.randomUUID();
        answers.forEach((q, text) -> db.execute("INSERT INTO marketing.survey_answer (company_id, survey_id, reply_id, day, question, kind, answer) VALUES (?::uuid, ?::uuid, ?::uuid, ?::date, ?, ?, ?)",
                Actor.current().requireCompany(), survey.id(), reply, companies.get().today(), q.question(), q.kind(), text));
    }

    Results results(UUID id, String code, boolean open) {
        // First the questions as they are now, then those that were asked before.
        var asked = db.resultQuery("""
                SELECT x.question, x.kind, min(x.place) FROM (SELECT question, kind, position AS place FROM marketing.survey_question WHERE parent_id = ?::uuid
                    UNION ALL SELECT DISTINCT question, kind, 1000 FROM marketing.survey_answer WHERE survey_id = ?::uuid) x GROUP BY 1, 2 ORDER BY 3, 1""", id, id).fetch();
        var results = new ArrayList<Result>();
        for (var q : asked) {
            String question = q.get(0, String.class), kind = q.get(1, String.class);
            if (kind.equals("TEXT")) {
                // In the order of their random ids, so the order of arrival tells nothing about who wrote it.
                var texts = db.fetch("SELECT answer FROM marketing.survey_answer WHERE survey_id = ?::uuid AND question = ? AND kind = ? ORDER BY day DESC, id LIMIT ?", id, question, kind, MOST_TEXTS).getValues(0, String.class);
                results.add(new Result(question, kind, db.fetchSingle("SELECT count(*) FROM marketing.survey_answer WHERE survey_id = ?::uuid AND question = ? AND kind = ?", id, question, kind).get(0, Long.class), null, null, List.of(), texts));
                continue;
            }
            var found = new LinkedHashMap<String, Long>();
            for (var c : kind.equals("CHOICE") ? choices(kind, db.fetch("SELECT choices FROM marketing.survey_question WHERE parent_id = ?::uuid AND question = ? AND kind = 'CHOICE'", id, question).getValues(0, String.class).stream().findFirst().orElse(null)) : choices(kind, null)) found.put(c, 0L);
            for (var r : db.fetch("SELECT answer, count(*) FROM marketing.survey_answer WHERE survey_id = ?::uuid AND question = ? AND kind = ? GROUP BY 1 ORDER BY 2 DESC, 1", id, question, kind)) found.put(r.get(0, String.class), r.get(1, Long.class));
            long all = found.values().stream().mapToLong(Long::longValue).sum();
            BigDecimal average = null;
            Integer score = null;
            if (all > 0 && (kind.equals("SCORE") || kind.equals("STARS"))) {
                long sum = found.entrySet().stream().mapToLong(e -> Long.parseLong(e.getKey()) * e.getValue()).sum();
                average = BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(all), 1, RoundingMode.HALF_UP);
                // People who say 9 or 10, less those who say 0 to 6, in percent.
                if (kind.equals("SCORE")) score = BigDecimal.valueOf(100 * (found.get("9") + found.get("10") - IntStream.rangeClosed(0, 6).mapToLong(n -> found.get(String.valueOf(n))).sum())).divide(BigDecimal.valueOf(all), 0, RoundingMode.HALF_UP).intValue();
            }
            results.add(new Result(question, kind, all, average, score, found.entrySet().stream().map(e -> new Count(e.getKey(), e.getValue())).toList(), List.of()));
        }
        return new Results(addresses.survey(code), open, db.fetchSingle("SELECT count(DISTINCT reply_id) FROM marketing.survey_answer WHERE survey_id = ?::uuid", id).get(0, Long.class), results);
    }

    @Configuration
    static class Types {
        @Bean
        RecordType marketingSurvey() {
            return new RecordType(SURVEY, "Survey", "Surveys", "marketing.survey", "name", Field.text("name", "Name").asRequired().searchable(), Field.text("title", "Heading on the page").asRequired(), Field.of("open", "Open for answers", Kind.YES_NO),
                    Field.of("about", "Text below the heading", Kind.LONG_TEXT).hiddenInList(),
                    Field.lines("questions", "Questions", "marketing.survey_question", Field.text("question", "Question").asRequired(), Field.choice("kind", "Answer", "SCORE", "0 to 10, would recommend us", "STARS", "1 to 5 stars", "YES_NO", "Yes or no", "CHOICE", "One of these", "TEXT", "Text").startingWith("SCORE").asRequired(),
                            Field.text("choices", "Choices, with commas between"), Field.of("needed", "Must be answered", Kind.YES_NO)),
                    Field.of("thanks", "Shown after sending", Kind.LONG_TEXT).startingWith("Thank you for your answers.").hiddenInList(), Field.text("code", "Code in the address").asReadOnly().hiddenInList())
                    .beforeSave(Surveys::check);
        }
    }
}
