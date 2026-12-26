package com.modulyard.reports.internal;

import com.modulyard.platform.ActAs;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.reports.Report;
import com.modulyard.platform.reports.ReportFiles;
import com.modulyard.platform.reports.ReportRunner;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** Reports by email. Each person gets what they may see on the day it is sent, or nothing. */
@RestController
@RequestMapping("/api/report-emails")
class Schedules {

    /** Larger files do not go through every mail server. */
    private static final int MOST_BYTES = 8_000_000;

    record View(UUID id, boolean mine, String owner, String title, String report, UUID savedId, Map<String, String> answers, String preset, String format, String every, Integer onDay, List<UUID> receivers, List<String> names, boolean paused, LocalDate lastOn, String problem, String place) {}
    record Change(String report, UUID savedId, Map<String, String> answers, @NotBlank(message = "Choose the days.") String preset, @NotBlank(message = "Choose a kind of file.") String format, @NotBlank(message = "Choose how often.") String every, Integer onDay,
            @NotNull @NotEmpty(message = "Choose at least one person.") @Size(max = 50, message = "Choose at most 50 people.") List<UUID> receivers, boolean paused, String place) {
        boolean server() { return "SERVER".equals(place); }
    }
    record Payload(UUID schedule, UUID receiver, LocalDate day) {}
    record Person(UUID id, String name) {}

    private final DSLContext db;
    private final JsonMapper json;
    private final ReportRunner reports;
    private final SavedReports saved;
    private final Company.Current companies;
    private final Connections connections;

    Schedules(DSLContext db, JsonMapper json, ReportRunner reports, SavedReports saved, Company.Current companies, Connections connections) {
        this.connections = connections;
        this.db = db;
        this.json = json;
        this.reports = reports;
        this.saved = saved;
        this.companies = companies;
    }

