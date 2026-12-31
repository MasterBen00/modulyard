package com.modulyard.projects.internal;

import static com.modulyard.projects.Projects.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Forms with own questions. What somebody sends becomes a task, and they hear when it is done. */
@Configuration
class RequestForms {

    private static final int LONGEST = 5000;

    @Bean
    RecordType projectRequestForm() {
        return RecordType.forSetUp(REQUEST_FORM, "Request form", "Request forms", "projects.request_form", "name", Field.text("name", "Name").asRequired().searchable(), Field.of("intro", "Text under the heading", Kind.LONG_TEXT).hiddenInList(),
                Field.link("projectId", "Makes tasks in", PROJECT).asRequired(), Field.link("userId", "For this person", Field.MEMBER), Field.choice("priority", "Priority", "LOW", "Low", "NORMAL", "Normal", "HIGH", "High", "URGENT", "Urgent").startingWith("NORMAL").asRequired(),
                Field.of("dueDays", "Due after days", Kind.WHOLE_NUMBER).hiddenInList(),
                Field.lines("questions", "Questions", "projects.request_question", Field.text("name", "Question").asRequired(), Field.choice("kind", "Answer", "TEXT", "Short text", "LONG", "Long text", "NUMBER", "Number", "DATE", "Date", "CHOICE", "One of these", "YES_NO", "Yes or no").asRequired(),
                        Field.text("choices", "Choices, with commas between"), Field.of("needed", "Must be answered", Kind.YES_NO)),
                Field.of("checklist", "Checklist of the task, one on each line", Kind.LONG_TEXT).hiddenInList(), Field.of("thanks", "Shown after sending", Kind.LONG_TEXT).startingWith("Thank you. We will tell you when it is done.").hiddenInList(),
                Field.of("open", "People without a login may use it", Kind.YES_NO), Field.text("code", "Code in the address").asReadOnly().hiddenInList()).beforeSave(RequestForms::check);
    }

    private static void check(Draft d) {
        if (d.isNew()) d.set("code", Tokens.make());
        d.setIfEmpty("thanks", "Thank you. We will tell you when it is done.");
        if (d.get("dueDays") instanceof Number n && (n.intValue() < 0 || n.intValue() > 366)) d.problem("dueDays", "Use between 0 and 366.");
        if (d.lines("questions").size() > 50) d.problem("questions", "Use at most 50 questions.");
        if (lines(d.text("checklist")).size() > 50) d.problem("checklist", "Use at most 50 lines.");
        int i = 0;
        for (var q : d.lines("questions")) {
            if ("CHOICE".equals(q.get("kind")) && choices((String) q.get("choices")).size() < 2) d.problem("questions." + i + ".choices", "Write at least two, with commas between.");
            i++;
        }
    }

    private static List<String> lines(String text) { return text == null ? List.of() : text.lines().map(String::strip).filter(l -> !l.isEmpty()).toList(); }
    private static List<String> choices(String text) { return text == null ? List.of() : Arrays.stream(text.split(",")).map(String::strip).filter(c -> !c.isEmpty()).distinct().toList(); }

    /** Tells whoever asked, once. */
    static void done(DSLContext db, Jobs jobs, Notifications notifications, Company.Current companies, Rec task) {
        if (!task.is("state", "DONE")) return;
        var asked = db.fetchOne("UPDATE projects.request SET told_at = now() WHERE task_id = ?::uuid AND told_at IS NULL RETURNING user_id, name, email", task.id());
        if (asked == null) return;
        if (asked.get(0) != null) notifications.send(Notifications.Kind.ALERT, List.of(asked.get(0, UUID.class)), "Done: " + task.text("name"), TASK, task.id());
        else if (asked.get(2) != null) jobs.add(Email.KIND, new Email(asked.get(2, String.class), "Done: " + task.text("name").replaceAll("\\s+", " "), "Hello " + asked.get(1) + ",\n\nwhat you asked for is done: " + task.text("name") + "\n\n" + companies.get().name()));
    }

    record Question(UUID id, String name, String kind, List<String> choices, boolean needed) {}
    record Form(UUID id, String company, String name, String intro, List<Question> questions) {}
    record Listed(UUID id, String name, String intro) {}
    record Sent(String title, String name, String email, Map<UUID, String> answers, String website) {}
    record Thanks(String text, UUID task) {}

    @RestController
    static class Web {

        private final DSLContext db;
        private final TransactionTemplate transaction;
        private final Company.Current companies;
        private final Throttle throttle;
        private final Records records;

        Web(DSLContext db, TransactionTemplate transaction, Company.Current companies, Throttle throttle, Records records) {
            this.db = db;
            this.transaction = transaction;
            this.companies = companies;
            this.throttle = throttle;
            this.records = records;
        }

        // ---- everybody with a login who may see the forms

        @GetMapping("/api/projects/ask")
        @Transactional(readOnly = true)
        public List<Listed> forms() {
            Actor.current().require(REQUEST_FORM + ".view");
            return db.resultQuery("SELECT f.id, f.name, f.intro FROM projects.request_form f JOIN projects.project p ON p.id = f.project_id WHERE f.archived_at IS NULL AND p.archived_at IS NULL ORDER BY f.name LIMIT 200").fetch(r -> new Listed(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class)));
        }

        @GetMapping("/api/projects/ask/{id}")
        @Transactional(readOnly = true)
        public Form form(@PathVariable UUID id) {
            Actor.current().require(REQUEST_FORM + ".view");
            return shown("id = ?::uuid", id);
        }

