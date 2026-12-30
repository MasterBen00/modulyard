package com.modulyard.helpdesk.internal;

import com.modulyard.helpdesk.Helpdesk;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.Problem;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Customers ask and answer in the open. Everything they write waits until a colleague lets it through. */
@Configuration
class Community {

    private static final String[] STATES = {"WAITING", "Waiting for a check", "PUBLIC", "Public", "HIDDEN", "Hidden"};
    private static final int MOST_ANSWERS = 100;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Settings settings;
    private final Addresses addresses;
    private final Jobs jobs;

    Community(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Settings settings, Addresses addresses, Jobs jobs) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.settings = settings;
        this.addresses = addresses;
        this.jobs = jobs;
    }

    @Bean
    static PersonalData communityData() {
        return new PersonalData(PersonalData.Place.of("Questions in the help centre", "helpdesk.question").where("lower(t.author_email) = who.email").erase("author_name = 'Erased'", "author_email"),
                PersonalData.Place.of("Answers in the help centre", "helpdesk.question_answer").where("lower(t.author_email) = who.email").erase("author_name = 'Erased'", "author_email"));
    }

    static Watch waiting(DSLContext db) {
        return new Watch("helpdesk.community", "Questions and answers to check", Watch.Kind.UNUSUAL, "Customers wrote them in the help centre. Nobody sees them before you let them through.", Helpdesk.QUESTION + ".edit",
                day -> Watch.rows(db, Helpdesk.QUESTION, "SELECT q.title, q.id FROM helpdesk.question q WHERE q.archived_at IS NULL AND (q.state = 'WAITING' OR q.state = 'PUBLIC' AND EXISTS (SELECT 1 FROM helpdesk.question_answer a WHERE a.parent_id = q.id AND a.state = 'WAITING')) ORDER BY q.asked_at"));
    }

    @Bean
    RecordType helpQuestion() {
        return new RecordType(Helpdesk.QUESTION, "Community question", "Community questions", "helpdesk.question", "title", Field.text("title", "Question").asRequired().searchable(), Field.choice("state", "State", STATES).startingWith("WAITING"),
                Field.text("topic", "Topic"), Field.of("askedAt", "Asked", Kind.MOMENT).asReadOnly(), Field.of("body", "More about it", Kind.LONG_TEXT).searchable().hiddenInList(), Field.text("authorName", "Asked by"),
                Field.of("authorEmail", "Email", Kind.EMAIL).hiddenInList(), Field.of("same", "Others with this question", Kind.WHOLE_NUMBER).asReadOnly(), Field.of("closed", "No more answers", Kind.YES_NO).hiddenInList(),
                Field.lines("answers", "Answers", "helpdesk.question_answer", Field.of("body", "Answer", Kind.LONG_TEXT).asRequired(), Field.choice("state", "State", STATES), Field.of("best", "Best answer", Kind.YES_NO), Field.text("authorName", "Written by"),
                        Field.of("authorEmail", "Email", Kind.EMAIL), Field.of("fromUs", "From us", Kind.YES_NO), Field.of("answeredAt", "When", Kind.MOMENT), Field.of("told", "Asker was told", Kind.YES_NO)))
                .sortedBy("-askedAt").beforeSave(this::check).afterSave(this::tell)
                .action(new RecordType.Action("publish", "Make public", Helpdesk.QUESTION + ".edit", false, r -> !r.is("state", "PUBLIC") || r.lines("answers").stream().anyMatch(a -> "WAITING".equals(a.get("state"))), this::publish));
    }

    private void check(Draft d) {
        d.setIfEmpty("askedAt", OffsetDateTime.now());
        d.setIfEmpty("authorName", ourName());
        d.setIfEmpty("state", "WAITING");
        var lines = d.lines("answers");
        if (lines.size() > MOST_ANSWERS) d.problem("answers", "Keep at most " + MOST_ANSWERS + " answers.");
        boolean best = false;
        for (int i = 0; i < lines.size(); i++) {
            var a = lines.get(i);
            // What a colleague adds here is an answer from the company, and needs no check.
            if (a.get("authorName") == null) {
                a.put("authorName", ourName());
                a.put("fromUs", true);
                if (a.get("state") == null) a.put("state", "PUBLIC");
            }
            if (a.get("state") == null) a.put("state", "WAITING");
            if (a.get("answeredAt") == null) a.put("answeredAt", OffsetDateTime.now());
            if (!Boolean.TRUE.equals(a.get("best"))) continue;
            if (best) d.problem("answers." + i + ".best", "Only one answer can be the best.");
            else if (!"PUBLIC".equals(a.get("state"))) d.problem("answers." + i + ".best", "Make this answer public first.");
            best = true;
        }
    }

    private String ourName() {
        var me = Actor.current().userId();
        var name = me == null ? null : db.resultQuery("SELECT split_part(name, ' ', 1) FROM platform.app_user WHERE id = ?::uuid", me).fetchOne(0, String.class);
        return name == null ? companies.get().name() : name;
    }

    private void publish(Rec q) {
        records.getObject().change(Helpdesk.QUESTION, q.id(), q.version(), Map.of("state", "PUBLIC", "answers", q.lines("answers").stream().map(a -> {
            var next = new java.util.HashMap<>(a);
            if ("WAITING".equals(a.get("state"))) next.put("state", "PUBLIC");
            return next;
        }).toList()));
    }

    /** One email for each answer that became public, to the person who asked. */
    private void tell(Rec q) {
        if (!q.is("state", "PUBLIC")) return;
        var fresh = db.fetch("UPDATE helpdesk.question_answer SET told = true WHERE parent_id = ?::uuid AND state = 'PUBLIC' AND NOT told RETURNING author_name, body, author_email", q.id());
        var to = q.text("authorEmail");
        if (to == null || !settings.get().communityOpen()) return;
        var stop = db.fetchSingle("SELECT stop_key FROM helpdesk.question WHERE id = ?::uuid", q.id()).get(0, UUID.class);
        for (var a : fresh) if (!to.equalsIgnoreCase(a.get(2, String.class))) jobs.add(Email.KIND, new Email(to, "An answer to: " + q.text("title").replaceAll("\\s+", " "),
                a.get(0) + " answered your question at " + companies.get().name() + ":\n\n" + a.get(1) + "\n\nRead everything:\n" + place(q.id()) + "\n\nNo more emails about this question:\n" + place(q.id()) + "?stop=" + stop + "\n"));
    }

    private String place(UUID id) { return addresses.helpPage() + "/questions/" + id; }

    record Short(UUID id, String title, String topic, long answers, boolean solved, int same) {}
    record Listed(String company, List<Short> questions) {}
    record Answer(UUID id, String name, String text, boolean fromUs, boolean best, OffsetDateTime at) {}
    record Question(String company, String title, String text, String topic, String name, OffsetDateTime at, int same, boolean closed, List<Answer> answers) {}
    /** @param website a trap: people do not see this field, but programs fill it in */
    record Written(String name, String email, String title, String text, String website) {}
    record Stop(UUID key) {}

    private void needOpen() { if (!settings.get().communityOpen()) throw Problem.notFound(); }

    private void needQuestion(UUID id) {
        needOpen();
        if (db.fetchOne("SELECT 1 FROM helpdesk.question WHERE id = ?::uuid AND state = 'PUBLIC' AND archived_at IS NULL LIMIT 1", id) == null) throw Problem.notFound();
    }

    private Listed list(String search) {
        needOpen();
        var words = search.strip().substring(0, Math.min(search.strip().length(), 200));
        // Somebody who types a whole sentence should also find what shares only some of its words.
        return new Listed(companies.get().name(), db.resultQuery("""
                SELECT q.id, q.title, q.topic, (SELECT count(*) FROM helpdesk.question_answer a WHERE a.parent_id = q.id AND a.state = 'PUBLIC'), EXISTS (SELECT 1 FROM helpdesk.question_answer a WHERE a.parent_id = q.id AND a.best AND a.state = 'PUBLIC'), q.same
                  FROM helpdesk.question q, to_tsquery('english', regexp_replace(plainto_tsquery('english', ?)::text, '&', '|', 'g')) w
                 WHERE q.state = 'PUBLIC' AND q.archived_at IS NULL AND (? = '' OR q.words @@ w) ORDER BY ts_rank(q.words, w) DESC, q.asked_at DESC, q.id LIMIT 50""", words, words)
                .fetch(r -> new Short(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Long.class), r.get(4, Boolean.class), r.get(5, Integer.class))));
    }

    private Question question(UUID id) {
        needQuestion(id);
        var answers = db.resultQuery("SELECT id, author_name, body, from_us, best, answered_at FROM helpdesk.question_answer WHERE parent_id = ?::uuid AND state = 'PUBLIC' ORDER BY best DESC, answered_at, id", id)
                .fetch(r -> new Answer(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class), r.get(4, Boolean.class), r.get(5, OffsetDateTime.class)));
        return db.fetchSingle("SELECT title, body, topic, author_name, asked_at, same, closed FROM helpdesk.question WHERE id = ?::uuid", id).map(r -> new Question(companies.get().name(), r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class),
                r.get(4, OffsetDateTime.class), r.get(5, Integer.class), r.get(6, Boolean.class), answers));
    }

    private static String email(Written w) {
        var email = OpenHelpController.optional(w.email(), "email", 254);
        if (email != null && !email.matches("[^\\s@<>\",;:]+@[^\\s@<>\",;:]+\\.[^\\s@<>\",;:]+")) throw Problem.invalidField("email", "Enter a complete email address.");
        return email == null ? null : email.toLowerCase(Locale.ROOT);
    }

    private void ask(Written w) {
        needOpen();
        if (w.website() != null && !w.website().isBlank()) return;
        var values = new java.util.HashMap<String, Object>(Map.of("title", OpenHelpController.needed(w.title(), "title", 200, "Write your question."), "authorName", OpenHelpController.needed(w.name(), "name", 60, "Enter a name. Everybody can see it.")));
        values.put("body", OpenHelpController.optional(w.text(), "text", 5000));
        values.put("authorEmail", email(w));
        Actor.withModuleRights(() -> records.getObject().make(Helpdesk.QUESTION, values));
    }

    private void answer(UUID id, Written w) {
        needQuestion(id);
        if (w.website() != null && !w.website().isBlank()) return;
        var name = OpenHelpController.needed(w.name(), "name", 60, "Enter a name. Everybody can see it.");
        var text = OpenHelpController.needed(w.text(), "text", 5000, "Write your answer first.");
        // Counting the version up as well, so a colleague who has this question open does not save over the new answer.
        if (db.execute("UPDATE helpdesk.question SET version = version + 1, updated_at = now() WHERE id = ?::uuid AND NOT closed", id) == 0) throw Problem.conflict("This question takes no more answers.");
        int already = db.fetchSingle("SELECT count(*) FROM helpdesk.question_answer WHERE parent_id = ?::uuid", id).get(0, Integer.class);
        if (already >= MOST_ANSWERS) throw Problem.conflict("This question takes no more answers.");
        db.execute("INSERT INTO helpdesk.question_answer (company_id, parent_id, position, body, author_name, author_email) SELECT ?::uuid, ?::uuid, coalesce(max(position), 0) + 1, ?, ?, ? FROM helpdesk.question_answer WHERE parent_id = ?::uuid", Actor.current().requireCompany(), id, text, name, email(w), id);
    }

    @RestController
    @RequestMapping("/api/open/helpdesk/{company}/questions")
    static class Web {

        private final Community community;
        private final OpenHelpController open;
        private final DSLContext db;

        Web(Community community, OpenHelpController open, DSLContext db) {
            this.community = community;
            this.open = open;
            this.db = db;
        }

        @GetMapping
        Listed list(@PathVariable UUID company, @RequestParam(defaultValue = "") String search, HttpServletRequest request) { return open.in(company, "view", request, () -> community.list(search)); }

        @GetMapping("/{id}")
        Question one(@PathVariable UUID company, @PathVariable UUID id, HttpServletRequest request) { return open.in(company, "view", request, () -> community.question(id)); }

        @PostMapping
        void ask(@PathVariable UUID company, @RequestBody Written written, HttpServletRequest request) {
            open.in(company, "form", request, () -> {
                community.ask(written);
                return null;
            });
        }

        @PostMapping("/{id}/answers")
        void answer(@PathVariable UUID company, @PathVariable UUID id, @RequestBody Written written, HttpServletRequest request) {
            open.in(company, "form", request, () -> {
                community.answer(id, written);
                return null;
            });
        }

        @PostMapping("/{id}/same")
        void same(@PathVariable UUID company, @PathVariable UUID id, HttpServletRequest request) {
            open.in(company, "feedback", request, () -> {
                community.needQuestion(id);
                return db.execute("UPDATE helpdesk.question SET same = same + 1 WHERE id = ?::uuid", id);
            });
        }

        /** The same answer for a wrong key, so nobody learns anything from trying. */
        @PostMapping("/{id}/stop")
        void stop(@PathVariable UUID company, @PathVariable UUID id, @RequestBody Stop stop, HttpServletRequest request) {
            open.in(company, "feedback", request, () -> db.execute("UPDATE helpdesk.question SET author_email = NULL, version = version + 1 WHERE id = ?::uuid AND stop_key = ?::uuid", id, stop.key()));
        }
    }
}
