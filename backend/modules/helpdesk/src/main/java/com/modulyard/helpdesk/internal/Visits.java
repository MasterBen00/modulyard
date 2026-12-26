package com.modulyard.helpdesk.internal;

import static com.modulyard.helpdesk.Helpdesk.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.Photo;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Visits to customers. The office plans them, and the person who goes works through them on a phone, also without a connection. */
@Configuration
class Visits {

    private static final Set<String> OPEN = Set.of("PLANNED", "ON_WAY", "WORKING");

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Jobs jobs;
    private final Notifications notifications;

    Visits(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Jobs jobs, Notifications notifications) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.jobs = jobs;
        this.notifications = notifications;
    }

    @Bean
    static PersonalData helpdeskVisitData() {
        return new PersonalData(PersonalData.Place.of("Visits", "helpdesk.visit").where("t.contact_id = who.contact").erase("title = 'Erased'", "address = 'Erased'", "phone", "instructions", "report", "signer", "signature"));
    }

    @Bean
    RecordType helpVisitKind() {
        return RecordType.forSetUp(VISIT_KIND, "Kind of visit", "Kinds of visits", "helpdesk.visit_kind", "name", Field.text("name", "Name").asRequired().searchable(), Field.of("minutes", "Usual minutes", Kind.WHOLE_NUMBER).startingWith("60"),
                Field.of("needsSign", "The customer signs at the end", Kind.YES_NO),
                Field.lines("steps", "Checklist", "helpdesk.visit_kind_step", Field.text("text", "What to do").asRequired(), Field.of("needed", "Must be done", Kind.YES_NO)))
                .beforeSave(d -> { d.setIfEmpty("minutes", 60); minutes(d); });
    }

    @Bean
    RecordType helpVisit() {
        return new RecordType(VISIT, "Visit", "Visits", "helpdesk.visit", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.text("title", "What for").asRequired().searchable(), Field.link("kindId", "Kind", VISIT_KIND),
                Field.choice("state", "State", "PLANNED", "Planned", "ON_WAY", "On the way", "WORKING", "There", "DONE", "Done", "CANCELLED", "Cancelled").asReadOnly(), Field.link("contactId", "Customer", Contacts.CONTACT), Field.link("ticketId", "Ticket", TICKET),
                Field.of("address", "Address", Kind.LONG_TEXT).searchable().hiddenInList(), Field.of("phone", "Phone", Kind.PHONE).hiddenInList(), Field.link("memberId", "Who goes", Field.MEMBER), Field.of("startsAt", "Starts at", Kind.MOMENT),
                Field.of("minutes", "Minutes", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("needsSign", "The customer signs at the end", Kind.YES_NO).hiddenInList(), Field.of("instructions", "What to know before going", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("steps", "Checklist", "helpdesk.visit_step", Field.text("text", "What to do").asRequired(), Field.of("needed", "Must be done", Kind.YES_NO), Field.of("done", "Done", Kind.YES_NO), Field.text("note", "Note")),
                Field.lines("parts", "Parts used", "helpdesk.visit_part", Field.text("text", "What").asRequired(), Field.of("quantity", "Quantity", Kind.DECIMAL).asRequired().startingWith("1")),
                Field.of("report", "What was done", Kind.LONG_TEXT).hiddenInList(), Field.text("signer", "Signed by").asReadOnly().hiddenInList(), Field.text("noSignature", "Why nobody signed").asReadOnly().hiddenInList(),
                Field.of("leftAt", "Left at", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("arrivedAt", "Arrived at", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("finishedAt", "Finished at", Kind.MOMENT).asReadOnly().hiddenInList())
                .sortedBy("-startsAt").beforeSave(this::check).afterSave(this::saved).printed(r -> "Report of a visit", r -> null, "instructions", "ownerId", "needsSign", "kindId", "leftAt")
                .lockedWhen(r -> OPEN.contains(r.text("state")) ? Optional.empty() : Optional.of(r.is("state", "DONE") ? "This visit is done." : "This visit was cancelled."))
                .beforeArchive(r -> { if (OPEN.contains(r.text("state"))) throw Problem.conflict("Finish or cancel this visit first."); })
                .action(new Action("tell", "Tell the customer the time", VISIT + ".edit", true, r -> r.is("state", "PLANNED") && r.get("startsAt") != null && r.get("contactId") != null, this::tell))
                .action(new Action("cancel", "Cancel visit", VISIT + ".edit", true, r -> OPEN.contains(r.text("state")), r -> records.getObject().set(VISIT, r.id(), Map.of("state", "CANCELLED"), "cancelled")))
                .action(new Action("again", "Plan again", VISIT + ".edit", true, r -> r.is("state", "CANCELLED"), r -> records.getObject().set(VISIT, r.id(), Map.of("state", "PLANNED"), "planned again")));
    }

    private static void minutes(Draft d) {
        if (d.get("minutes") instanceof Integer n && (n < 5 || n > 1440)) d.problem("minutes", "Enter 5 to 1,440 minutes.");
    }

    private void check(Draft d) {
        var before = d.before();
        if (d.get("kindId") != null && (before == null || !d.get("kindId").equals(before.get("kindId")))) {
            var kind = records.getObject().get(VISIT_KIND, d.link("kindId"));
            d.setIfEmpty("minutes", kind.get("minutes"));
            if (kind.yes("needsSign")) d.set("needsSign", true);
            if (d.lines("steps").isEmpty()) d.set("steps", kind.lines("steps").stream().map(s -> Map.<String, Object>of("text", s.get("text"), "needed", s.get("needed"), "done", false)).toList());
        }
        d.setIfEmpty("minutes", 60);
        minutes(d);
        if (d.get("ticketId") != null && d.get("contactId") == null) d.set("contactId", records.getObject().get(TICKET, d.link("ticketId")).get("contactId"));
        if (d.get("contactId") != null && (d.text("address") == null || d.text("phone") == null)) {
            var c = db.fetchOne("SELECT concat_ws(E'\\n', nullif(a.line1, ''), nullif(a.line2, ''), nullif(concat_ws(' ', a.postcode, a.city), '')), c.phone FROM contacts.contact c LEFT JOIN LATERAL (SELECT * FROM contacts.address a WHERE a.parent_id = c.id ORDER BY a.position LIMIT 1) a ON true WHERE c.id = ?::uuid", d.link("contactId"));
            if (c != null) {
                if (c.get(0) != null && !c.get(0, String.class).isBlank()) d.setIfEmpty("address", c.get(0));
                d.setIfEmpty("phone", c.get(1));
            }
        }
        if (d.text("address") == null) d.problem("address", "Enter where to go.");
        for (int i = 0; i < d.lines("parts").size(); i++) if (d.lines("parts").get(i).get("quantity") instanceof BigDecimal q && q.signum() <= 0) d.problem("parts." + i + ".quantity", "Enter more than 0.");
        if (!d.problems().isEmpty()) return;
        var state = before == null ? "PLANNED" : d.text("state");
        d.set("state", state);
        if (d.get("memberId") != null && d.get("startsAt") != null && state.equals("PLANNED") && (before == null || !Objects.equals(d.get("memberId"), before.get("memberId")) || !Objects.equals(d.get("startsAt"), before.get("startsAt")) || !Objects.equals(d.get("minutes"), before.get("minutes")))) {
            // Two people planning the same colleague at the same moment wait for each other.
            db.execute("SELECT pg_advisory_xact_lock(hashtextextended('helpdesk visit ' || ?, 0))", d.get("memberId").toString());
            var busy = db.fetchOne("SELECT number, starts_at + minutes * interval '1 minute' FROM helpdesk.visit WHERE member_id = ?::uuid AND state IN ('PLANNED', 'ON_WAY', 'WORKING') AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND starts_at < ?::timestamptz + ?::integer * interval '1 minute' AND starts_at + minutes * interval '1 minute' > ?::timestamptz LIMIT 1",
                    d.link("memberId"), before == null ? null : before.id(), d.get("startsAt"), d.get("minutes"), d.get("startsAt"));
            if (busy != null) {
                d.problem("startsAt", "This person is at " + busy.get(0) + " until " + time(busy.get(1, OffsetDateTime.class)) + ".");
                return;
            }
        }
        // Whoever goes may always open and change it.
        if (d.get("memberId") != null) d.set("ownerId", d.get("memberId"));
        if (before != null && d.get("memberId") != null && !d.get("memberId").equals(before.get("memberId"))) tellMember(before.id(), d.link("memberId"), d.text("title"), d.get("startsAt"));
        if (before == null) d.set("number", numbers.next("FV", companies.get().today()));
    }

    private void saved(Rec r) {
        if (r.version() == 1 && r.get("memberId") != null) tellMember(r.id(), r.link("memberId"), r.text("title"), r.get("startsAt"));
    }

    private void tellMember(UUID visit, UUID member, String title, Object startsAt) {
        notifications.send(Notifications.Kind.TASK, List.of(member), "A visit for you: " + title + (startsAt == null ? "" : ", " + when(startsAt)), VISIT, visit);
    }

    private String time(OffsetDateTime at) { return at.atZoneSameInstant(companies.get().timeZone()).format(DateTimeFormatter.ofPattern("HH:mm")); }
    private String when(Rec r) { return when(r.get("startsAt")); }
    private String when(Object start) {
        var at = (OffsetDateTime) start;
        return companies.get().date(at.atZoneSameInstant(companies.get().timeZone()).toLocalDate()) + " at " + time(at);
    }

    private void tell(Rec r) {
        var to = db.fetchSingle("SELECT email, name FROM contacts.contact WHERE id = ?::uuid", r.link("contactId"));
        if (to.get(0) == null) throw Problem.conflict("This customer has no email address. Call them instead.");
        var who = r.get("memberId") == null ? null : db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", r.link("memberId")).get(0, String.class).strip().split("\\s+")[0];
        jobs.add(Email.KIND, new Email(to.get(0, String.class), "Our visit on " + when(r) + " (" + r.text("number") + ")", "Hello " + to.get(1) + ",\n\n" + (who == null ? "We" : who) + " will visit you on " + when(r) + ". It takes about " + r.get("minutes") + " minutes.\n\nWhat for: " + r.text("title")
                + "\nWhere: " + r.text("address").replaceAll("\\s*\n\\s*", ", ") + "\n\nPlease tell us if this does not suit you.\n\n" + companies.get().name()));
        records.getObject().set(VISIT, r.id(), Map.of("title", r.text("title")), "the customer was told the time by mail");
    }

    record Step(UUID id, String text, boolean needed, boolean done, String note) {}
    record Part(String text, BigDecimal quantity) {}
    record Visit(UUID id, String number, String title, String customer, String phone, String address, OffsetDateTime startsAt, int minutes, String state, UUID memberId, String member, boolean needsSign, String instructions, String report, List<Step> steps, List<Part> parts) {}
    record Phone(String company, LocalDate today, List<Visit> visits) {}
    /** Everything the phone knows about the work, so the newest one is always right. @param at when it happened, on the phone */
    record Work(String state, OffsetDateTime at, List<Step> steps, List<Part> parts, String report, String signer, String signature, String noSignature) {}
    record Person(UUID id, String name) {}
    record Board(LocalDate from, LocalDate today, List<Visit> visits, List<Visit> open, List<Person> people) {}

    private Visit view(Rec r) {
        return new Visit(r.id(), r.text("number"), r.text("title"), r.labels().get("contactId"), r.text("phone"), r.text("address"), (OffsetDateTime) r.get("startsAt"), (Integer) r.get("minutes"), r.text("state"), r.link("memberId"), r.labels().get("memberId"), r.yes("needsSign"), r.text("instructions"), r.text("report"),
                r.lines("steps").stream().map(s -> new Step(UUID.fromString(s.get("id").toString()), (String) s.get("text"), Boolean.TRUE.equals(s.get("needed")), Boolean.TRUE.equals(s.get("done")), (String) s.get("note"))).toList(),
                r.lines("parts").stream().map(p -> new Part((String) p.get("text"), (BigDecimal) p.get("quantity"))).toList());
    }

    private List<Visit> find(String condition, Object... values) {
        return db.fetch("SELECT id FROM helpdesk.visit WHERE archived_at IS NULL AND " + condition + " ORDER BY starts_at NULLS LAST, number LIMIT 400", values).getValues(0, UUID.class).stream().map(id -> {
            try {
                return view(records.getObject().get(VISIT, id));
            } catch (Problem hidden) {
                return null;
            }
        }).filter(Objects::nonNull).toList();
    }

    private static String text(String value, int most) {
        if (value == null || value.isBlank()) return null;
        if (value.length() > most) throw Problem.invalid("Use at most " + most + " characters.");
        return value.strip();
    }

    private void work(UUID id, Work w) {
        var me = Actor.current().userId();
        Rec r = Actor.withModuleRights(() -> records.getObject().lock(VISIT, id));
        if (!me.equals(r.link("memberId"))) throw r.link("memberId") == null || Actor.current().can(VISIT + ".view") ? Problem.conflict("This visit is not yours any more.") : Problem.notFound();
        // The answer to the last step got lost, so the phone sends it again.
        if (r.is("state", "DONE")) return;
        if (r.archived() || r.is("state", "CANCELLED")) throw Problem.conflict("The office cancelled this visit.");
        if (w.state() == null || !Set.of("PLANNED", "ON_WAY", "WORKING", "DONE").contains(w.state())) throw Problem.invalid("Choose what happens next.");
        var now = OffsetDateTime.now();
        // A phone with a wrong clock cannot put work into the future.
        var at = w.at() == null || w.at().isAfter(now) ? now : w.at();
        var values = new HashMap<String, Object>();
        var given = new HashMap<UUID, Step>();
        if (w.steps() != null) w.steps().forEach(s -> { if (s.id() != null) given.put(s.id(), s); });
        var steps = new ArrayList<Map<String, Object>>();
        for (var s : r.lines("steps")) {
            var line = new HashMap<>(s);
            var mine = given.get(UUID.fromString(s.get("id").toString()));
            if (mine != null) {
                line.put("done", mine.done());
                line.put("note", text(mine.note(), 1000));
            }
            steps.add(line);
        }
        values.put("steps", steps);
        if (w.parts() != null) {
            if (w.parts().size() > 100) throw Problem.invalid("Use at most 100 parts.");
            var parts = new ArrayList<Map<String, Object>>();
            for (var p : w.parts()) {
                if (text(p.text(), 200) == null || p.quantity() == null || p.quantity().signum() <= 0) throw Problem.invalid("Each part needs a name and a quantity above 0.");
                parts.add(Map.of("text", text(p.text(), 200), "quantity", p.quantity()));
            }
            values.put("parts", parts);
        }
        values.put("report", text(w.report(), 10_000));
        // Steps only go forward. An older message that arrives late does not take the visit back.
        var order = List.of("PLANNED", "ON_WAY", "WORKING", "DONE");
        var next = order.indexOf(w.state()) > order.indexOf(r.text("state")) ? w.state() : r.text("state");
        if (next.equals("DONE")) {
            for (var s : steps) if (Boolean.TRUE.equals(s.get("needed")) && !Boolean.TRUE.equals(s.get("done"))) throw Problem.invalid("\"" + s.get("text") + "\" must be done first.");
            if (values.get("report") == null) throw Problem.invalidField("report", "Write what was done.");
            var signer = text(w.signer(), 200);
            var why = text(w.noSignature(), 500);
            if (w.signature() != null) {
                if (signer == null) throw Problem.invalidField("signer", "Write who signed.");
                var picture = Photo.of(w.signature());
                if (picture.content().length > 400_000) throw Problem.invalid("The signature is too large.");
                db.execute("UPDATE helpdesk.visit SET signature = ? WHERE id = ?::uuid", picture.content(), id);
                values.put("signer", signer);
            } else if (r.yes("needsSign") && why == null) throw Problem.invalidField("signature", "Let the customer sign, or write why nobody signed.");
            else values.put("noSignature", why);
            values.put("finishedAt", at);
        }
        if (!next.equals(r.text("state"))) {
            values.put("state", next);
            if (next.equals("ON_WAY")) values.put("leftAt", at);
            if (r.get("arrivedAt") == null && !next.equals("ON_WAY")) values.put("arrivedAt", at);
        }
        Actor.withModuleRights(() -> {
            records.getObject().set(VISIT, id, values, switch (next.equals(r.text("state")) ? "" : next) { case "ON_WAY" -> "on the way"; case "WORKING" -> "arrived"; case "DONE" -> "done"; default -> "worked on it"; });
            if (next.equals("DONE") && r.get("ticketId") != null)
                db.execute("INSERT INTO helpdesk.message (company_id, ticket_id, kind, automatic, text) SELECT company_id, id, 'NOTE', true, ? FROM helpdesk.ticket WHERE id = ?::uuid", "Visit " + r.text("number") + " is done.\n\n" + values.get("report"), r.link("ticketId"));
            return null;
        });
        if (next.equals("DONE") && r.get("ticketId") != null) {
            var owner = db.fetchOne("SELECT assignee_id, number FROM helpdesk.ticket WHERE id = ?::uuid AND assignee_id IS NOT NULL", r.link("ticketId"));
            if (owner != null) notifications.send(Notifications.Kind.ALERT, List.of(owner.get(0, UUID.class)), "The visit for " + owner.get(1) + " is done", VISIT, id);
        }
    }

    @RestController
    @RequestMapping("/api/m/helpdesk/visits")
    static class Web {

        private final Visits visits;
        private final DSLContext db;

        Web(Visits visits, DSLContext db) {
            this.visits = visits;
            this.db = db;
        }

        /** What the phone of this person keeps: everything unfinished, and the next two weeks. */
        @GetMapping("/mine")
        @Transactional(readOnly = true)
        public Phone mine() {
            var c = visits.companies.get();
            var me = Actor.current().userId();
            return new Phone(c.name(), c.today(), Actor.withModuleRights(() -> visits.find("member_id = ?::uuid AND state IN ('PLANNED', 'ON_WAY', 'WORKING') AND (starts_at IS NULL OR starts_at < now() + interval '14 days')", me)));
        }

        @PostMapping("/{id}/work")
        @Transactional
        public void work(@PathVariable UUID id, @RequestBody Work work) { visits.work(id, work); }

        /** Seven days for the office. */
        @GetMapping
        @Transactional(readOnly = true)
        public Board board(@RequestParam(required = false) LocalDate from) {
            Actor.current().require(VISIT + ".view");
            var c = visits.companies.get();
            var day = from == null ? c.today() : from;
            var zone = c.timeZone();
            return new Board(day, c.today(), visits.find("state <> 'CANCELLED' AND member_id IS NOT NULL AND starts_at >= ?::timestamptz AND starts_at < ?::timestamptz", day.atStartOfDay(zone).toOffsetDateTime(), day.plusDays(7).atStartOfDay(zone).toOffsetDateTime()),
                    visits.find("state = 'PLANNED' AND (member_id IS NULL OR starts_at IS NULL)"),
                    db.resultQuery("SELECT u.id, u.name FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id WHERE m.company_id = platform.current_company() AND (u.id IN (SELECT member_id FROM helpdesk.team_member) OR u.id IN (SELECT member_id FROM helpdesk.visit WHERE starts_at > now() - interval '60 days')) ORDER BY lower(u.name), u.id")
                            .fetch(r -> new Person(r.get(0, UUID.class), r.get(1, String.class))));
        }

        @GetMapping("/{id}/signature")
        @Transactional(readOnly = true)
        public ResponseEntity<byte[]> signature(@PathVariable UUID id) {
            visits.records.getObject().get(VISIT, id);
            var row = db.fetchOne("SELECT signature FROM helpdesk.visit WHERE id = ?::uuid AND signature IS NOT NULL", id);
            if (row == null) throw Problem.notFound();
            var picture = row.get(0, byte[].class);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(picture[0] == (byte) 0x89 ? MediaType.IMAGE_PNG : MediaType.IMAGE_JPEG).header("X-Content-Type-Options", "nosniff").body(picture);
        }
    }
}