        @PostMapping("/api/projects/ask/{id}")
        @Transactional
        public Thanks ask(@PathVariable UUID id, @RequestBody Sent sent) {
            Actor.current().require(REQUEST_FORM + ".view");
            var me = Actor.current().userId();
            return make(shown("id = ?::uuid", id), sent, db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", me).get(0, String.class), null, me);
        }

        // ---- from outside

        private <T> T inside(String code, HttpServletRequest request, Supplier<T> work) {
            throttle.use("project request", request.getRemoteAddr(), 200);
            try (var ignored = Actor.enter(Actor.system(Tokens.company(code)))) {
                return transaction.execute(s -> {
                    if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'projects' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                    return work.get();
                });
            }
        }

        @GetMapping("/api/open/projects/ask/{code}")
        ResponseEntity<Form> open(@PathVariable String code, HttpServletRequest request) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inside(code, request, () -> shown("open AND code = ?", code))); }

        @PostMapping("/api/open/projects/ask/{code}")
        Thanks send(@PathVariable String code, @RequestBody Sent sent, HttpServletRequest request) {
            return inside(code, request, () -> {
                var form = shown("open AND code = ?", code);
                if (sent.website() != null && !sent.website().isBlank()) return new Thanks("Thank you.", null);
                var problems = new LinkedHashMap<String, String>();
                var name = sent.name() == null ? "" : sent.name().replaceAll("\\s+", " ").strip();
                var email = sent.email() == null ? "" : sent.email().strip();
                if (name.isEmpty() || name.length() > 200) problems.put("name", "Enter your name.");
                if (email.length() > 254 || !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) problems.put("email", "Enter a complete email address.");
                problems.putAll(problems(form, sent));
                if (!problems.isEmpty()) throw Problem.invalidFields(problems);
                throttle.use("project request " + form.id(), request.getRemoteAddr(), 20);
                return new Thanks(make(form, sent, name, email, null).text(), null);
            });
        }

        // ---- both

        private Form shown(String which, Object value) {
            var f = db.fetchOne("SELECT id, name, intro FROM projects.request_form WHERE archived_at IS NULL AND " + which, value);
            if (f == null) throw Problem.notFound();
            return new Form(f.get(0, UUID.class), companies.get().name(), f.get(1, String.class), f.get(2, String.class),
                    db.resultQuery("SELECT id, name, kind, choices, needed FROM projects.request_question WHERE parent_id = ?::uuid ORDER BY position", f.get(0)).fetch(r -> new Question(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(2).equals("CHOICE") ? choices(r.get(3, String.class)) : List.of(), r.get(4, Boolean.class))));
        }

        private static String answer(Sent sent, Question q) {
            var given = sent.answers() == null ? null : sent.answers().get(q.id());
            return given == null || given.isBlank() ? null : given.strip();
        }

        private static Map<String, String> problems(Form form, Sent sent) {
            var problems = new LinkedHashMap<String, String>();
            if (sent.title() == null || sent.title().isBlank() || sent.title().strip().length() > 200) problems.put("title", "Say in a few words what you need.");
            for (var q : form.questions()) {
                var a = answer(sent, q);
                var wrong = a == null ? (q.needed() ? "Fill this in." : null) : switch (q.kind()) {
                    case "TEXT" -> a.length() > 500 ? "Use at most 500 characters." : null;
                    case "LONG" -> a.length() > LONGEST ? "Use at most 5,000 characters." : null;
                    case "NUMBER" -> a.matches("-?\\d{1,15}(\\.\\d{1,6})?") ? null : "Enter a number.";
                    case "DATE" -> day(a) == null ? "Choose a day." : null;
                    case "CHOICE" -> q.choices().contains(a) ? null : "Choose one of these.";
                    default -> a.equals("Yes") || a.equals("No") ? null : "Choose yes or no.";
                };
                if (wrong != null) problems.put(q.id().toString(), wrong);
            }
            return problems;
        }

        private static LocalDate day(String text) {
            try {
                return LocalDate.parse(text);
            } catch (java.time.DateTimeException e) {
                return null;
            }
        }

        private Thanks make(Form form, Sent sent, String name, String email, UUID user) {
            var problems = problems(form, sent);
            if (!problems.isEmpty()) throw Problem.invalidFields(problems);
            var f = db.fetchSingle("SELECT project_id, user_id, priority, due_days, checklist, thanks FROM projects.request_form WHERE id = ?::uuid", form.id());
            var text = new ArrayList<String>();
            for (var q : form.questions()) {
                var a = answer(sent, q);
                if (a != null) text.add(q.name() + (a.contains("\n") ? "\n" : q.name().endsWith("?") ? " " : ": ") + (q.kind().equals("DATE") ? companies.get().date(day(a)) : q.kind().equals("NUMBER") ? companies.get().number(new BigDecimal(a)) : a));
            }
            text.add("Asked by " + name + (email == null ? "" : ", " + email) + " with the form \"" + form.name() + "\".");
            var values = new HashMap<String, Object>(Map.of("name", sent.title().replaceAll("\\s+", " ").strip(), "projectId", f.get(0), "priority", f.get(2), "description", String.join("\n\n", text), "checklist", lines(f.get(4, String.class)).stream().map(l -> Map.of("text", l)).toList()));
            if (f.get(3) != null) values.put("dueOn", companies.get().today().plusDays(f.get(3, Integer.class)));
            if (f.get(1) != null) values.put("people", List.of(Map.of("userId", f.get(1))));
            if (user != null) values.put("ownerId", user);
            return Actor.withModuleRights(() -> {
                var task = records.make(TASK, values);
                db.execute("INSERT INTO projects.request (company_id, form_id, task_id, user_id, name, email) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?::uuid, ?, ?)", form.id(), task, user, name, email);
                return new Thanks(f.get(5, String.class), task);
            });
        }
    }
}