    /** Your own, and those others send to you, so nobody is surprised by a mail. */
    @GetMapping
    @Transactional(readOnly = true)
    public List<View> all() {
        var me = Actor.current().userId();
        Actor.current().requireCompany();
        var titles = new HashMap<String, String>();
        reports.all().forEach(r -> titles.put(r.key(), r.title()));
        return db.fetch("""
                SELECT s.id, s.owner_id, u.name, s.report, s.saved_id, r.name, s.answers::text, s.preset, s.format, s.every, s.on_day, s.receivers, s.paused, s.last_on, s.problem,
                       (SELECT array_agg(p.name ORDER BY p.name) FROM platform.app_user p WHERE p.id = ANY (s.receivers)), s.place FROM reports.schedule s JOIN platform.app_user u ON u.id = s.owner_id LEFT JOIN reports.saved_report r ON r.id = s.saved_id
                 WHERE s.owner_id = ?::uuid OR ?::uuid = ANY (s.receivers) ORDER BY s.id""", me, me).map(r -> new View(r.get(0, UUID.class), r.get(1, UUID.class).equals(me), r.get(2, String.class),
                r.get(5) != null ? r.get(5, String.class) : titles.getOrDefault(r.get(3, String.class), "A report you may not see"), r.get(3, String.class), r.get(4, UUID.class), answers(r.get(6, String.class)), r.get(7, String.class), r.get(8, String.class),
                r.get(9, String.class), r.get(10, Integer.class), List.of(r.get(11, UUID[].class)), List.of(r.get(15, String[].class)), r.get(12, Boolean.class), r.get(13, LocalDate.class), r.get(14, String.class), r.get(16, String.class)));
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> answers(String text) { return json.readValue(text, Map.class); }

    @GetMapping("/people")
    @Transactional(readOnly = true)
    public List<Person> people() {
        var others = Actor.current().can(ReportsModule.SHARE) || Actor.current().can(ReportsModule.TARGETS);
        return db.fetch("SELECT u.id, u.name FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id WHERE m.company_id = ?::uuid AND m.active AND (? OR u.id = ?::uuid) ORDER BY lower(u.name)", Actor.current().requireCompany(), others, Actor.current().userId())
                .map(r -> new Person(r.get(0, UUID.class), r.get(1, String.class)));
    }

    @PostMapping
    @Transactional
    public Map<String, UUID> add(@Valid @RequestBody Change c) {
        check(c);
        return Map.of("id", db.fetchSingle("INSERT INTO reports.schedule (company_id, owner_id, report, saved_id, answers, preset, format, every, on_day, receivers, paused, place) VALUES (?::uuid, ?::uuid, ?, ?::uuid, ?::jsonb, ?, ?, ?, ?, ?::uuid[], ?, ?) RETURNING id",
                Actor.current().requireCompany(), Actor.current().userId(), c.report(), c.savedId(), given(c), c.preset(), c.format(), c.every(), c.onDay(), c.receivers().toArray(UUID[]::new), c.paused(), c.server() ? "SERVER" : "EMAIL").get(0, UUID.class));
    }

    @PutMapping("/{id}")
    @Transactional
    public void change(@PathVariable UUID id, @Valid @RequestBody Change c) {
        mine(id);
        check(c);
        db.execute("UPDATE reports.schedule SET report = ?, saved_id = ?::uuid, answers = ?::jsonb, preset = ?, format = ?, every = ?, on_day = ?, receivers = ?::uuid[], paused = ?, place = ?, problem = NULL WHERE id = ?::uuid",
                c.report(), c.savedId(), given(c), c.preset(), c.format(), c.every(), c.onDay(), c.receivers().toArray(UUID[]::new), c.paused(), c.server() ? "SERVER" : "EMAIL", id);
    }

    /** People who get it can stop it for themselves. */
    @DeleteMapping("/{id}")
    @Transactional
    public void remove(@PathVariable UUID id) {
        var me = Actor.current().userId();
        if (db.execute("DELETE FROM reports.schedule WHERE id = ?::uuid AND (owner_id = ?::uuid OR receivers = ARRAY[?::uuid])", id, me, me) > 0) return;
        if (db.execute("UPDATE reports.schedule SET receivers = array_remove(receivers, ?::uuid) WHERE id = ?::uuid AND ?::uuid = ANY (receivers)", me, id, me) == 0) throw Problem.notFound();
    }

    private String given(Change c) { return json.writeValueAsString(c.answers() == null ? Map.of() : c.answers()); }

    private void mine(UUID id) {
        if (db.fetchOne("SELECT 1 FROM reports.schedule WHERE id = ?::uuid AND owner_id = ?::uuid FOR UPDATE", id, Actor.current().userId()) == null) throw Problem.notFound();
    }

    private void check(Change c) {
        if ((c.report() == null) == (c.savedId() == null)) throw Problem.invalidField("report", "Choose a report.");
        if (c.savedId() != null) {
            var report = saved.one(c.savedId());
            if (!report.shared() && !c.receivers().equals(List.of(Actor.current().userId()))) throw Problem.invalid("This report is private. Share it before you send it to others.");
        } else if (reports.all().stream().noneMatch(r -> r.key().equals(c.report()))) throw Problem.notAllowed("Your role does not include this report.");
        Periods.of(c.preset(), null, null, companies.get());
        if (!List.of("PDF", "XLSX", "CSV").contains(c.format())) throw Problem.invalidField("format", "Choose a kind of file.");
        boolean right = switch (c.every()) { case "DAILY" -> c.onDay() == null; case "WEEKLY" -> c.onDay() != null && c.onDay() >= 1 && c.onDay() <= 7; case "MONTHLY" -> c.onDay() != null && c.onDay() >= 1 && c.onDay() <= 28; default -> false; };
        if (!right) throw Problem.invalidField("onDay", "Choose the day.");
        if (c.server()) {
            Actor.current().require(ReportsModule.SHARE);
            if (!c.receivers().equals(List.of(Actor.current().userId()))) throw Problem.invalidField("receivers", "The report is made with your rights, so choose only yourself.");
            if (!connections.ready(Connector.Kind.FILES)) throw Problem.invalidField("place", "Connect a file server under Connections first.");
        }
        var allowed = people().stream().map(Person::id).toList();
        if (!allowed.containsAll(c.receivers())) throw Problem.notAllowed("Your role lets you send reports only to yourself.");
    }

    @Component
    static class Morning implements Daily {
        private final DSLContext db;
        private final Jobs jobs;

        Morning(DSLContext db, Jobs jobs) {
            this.db = db;
            this.jobs = jobs;
        }

        @Override
        public void run(LocalDate today) {
            for (var row : db.fetch("""
                    UPDATE reports.schedule SET last_on = ?::date, problem = NULL WHERE NOT paused AND last_on IS DISTINCT FROM ?::date AND CASE every WHEN 'DAILY' THEN true WHEN 'WEEKLY' THEN on_day = extract(isodow FROM ?::date) ELSE on_day = extract(day FROM ?::date) END
                    RETURNING id, receivers""", today, today, today, today)) {
                for (var receiver : row.get(1, UUID[].class)) jobs.add(Sender.KIND, new Payload(row.get(0, UUID.class), receiver, today));
            }
        }
    }

    @Component
    static class Sender implements Jobs.Handler<Payload> {
        static final String KIND = "reports.email";

        private final DSLContext db;
        private final TransactionTemplate transaction;
        private final ActAs people;
        private final ReportRunner reports;
        private final SavedReports saved;
        private final Builder builder;
        private final ReportFiles files;
        private final Company.Current companies;
        private final Jobs jobs;
        private final JsonMapper json;
        private final String webUrl;
        private final Connections connections;

        Sender(DSLContext db, TransactionTemplate transaction, ActAs people, ReportRunner reports, SavedReports saved, Builder builder, ReportFiles files, Company.Current companies, Jobs jobs, JsonMapper json, @Value("${modulyard.web-url}") String webUrl, Connections connections) {
            this.connections = connections;
            this.db = db;
            this.transaction = transaction;
            this.people = people;
            this.reports = reports;
            this.saved = saved;
            this.builder = builder;
            this.files = files;
            this.companies = companies;
            this.jobs = jobs;
            this.json = json;
            this.webUrl = webUrl;
        }

        @Override public String kind() { return KIND; }
        @Override public Class<Payload> payloadType() { return Payload.class; }

        private record Task(String report, UUID saved, Map<String, String> answers, String preset, String format, boolean server) {}
        private record Ready(String title, List<LocalDate> dates, Report.Result result, String link) {}

        @Override
        @SuppressWarnings("unchecked")
        public void run(Payload payload) {
            var task = transaction.execute(s -> db.fetchOptional("SELECT report, saved_id, answers::text, preset, format, place = 'SERVER' FROM reports.schedule WHERE id = ?::uuid AND ?::uuid = ANY (receivers)", payload.schedule(), payload.receiver())
                    .map(r -> new Task(r.get(0, String.class), r.get(1, UUID.class), json.readValue(r.get(2, String.class), Map.class), r.get(3, String.class), r.get(4, String.class), r.get(5, Boolean.class))).orElse(null));
            if (task == null) return;
            try {
                people.member(payload.receiver(), () -> { send(task); return null; });
            } catch (Problem e) {
                if (e.status() == 503 || e.status() == 429) throw e;
                transaction.executeWithoutResult(s -> db.execute("UPDATE reports.schedule SET problem = coalesce(problem || ' ', '') || (SELECT name FROM platform.app_user WHERE id = ?::uuid) || ' did not get it: ' || ? WHERE id = ?::uuid", payload.receiver(), e.getMessage(), payload.schedule()));
            }
        }

        private void send(Task task) {
            var ready = ready(task);
            var end = task.format().equals("PDF") ? ".pdf" : task.format().equals("XLSX") ? ".xlsx" : ".csv";
            var file = task.format().equals("PDF") ? files.pdf(ready.title(), ready.dates(), ready.result()) : files.table(ready.result(), task.format().equals("XLSX"));
            if (task.server()) {
                // The same name for the same days, so a second try replaces the first.
                var name = (ready.title() + " " + String.join(" to ", ready.dates().stream().map(LocalDate::toString).toList())).strip().replaceAll("[^\\p{L}\\p{N} ._-]", "").replaceFirst("^\\.+", "") + end;
                connections.ask(Connector.Kind.FILES, "put", Map.of("name", name, "content", java.util.Base64.getEncoder().encodeToString(file)));
                return;
            }
            boolean small = file.length <= MOST_BYTES;
            transaction.executeWithoutResult(s -> {
                var company = companies.get();
                var to = db.fetchSingle("SELECT email FROM platform.app_user WHERE id = ?::uuid", Actor.current().userId()).get(0, String.class);
                var days = String.join(" to ", ready.dates().stream().map(company::date).toList());
                jobs.add(Email.KIND, new Email(to, ready.title() + (days.isEmpty() ? "" : ", " + days), """
                        %s
                        %s

                        %s
                        Open it with today's figures: %s%s

                        You get this from %s because somebody chose you to. To stop it, open "Reports by email": %s/reports/emails
                        """.formatted(ready.title(), days, small ? "The report is attached. It shows what you may see." : "The report is too large for an email.", webUrl, ready.link(), company.name(), webUrl), Map.of(),
                        small ? new Email.Attachment(ready.title() + end, task.format().equals("PDF") ? "application/pdf" : "application/octet-stream", file) : null));
            });
        }

        private Ready ready(Task task) {
            var span = Periods.of(task.preset(), null, null, transaction.execute(s -> companies.get()));
            if (task.saved() != null) {
                var report = saved.one(task.saved());
                var made = builder.make(report.definition().during(task.preset(), null, null));
                return new Ready(report.name(), SavedReports.dates(made), made.result(), "/reports/own/" + task.saved());
            }
            var given = new HashMap<>(task.answers());
            given.put("from", span.from().toString());
            given.put("to", span.to().toString());
            given.put("on", span.to().toString());
            var made = reports.make(task.report(), given);
            var dates = java.util.stream.Stream.of("from", "to", "on").map(made.answers()::get).filter(LocalDate.class::isInstance).map(LocalDate.class::cast).toList();
            return new Ready(made.title(), dates, made.result(), "/reports/" + task.report());
        }
    }
}
