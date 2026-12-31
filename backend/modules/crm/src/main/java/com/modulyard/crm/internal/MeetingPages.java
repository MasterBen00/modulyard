package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.ACTIVITY;
import static com.modulyard.crm.Crm.LEAD;
import static com.modulyard.crm.Crm.MEETING_PAGE;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Busy;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** A page with free times. Whoever picks one becomes a lead, and the meeting stands in the calendar of the person they meet. */
@Configuration
class MeetingPages implements Daily, Busy {

    private static final DateTimeFormatter MOMENT = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH), STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");

    private final DSLContext db;
    private final Company.Current companies;
    private final Jobs jobs;
    private final String webUrl;

    MeetingPages(DSLContext db, Company.Current companies, Jobs jobs, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.companies = companies;
        this.jobs = jobs;
        this.webUrl = webUrl;
    }

    @Bean
    static PersonalData meetingPersonalData() {
        return new PersonalData(PersonalData.Place.of("Meetings they booked", "crm.met").where("lower(t.email) = who.email").erase("name = 'Erased person', email = 'erased@example.invalid'"));
    }

    @Bean
    RecordType crmMeetingPage() {
        return RecordType.forSetUp(MEETING_PAGE, "Meeting page", "Meeting pages", "crm.meeting_page", "name", Field.text("name", "Name").asRequired().searchable(), Field.text("title", "Heading on the page").asRequired(), Field.of("intro", "Text under the heading", Kind.LONG_TEXT).hiddenInList(),
                Field.choice("kind", "What", "MEETING", "Meeting", "CALL", "Call").startingWith("MEETING").asRequired(), Field.choice("who", "They meet", "ONE", "One of these people, whoever is free", "ALL", "All of these people together").startingWith("ONE").asRequired(),
                Field.lines("people", "People", "crm.meeting_person", Field.link("userId", "Person", Field.MEMBER).asRequired()),
                Field.of("minutes", "Minutes", Kind.WHOLE_NUMBER).startingWith("30").asRequired(), Field.of("pause", "Minutes between two meetings", Kind.WHOLE_NUMBER).startingWith("0").hiddenInList(),
                Field.choice("days", "Days", "MON_FRI", "Monday to Friday", "SUN_THU", "Sunday to Thursday", "MON_SAT", "Monday to Saturday", "SAT_THU", "Saturday to Thursday", "ALL", "Every day").startingWith("MON_FRI").asRequired(),
                Field.text("fromTime", "From").startingWith("09:00").asRequired().hiddenInList(), Field.text("toTime", "Until").startingWith("17:00").asRequired().hiddenInList(),
                Field.of("notice", "Hours before a time closes", Kind.WHOLE_NUMBER).startingWith("4").hiddenInList(), Field.of("ahead", "Days they can look ahead", Kind.WHOLE_NUMBER).startingWith("30").hiddenInList(), Field.text("place", "Where, or how you call").hiddenInList(),
                Field.link("sourceId", "Leads come from", "crm.source").hiddenInList(), Field.link("interestId", "They want", "crm.interest").hiddenInList(), Field.text("code", "Code in the address").asReadOnly().hiddenInList()).beforeSave(MeetingPages::check);
    }

    private static void check(Draft d) {
        if (d.isNew()) d.set("code", Tokens.make());
        for (var time : List.of("fromTime", "toTime")) {
            if (d.get(time) == null) continue;
            var text = d.text(time).matches("\\d:\\d\\d") ? "0" + d.text(time) : d.text(time);
            if (text.matches("([01]\\d|2[0-3]):[0-5]\\d")) d.set(time, text);
            else d.problem(time, "Write the time like 14:30.");
        }
        if (d.problems().isEmpty() && d.get("fromTime") != null && d.get("toTime") != null && d.text("toTime").compareTo(d.text("fromTime")) <= 0) d.problem("toTime", "This must be later than the start.");
        between(d, "minutes", 5, 480);
        between(d, "pause", 0, 240);
        between(d, "notice", 0, 720);
        between(d, "ahead", 1, 180);
        for (var number : Map.of("pause", 0, "notice", 4, "ahead", 30).entrySet()) d.setIfEmpty(number.getKey(), number.getValue());
        if (d.lines("people").isEmpty()) d.problem("people", "Choose at least one person.");
        else if (d.lines("people").size() > 20) d.problem("people", "Use at most 20 people.");
        else if (d.lines("people").stream().map(l -> l.get("userId")).distinct().count() < d.lines("people").size()) d.problem("people", "Somebody is here twice.");
    }

    private static void between(Draft d, String field, int least, int most) { if (d.get(field) instanceof Number n && (n.intValue() < least || n.intValue() > most)) d.problem(field, "Use between " + least + " and " + most + "."); }

    // ---- who has no time

    /** Calls and meetings with a time. Without a length they count as half an hour, as in the calendar. */
    @Override
    public List<Span> between(java.util.Collection<UUID> people, OffsetDateTime from, OffsetDateTime to) {
        return db.resultQuery("""
                SELECT owner_id, a, a + make_interval(mins => minutes) FROM (SELECT owner_id, (date + time::time) AT TIME ZONE ? AS a, coalesce(minutes, 30) AS minutes FROM crm.activity
                 WHERE owner_id = ANY(?::uuid[]) AND kind IN ('CALL', 'MEETING') AND NOT done AND time IS NOT NULL AND archived_at IS NULL AND date BETWEEN ?::date - 2 AND ?::date + 2) q WHERE a < ?::timestamptz AND a + make_interval(mins => minutes) > ?::timestamptz""",
                companies.get().timeZone().getId(), people.toArray(UUID[]::new), from.toLocalDate(), to.toLocalDate(), to, from).fetch(r -> new Span(r.get(0, UUID.class), r.get(1, OffsetDateTime.class), r.get(2, OffsetDateTime.class)));
    }

    // ---- mails

    private void mail(String to, String name, String subject, String text, String link, String foot) {
        jobs.add(Email.KIND, new Email(to, subject.replaceAll("\\s+", " "), "Hello " + name + ",\n\n" + text + "\n\n" + foot + "\n" + webUrl + "/open/meeting/" + link + "\n\n" + companies.get().name()));
    }

    /** Only fingerprints of addresses are kept, so the reminder makes a new one. The one of the first mail then ends. */
    @Override
    public void run(LocalDate today) {
        for (var m : db.fetch("""
                SELECT m.id, m.name, m.email, a.date, a.time, a.place, p.title FROM crm.met m JOIN crm.meeting_page p ON p.id = m.page_id JOIN crm.activity a ON a.id = m.activities[1]
                 WHERE m.reminded_at IS NULL AND a.date = ?::date + 1 AND a.time IS NOT NULL AND NOT a.done AND a.archived_at IS NULL AND m.created_at < now() - interval '12 hours' ORDER BY m.id""", today)) {
            var token = Tokens.make();
            db.execute("UPDATE crm.met SET reminded_at = now(), token_hash = ? WHERE id = ?::uuid", Tokens.hash(token), m.get(0));
            var at = m.get(3, LocalDate.class).atTime(LocalTime.parse(m.get(4, String.class))).atZone(companies.get().timeZone());
            mail(m.get(2, String.class), m.get(1, String.class), "Tomorrow: " + m.get(6), "We meet tomorrow, " + at.format(MOMENT) + " (" + at.getZone().getId() + ")." + (m.get(5) == null ? "" : "\n" + m.get(5)), token, "Call it off, if you cannot come:");
        }
    }

    // ---- from outside

    record Offer(String company, String title, String intro, String kind, int minutes, String place, String timeZone, List<OffsetDateTime> free) {}
    record Wish(OffsetDateTime at, String name, String organisation, String email, String phone, String message, String website) {}
    record Made(OffsetDateTime at, String with) {}
    record Meeting(String company, String title, String kind, OffsetDateTime at, int minutes, String place, List<String> with, boolean calledOff, boolean over) {}
    private record Page(UUID id, String title, String intro, String kind, boolean all, int minutes, int pause, String days, LocalTime from, LocalTime to, int notice, int ahead, String place, UUID source, UUID interest, List<UUID> people) {}
    private record Slot(OffsetDateTime at, List<UUID> free) {}

    @RestController
    static class Web {

        private final DSLContext db;
        private final TransactionTemplate transaction;
        private final Company.Current companies;
        private final Throttle throttle;
        private final ObjectProvider<Busy> busy;
        private final Leads leads;
        private final Records records;
        private final Notifications notifications;
        private final MeetingPages pages;
        private final int sends;

        Web(DSLContext db, TransactionTemplate transaction, Company.Current companies, Throttle throttle, ObjectProvider<Busy> busy, Leads leads, Records records, Notifications notifications, MeetingPages pages,
                @Value("${modulyard.crm.form-sends-per-10-minutes:10}") int sends) {
            this.db = db;
            this.transaction = transaction;
            this.companies = companies;
            this.throttle = throttle;
            this.busy = busy;
            this.leads = leads;
            this.records = records;
            this.notifications = notifications;
            this.pages = pages;
            this.sends = sends;
        }

        private <T> T inside(String token, HttpServletRequest request, Supplier<T> work) {
            throttle.use("crm meeting", request.getRemoteAddr(), 200);
            try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
                return transaction.execute(s -> {
                    if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'crm' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                    return work.get();
                });
            }
        }

        private Page page(String code) {
            var people = db.fetch("SELECT p.user_id FROM crm.meeting_person p JOIN crm.meeting_page g ON g.id = p.parent_id JOIN platform.membership m ON m.user_id = p.user_id AND m.company_id = p.company_id WHERE g.code = ? ORDER BY p.position", code).getValues(0, UUID.class);
            var page = db.resultQuery("SELECT id, title, intro, kind, who, minutes, pause, days, from_time, to_time, notice, ahead, place, source_id, interest_id, (SELECT count(*)::int FROM crm.meeting_person p WHERE p.parent_id = g.id) FROM crm.meeting_page g WHERE code = ? AND archived_at IS NULL", code)
                    .fetchOne(r -> new Page(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4).equals("ALL"), r.get(5, Integer.class), r.get(6, Integer.class), r.get(7, String.class), LocalTime.parse(r.get(8, String.class)), LocalTime.parse(r.get(9, String.class)),
                            // Somebody who left the company takes a meeting of everybody off the page.
                            r.get(10, Integer.class), r.get(11, Integer.class), r.get(12, String.class), r.get(13, UUID.class), r.get(14, UUID.class), r.get(4).equals("ALL") && people.size() < r.get(15, Integer.class) ? List.of() : people));
            if (page == null) throw Problem.notFound();
            return page;
        }

        private static boolean works(String days, DayOfWeek day) {
            return switch (days) {
                case "MON_FRI" -> day.getValue() <= 5;
                case "SUN_THU" -> day != DayOfWeek.FRIDAY && day != DayOfWeek.SATURDAY;
                case "MON_SAT" -> day != DayOfWeek.SUNDAY;
                case "SAT_THU" -> day != DayOfWeek.FRIDAY;
                default -> true;
            };
        }

        private List<Slot> slots(Page page) {
            if (page.people().isEmpty()) return List.of();
            var zone = companies.get().timeZone();
            var now = OffsetDateTime.now(ZoneOffset.UTC);
            var today = companies.get().today();
            var soonest = now.plusHours(page.notice());
            var spans = busy.stream().flatMap(b -> b.between(page.people(), now, today.plusDays(page.ahead() + 1L).atStartOfDay(zone).toOffsetDateTime()).stream()).toList();
            var out = new ArrayList<Slot>();
            for (int d = 0; d <= page.ahead(); d++) {
                var day = today.plusDays(d);
                if (!works(page.days(), day.getDayOfWeek())) continue;
                var end = day.atTime(page.to()).atZone(zone);
                for (var at = day.atTime(page.from()).atZone(zone); !at.plusMinutes(page.minutes()).isAfter(end); at = at.plusMinutes(page.minutes() + page.pause())) {
                    var start = at.toOffsetDateTime();
                    if (start.isBefore(soonest)) continue;
                    OffsetDateTime a = start.minusMinutes(page.pause()), b = start.plusMinutes(page.minutes() + page.pause());
                    var free = page.people().stream().filter(p -> spans.stream().noneMatch(s -> s.person().equals(p) && s.from().isBefore(b) && s.to().isAfter(a))).toList();
                    if (page.all() ? free.size() == page.people().size() : !free.isEmpty()) out.add(new Slot(start, free));
                }
            }
            return out;
        }

        @GetMapping("/api/open/crm/meet/{code}")
        ResponseEntity<Offer> offer(@PathVariable String code, HttpServletRequest request) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inside(code, request, () -> {
                var page = page(code);
                return new Offer(companies.get().name(), page.title(), page.intro(), page.kind(), page.minutes(), page.place(), companies.get().timeZone().getId(), slots(page).stream().map(s -> s.at().withOffsetSameInstant(ZoneOffset.UTC)).toList());
            }));
        }

        @PostMapping("/api/open/crm/meet/{code}")
        Made book(@PathVariable String code, @RequestBody Wish wish, HttpServletRequest request) {
            return inside(code, request, () -> {
                if (wish.website() != null && !wish.website().isBlank()) return new Made(wish.at(), companies.get().name());
                var problems = new LinkedHashMap<String, String>();
                var name = Leads.clean(wish.name(), 200);
                var email = Leads.email(wish.email());
                var phone = Leads.clean(wish.phone(), 40);
                if (wish.at() == null) problems.put("at", "Choose a time.");
                if (name == null) problems.put("name", "Enter your name.");
                if (email == null || !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) problems.put("email", "Enter a complete email address.");
                if (phone != null && !phone.matches("[+0-9 ()\\-./x]{3,40}")) problems.put("phone", "Enter a phone number.");
                if (wish.message() != null && wish.message().length() > 5000) problems.put("message", "Use at most 5,000 characters.");
                if (!problems.isEmpty()) throw Problem.invalidFields(problems);
                throttle.use("crm form " + code, request.getRemoteAddr(), sends);
                // Two people may want the same time at the same moment. The second waits, and then sees that it is gone.
                db.execute("SELECT pg_advisory_xact_lock(hashtextextended('crm.meeting ' || platform.current_company()::text, 0))");
                var page = page(code);
                var slot = slots(page).stream().filter(s -> s.at().isEqual(wish.at())).findFirst().orElseThrow(() -> Problem.invalidField("at", "This time was just taken. Choose another one."));
                var who = page.all() ? page.people() : List.of(slot.free().stream().min(Comparator.comparing(p -> db.fetchSingle("SELECT count(*) FROM crm.activity WHERE owner_id = ?::uuid AND kind IN ('CALL', 'MEETING') AND NOT done AND date >= ?::date AND archived_at IS NULL", p, companies.get().today()).get(0, Long.class))).orElseThrow());
                var landed = leads.receive(new Leads.Message(name, Leads.clean(wish.organisation(), 200), email, phone, null, null, Leads.clean(wish.message(), 5000)), "NOTE", page.source(), page.interest(), who.getFirst());
                var at = slot.at().atZoneSameInstant(companies.get().timeZone());
                var activities = Actor.withModuleRights(() -> who.stream().map(p -> {
                    var values = new HashMap<String, Object>(Map.of("name", page.title() + ": " + name, "kind", page.kind(), "date", at.toLocalDate(), "time", at.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm")), "minutes", page.minutes(), landed.type().equals(LEAD) ? "leadId" : "dealId", landed.id(), "ownerId", p));
                    values.put("place", page.place() == null && phone != null && page.kind().equals("CALL") ? phone : page.place());
                    return records.make(ACTIVITY, values);
                }).toArray(UUID[]::new));
                var token = Tokens.make();
                db.execute("INSERT INTO crm.met (company_id, page_id, activities, name, email, token_hash) VALUES (platform.current_company(), ?::uuid, ?::uuid[], ?, ?, ?)", page.id(), activities, name, email, Tokens.hash(token));
                var with = String.join(", ", names(who));
                pages.mail(email, name, page.title() + ", " + at.format(MOMENT), "This is agreed: " + page.title() + " with " + with + ", " + at.format(MOMENT) + " (" + at.getZone().getId() + "), " + page.minutes() + " minutes." + (page.place() == null ? "" : "\n" + page.place()), token, "Put it in your calendar, or call it off, here:");
                return new Made(slot.at(), with);
            });
        }

        private List<String> names(java.util.Collection<UUID> people) { return db.fetch("SELECT name FROM platform.app_user WHERE id = ANY(?::uuid[]) ORDER BY name", (Object) people.toArray(UUID[]::new)).getValues(0, String.class); }

        private record Met(UUID id, UUID[] activities, String name, Meeting meeting) {}

        private Met met(String token) {
            var m = db.fetchOne("SELECT m.id, m.activities, m.name, p.title, a.kind, a.date, a.time, coalesce(a.minutes, 30), a.place, a.archived_at IS NOT NULL, a.done FROM crm.met m JOIN crm.meeting_page p ON p.id = m.page_id JOIN crm.activity a ON a.id = m.activities[1] WHERE m.token_hash = ? AND a.date >= ?::date - 30", Tokens.hash(token), companies.get().today());
            if (m == null || m.get(6) == null) throw Problem.notFound();
            var at = m.get(5, LocalDate.class).atTime(LocalTime.parse(m.get(6, String.class))).atZone(companies.get().timeZone()).toOffsetDateTime();
            var activities = m.get(1, UUID[].class);
            var owners = db.fetch("SELECT owner_id FROM crm.activity WHERE id = ANY(?::uuid[]) AND owner_id IS NOT NULL", (Object) activities).getValues(0, UUID.class);
            return new Met(m.get(0, UUID.class), activities, m.get(2, String.class), new Meeting(companies.get().name(), m.get(3, String.class), m.get(4, String.class), at, m.get(7, Integer.class), m.get(8, String.class), names(owners), m.get(9, Boolean.class), m.get(10, Boolean.class) || at.isBefore(OffsetDateTime.now())));
        }

        @GetMapping("/api/open/crm/meeting/{token}")
        ResponseEntity<Meeting> meeting(@PathVariable String token, HttpServletRequest request) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inside(token, request, () -> met(token).meeting())); }

        @GetMapping("/api/open/crm/meeting/{token}/meeting.ics")
        ResponseEntity<byte[]> file(@PathVariable String token, HttpServletRequest request) {
            var text = inside(token, request, () -> {
                var met = met(token);
                var m = met.meeting();
                var out = new StringBuilder();
                for (var line : List.of("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Modulyard//Meetings//EN", "BEGIN:VEVENT", "UID:" + met.id() + "@modulyard", "DTSTAMP:" + OffsetDateTime.now(ZoneOffset.UTC).format(STAMP), "DTSTART:" + m.at().withOffsetSameInstant(ZoneOffset.UTC).format(STAMP),
                        "DURATION:" + Duration.ofMinutes(m.minutes()), "SUMMARY:" + Calendars.text(m.title() + ", " + m.company()), "STATUS:" + (m.calledOff() ? "CANCELLED" : "CONFIRMED"))) Calendars.line(out, line);
                if (m.place() != null) Calendars.line(out, "LOCATION:" + Calendars.text(m.place()));
                Calendars.line(out, "END:VEVENT");
                Calendars.line(out, "END:VCALENDAR");
                return out.toString();
            });
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(new MediaType("text", "calendar", Map.of("charset", "utf-8"))).body(text.getBytes(StandardCharsets.UTF_8));
        }

        @PostMapping("/api/open/crm/meeting/{token}/off")
        void off(@PathVariable String token, HttpServletRequest request) {
            inside(token, request, () -> {
                var met = met(token);
                if (met.meeting().calledOff()) return null;
                if (met.meeting().over()) throw Problem.conflict("This time is over.");
                Actor.withModuleRights(() -> {
                    for (var activity : met.activities()) {
                        var found = records.get(ACTIVITY, activity);
                        if (found.archived()) continue;
                        records.archive(ACTIVITY, activity, true);
                        if (found.link("ownerId") != null) notifications.send(Notifications.Kind.ALERT, List.of(found.link("ownerId")), met.name() + " called off the meeting of " + companies.get().date(found.date("date")) + ", " + found.text("time") + ".", ACTIVITY, activity);
                    }
                    return null;
                });
                return null;
            });
        }
    }
}
