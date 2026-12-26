package com.modulyard.bookings.internal;

import static com.modulyard.bookings.Bookings.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** What a customer tells and agrees to before a visit. Answers may be private, so they are never in an email, a notification or the history. */
@Component
class VisitForms {

    record Question(UUID id, String question, String kind, List<String> choices, boolean needed) {}
    /** @param sentAt null until it is filled in */
    record Form(List<Question> questions, String agreement, OffsetDateTime sentAt) {}
    /** @param answers by the id of the question */
    record Sent(String name, Map<String, String> answers, boolean agreed) {}
    record Answer(String question, String answer) {}
    record Filled(String name, OffsetDateTime at, List<Answer> answers, String agreement) {}
    /** @param asked whether the service has a form at all */
    record State(boolean asked, Filled filled) {}

    private static final int LONGEST = 5000;

    private final DSLContext db;
    private final JsonMapper json;
    private final History history;

    VisitForms(DSLContext db, JsonMapper json, History history) {
        this.db = db;
        this.json = json;
        this.history = history;
    }

    static void check(Draft d) {
        var questions = d.lines("questions");
        if (questions.size() > 30) d.problem("questions", "Use at most 30 questions.");
        for (int i = 0; i < questions.size(); i++) {
            var q = questions.get(i);
            q.putIfAbsent("kind", "TEXT");
            boolean choice = "CHOICE".equals(q.get("kind"));
            if (choice && split((String) q.get("choices")).size() < 2) d.problem("questions." + i + ".choices", "Write at least two, with a comma between them.");
            if (!choice && q.get("choices") != null) d.problem("questions." + i + ".choices", "Only a question with choices has these.");
        }
    }
    private static List<String> split(String choices) { return choices == null ? List.of() : Arrays.stream(choices.split(",")).map(String::strip).filter(c -> !c.isEmpty()).distinct().toList(); }

    /** Null when nothing is asked. */
    Form form(UUID service, UUID booking) {
        var questions = db.resultQuery("SELECT id, question, kind, choices, needed FROM bookings.service_question WHERE parent_id = ?::uuid ORDER BY position", service)
                .fetch(r -> new Question(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), split(r.get(3, String.class)), r.get(4, Boolean.class)));
        var agreement = db.fetchSingle("SELECT nullif(btrim(agreement), '') FROM bookings.service WHERE id = ?::uuid", service).get(0, String.class);
        if (questions.isEmpty() && agreement == null) return null;
        var sent = db.fetchOne("SELECT sent_at FROM bookings.visit_form WHERE booking_id = ?::uuid", booking);
        return new Form(questions, agreement, sent == null ? null : sent.get(0, OffsetDateTime.class));
    }

    /** Whether the customer still has to fill it in. */
    boolean waits(UUID booking) {
        var service = db.fetchSingle("SELECT service_id FROM bookings.booking WHERE id = ?::uuid", booking).get(0, UUID.class);
        var form = form(service, booking);
        return form != null && form.sentAt() == null;
    }

    void send(Rec booking, Sent sent) {
        var form = form(booking.link("serviceId"), booking.id());
        if (form == null) throw Problem.notFound();
        var problems = new LinkedHashMap<String, String>();
        var name = sent.name() == null ? "" : sent.name().strip().replaceAll("\\s+", " ");
        if (name.isEmpty() || name.length() > 200) problems.put("name", "Enter your name.");
        var answers = new ArrayList<Answer>();
        for (var q : form.questions()) {
            var text = sent.answers() == null ? null : sent.answers().get(q.id().toString());
            text = text == null || text.isBlank() ? null : text.strip();
            if (text == null) {
                if (q.needed()) problems.put(q.id().toString(), "Please answer this.");
            } else if (text.length() > LONGEST) problems.put(q.id().toString(), "Use at most 5,000 characters.");
            else if (q.kind().equals("YES_NO") && !List.of("Yes", "No").contains(text) || q.kind().equals("CHOICE") && !q.choices().contains(text)) problems.put(q.id().toString(), "Choose one of the answers.");
            answers.add(new Answer(q.question(), text));
        }
        if (form.agreement() != null && !sent.agreed()) problems.put("agreed", "Tick this when you agree. If you do not, please contact us.");
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        db.execute("""
                INSERT INTO bookings.visit_form (company_id, booking_id, name, answers, agreement) VALUES (?::uuid, ?::uuid, ?, ?::jsonb, ?)
                    ON CONFLICT (company_id, booking_id) DO UPDATE SET name = excluded.name, answers = excluded.answers, agreement = excluded.agreement, sent_at = now()""",
                Actor.current().requireCompany(), booking.id(), name, json.writeValueAsString(answers), form.agreement());
        history.add(BOOKING, booking.id(), form.sentAt() == null ? "form filled in by the customer" : "form filled in again by the customer");
    }

    /** For staff who may see the booking. */
    State of(Rec booking) {
        var r = db.fetchOne("SELECT name, sent_at, answers, agreement FROM bookings.visit_form WHERE booking_id = ?::uuid", booking.id());
        return new State(form(booking.link("serviceId"), booking.id()) != null, r == null ? null
                : new Filled(r.get(0, String.class), r.get(1, OffsetDateTime.class), json.readValue(r.get(2, JSONB.class).data(), new TypeReference<List<Answer>>() {}), r.get(3, String.class)));
    }
}
