package com.modulyard.school.internal;

import static com.modulyard.school.School.*;

import com.modulyard.accounting.RunningBills;
import com.modulyard.contacts.Contacts;
import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.OpenLinks;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Students, the years they spend here, applications before that, and letters about them. */
@Component
class Students {

    /** @param to the class of the next year, or null; @param how UP, REPEAT, FINISHED, LEFT or WAIT */
    record Move(UUID enrolment, String how, UUID to) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final RunningBills bills;
    private final Jobs jobs;
    private final OpenLinks links;
    /** Asked for later, because it works with records, which know our rules. */
    private final ObjectProvider<Visitors> visitors;
    private final String webUrl;

    Students(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, RunningBills bills, Jobs jobs, OpenLinks links, ObjectProvider<Visitors> visitors, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.bills = bills;
        this.jobs = jobs;
        this.links = links;
        this.visitors = visitors;
        this.webUrl = webUrl;
    }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    private LocalDate today() { return companies.get().today(); }
    private void set(String type, UUID id, Map<String, Object> values, String did) { records.getObject().set(type, id, values, did); }
    void mail(String to, String subject, String text) { if (to != null && !to.isBlank()) jobs.add(Email.KIND, new Email(to.strip(), subject, text + "\n\n" + companies.get().name())); }
    /** The year that runs, or the next one, or the last one, or null. */
    UUID year() { var r = db.fetchOne("SELECT id FROM school.year WHERE archived_at IS NULL ORDER BY last_day < ?::date, abs(first_day - ?::date) LIMIT 1", today(), today()); return r == null ? null : r.get(0, UUID.class); }

    // ---- students

    void check(Draft d) {
        if (d.isNew()) {
            d.set("number", numbers.next("STUDENT", today()));
            d.setIfEmpty("state", "ACTIVE");
        }
        if (d.get("born") != null && d.date("born").isAfter(today())) d.problem("born", "This day has not come yet.");
        var seen = new java.util.HashSet<Object>();
        for (var g : d.lines("guardians")) {
            for (var f : List.of("livesWith", "collects", "news")) if (g.get(f) == null) g.put(f, true);
            if (g.get("contactId") != null && !seen.add(g.get("contactId"))) d.problem("guardians", "The same person is here twice.");
        }
    }

    /** Ends the time at this school. Bills and marks stay. */
    void leave(Rec s, LocalDate on, String why, boolean finished) {
        if (!s.is("state", "ACTIVE")) throw Problem.conflict("This student is not at the school any more.");
        if (on == null) throw Problem.invalidField("on", "Enter the last day.");
        var now = db.fetchOne("SELECT e.id, y.first_day FROM school.enrolment e JOIN school.year y ON y.id = e.year_id WHERE e.student_id = ?::uuid AND e.state = 'ACTIVE' AND e.archived_at IS NULL ORDER BY y.first_day DESC LIMIT 1", s.id());
        if (now != null) set(ENROLMENT, now.get(0, UUID.class), with("state", finished ? "DONE" : "LEFT", "endsOn", on), finished ? "finished the school" : "left the school");
        set(STUDENT, s.id(), with("state", finished ? "FINISHED" : "LEFT", "leftOn", on, "leftWhy", why == null || why.isBlank() ? null : why.strip()), finished ? "finished the school" : "left the school");
    }
    void back(Rec s) {
        set(STUDENT, s.id(), with("state", "ACTIVE", "leftOn", null, "leftWhy", null), "is back");
        var last = db.fetchOne("SELECT e.id FROM school.enrolment e JOIN school.year y ON y.id = e.year_id WHERE e.student_id = ?::uuid AND e.state IN ('LEFT', 'DONE') AND e.archived_at IS NULL AND y.last_day >= ?::date ORDER BY y.first_day DESC LIMIT 1", s.id(), today());
        if (last != null) set(ENROLMENT, last.get(0, UUID.class), with("state", "ACTIVE", "endsOn", null), "is back");
    }

    // ---- years

    void checkYear(Draft d) {
        if (d.link("classId") == null || d.link("studentId") == null) return;
        var id = d.isNew() ? null : d.before().id();
        var c = db.fetchSingle("SELECT k.name, k.year_id, y.name, y.first_day, y.last_day, k.seats, l.fee_plan_id FROM school.class k JOIN school.year y ON y.id = k.year_id JOIN school.level l ON l.id = k.level_id WHERE k.id = ?::uuid", d.link("classId"));
        var s = db.fetchSingle("SELECT name, state, joined_on, number FROM school.student WHERE id = ?::uuid", d.link("studentId"));
        if (d.isNew() && !s.get(1).equals("ACTIVE")) d.problem("studentId", "This student is not at the school any more.");
        if (!d.isNew() && !d.before().link("studentId").equals(d.link("studentId"))) d.problem("studentId", "Add another year for another student.");
        if (!d.isNew() && !d.before().link("yearId").equals(c.get(1))) d.problem("classId", "Choose a class of the same year.");
        d.set("yearId", c.get(1));
        d.set("name", s.get(0) + ", " + c.get(0) + ", " + c.get(2));
        d.setIfEmpty("state", "ACTIVE");
        var first = c.get(3, LocalDate.class);
        var joined = s.get(2, LocalDate.class);
        d.setIfEmpty("startsOn", joined != null && joined.isAfter(first) && !joined.isAfter(c.get(4, LocalDate.class)) ? joined : first);
        if (db.fetchOne("SELECT 1 FROM school.enrolment WHERE student_id = ?::uuid AND year_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("studentId"), c.get(1), id) != null) d.problem("studentId", "This student has a class in this year already. Change that one.");
        boolean moved = d.isNew() || !d.before().link("classId").equals(d.link("classId"));
        if (moved) {
            db.execute("SELECT 1 FROM school.class WHERE id = ?::uuid FOR UPDATE", d.link("classId"));
            if (c.get(5) != null && d.text("state").equals("ACTIVE") && db.fetchSingle("SELECT count(*) FROM school.enrolment WHERE class_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL", d.link("classId")).get(0, Integer.class) >= c.get(5, Integer.class)) d.problem("classId", "This class is full. Its number of seats is on the class.");
            // A number belongs to a class, so it is a new one after moving, unless somebody typed another.
            if (!d.isNew() && java.util.Objects.equals(d.get("roll"), d.before().get("roll"))) d.set("roll", null);
        }
        if (d.get("roll") == null) d.set("roll", db.fetchSingle("SELECT coalesce(max(roll), 0) + 1 FROM school.enrolment WHERE class_id = ?::uuid AND archived_at IS NULL", d.link("classId")).get(0));
        else if ((Integer) d.get("roll") < 1) d.problem("roll", "Use 1 or more.");
        else if (db.fetchOne("SELECT 1 FROM school.enrolment WHERE class_id = ?::uuid AND roll = ?::int AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("classId"), d.get("roll"), id) != null) d.problem("roll", "Somebody in this class has this number.");
        if (d.link("payerId") == null) { var g = db.fetchOne("SELECT contact_id FROM school.guardian WHERE parent_id = ?::uuid ORDER BY position LIMIT 1", d.link("studentId")); if (g != null) d.set("payerId", g.get(0)); }
        if (d.isNew()) d.setIfEmpty("feePlanId", c.get(6));
        if (d.number("percent") != null && (d.number("percent").signum() < 0 || d.number("percent").compareTo(BigDecimal.valueOf(100)) > 0)) d.problem("percent", "Use 0 to 100.");
    }
    void savedYear(Rec e) {
        if (e.archived() || e.link("payerId") == null) return;
        var s = db.fetchSingle("SELECT s.number, y.name FROM school.enrolment e JOIN school.student s ON s.id = e.student_id JOIN school.year y ON y.id = e.year_id WHERE e.id = ?::uuid", e.id());
        bills.open(ENROLMENT, e.id(), e.link("payerId"), s.get(0) + ", " + s.get(1), null);
    }
    void removeYear(Rec e) {
        if (bills.charges(ENROLMENT, e.id()).stream().anyMatch(l -> !l.undone() && !l.undoes()) || bills.paid(ENROLMENT, e.id()).signum() != 0) throw Problem.conflict("There are fees or payments in this year. Take them back first, or say that the student left.");
        if (db.fetchOne("SELECT 1 FROM school.mark WHERE enrolment_id = ?::uuid LIMIT 1", e.id()) != null) throw Problem.conflict("There are marks in this year. Say that the student left instead.");
    }

    /** Ends a year for a class and starts the next one. */
    int move(List<Move> moves) {
        int n = 0;
        for (var m : moves) {
            var e = records.getObject().lock(ENROLMENT, m.enrolment());
            if (!e.is("state", "ACTIVE")) continue;
            var s = records.getObject().lock(STUDENT, e.link("studentId"));
            var last = db.fetchSingle("SELECT last_day FROM school.year WHERE id = ?::uuid", e.link("yearId")).get(0, LocalDate.class);
            switch (m.how() == null ? "" : m.how()) {
                case "UP", "REPEAT" -> {
                    if (m.to() == null) throw Problem.invalidField("to", "Choose a class for " + s.text("name") + ".");
                    var values = with("studentId", s.id(), "classId", m.to(), "payerId", e.link("payerId"), "percent", e.number("percent"), "percentWhy", e.text("percentWhy"));
                    if (m.how().equals("REPEAT")) values.put("feePlanId", e.link("feePlanId"));
                    set(ENROLMENT, e.id(), with("state", "DONE", "endsOn", last), m.how().equals("UP") ? "goes up" : "repeats the year");
                    records.getObject().make(ENROLMENT, values);
                }
                case "FINISHED" -> leave(s, last, "Finished the school", true);
                case "LEFT" -> leave(s, last, null, false);
                default -> { continue; }
            }
            n++;
        }
        return n;
    }

    // ---- applications

    void checkApplication(Draft d) {
        if (d.isNew()) {
            d.set("number", numbers.next("APPLY", today()));
            d.set("state", "NEW");
            d.setIfEmpty("relation", "GUARDIAN");
        }
        if (d.text("email") == null && d.text("phone") == null) d.problem("email", "Enter an email address or a phone number.");
        if (d.get("born") != null && d.date("born").isAfter(today())) d.problem("born", "This day has not come yet.");
    }
    private String about(Rec a) { return a.text("name") + " (" + a.text("number") + ")"; }
    void invite(Rec a) {
        if (!(a.get("meetAt") instanceof OffsetDateTime at)) throw Problem.conflict("Enter when you meet first.");
        set(APPLICATION, a.id(), with("state", "INVITED"), "invited");
        mail(a.text("email"), "We would like to meet you and " + a.text("name"), "Hello " + a.text("parentName") + ",\n\nthank you for the application of " + about(a) + ". Please come to us on " + companies.get().moment(at) + ".\nIf you cannot come then, please answer this message or call us.");
    }
    void waiting(Rec a) {
        set(APPLICATION, a.id(), with("state", "WAITING"), "put on the waiting list");
        mail(a.text("email"), "Waiting list: " + a.text("name"), "Hello " + a.text("parentName") + ",\n\nat the moment every place is taken. " + about(a) + " is on our waiting list, and we write as soon as a place gets free.");
    }
    void offer(Rec a) {
        var by = a.get("answerBy") == null || a.date("answerBy").isBefore(today()) ? today().plusDays(14) : a.date("answerBy");
        set(APPLICATION, a.id(), with("state", "OFFERED", "answerBy", by), "place offered");
        if (a.text("email") != null) links.send(APPLICATION, a.id(), Duration.ofDays(java.time.temporal.ChronoUnit.DAYS.between(today(), by) + 1), a.text("email"), "A place for " + a.text("name"), "Hello " + a.text("parentName") + ",\n\nwe are glad to offer " + about(a) + " a place in " + db.fetchSingle("SELECT name FROM school.level WHERE id = ?::uuid", a.link("levelId")).get(0)
                + ". We keep it until " + companies.get().date(by) + ".\n\nPlease answer here:");
    }
    void accept(Rec a) { set(APPLICATION, a.id(), with("state", "ACCEPTED"), "accepted"); }
    void withdraw(Rec a) { set(APPLICATION, a.id(), with("state", "WITHDRAWN"), "withdrawn"); links.stop(APPLICATION, a.id()); }
    void refuse(Rec a) {
        set(APPLICATION, a.id(), with("state", "REFUSED"), "refused");
        links.stop(APPLICATION, a.id());
        mail(a.text("email"), "Your application for " + a.text("name"), "Hello " + a.text("parentName") + ",\n\nthank you for your interest in our school. We are sorry that we cannot offer " + about(a) + " a place.");
    }
    void again(Rec a) { set(APPLICATION, a.id(), with("state", "NEW"), "opened again"); }

    /** Makes the contact of the parent, the student and the first year. A brother or sister is found by the same email address. */
    UUID enrol(Rec a, UUID to) {
        if (List.of("ENROLLED", "REFUSED", "WITHDRAWN").contains(a.text("state"))) throw Problem.conflict("This application is finished.");
        if (to == null) throw Problem.invalidField("to", "Choose a class.");
        var parent = a.text("email") != null ? visitors.getObject().customer(a.text("parentName"), a.text("email"), a.text("phone"), "has a child at the school")
                : records.getObject().make(Contacts.CONTACT, with("name", a.text("parentName"), "kind", "PERSON", "customer", true, "phone", a.text("phone")));
        var values = new HashMap<>(with("name", a.text("name"), "joinedOn", today(), "guardians", new ArrayList<>(List.of(with("contactId", parent, "relation", a.text("relation"), "livesWith", true, "collects", true, "news", true)))));
        for (var f : List.of("born", "sex", "address", "health", "beforeSchool")) if (a.get(f) != null) values.put(f, a.get(f));
        var student = records.getObject().make(STUDENT, values);
        records.getObject().make(ENROLMENT, with("studentId", student, "classId", to, "payerId", parent));
        set(APPLICATION, a.id(), with("state", "ENROLLED", "studentId", student, "contactId", parent), "is a student now");
        links.stop(APPLICATION, a.id());
        return student;
    }

    // ---- letters and pages

    void checkLetter(Draft d) {
        if (d.isNew()) d.set("number", numbers.next("LETTER", today()));
        if (d.link("studentId") == null || d.text("kind") == null) return;
        var s = records.getObject();
        var r = Actor.withModuleRights(() -> s.get(STUDENT, d.link("studentId")));
        d.set("name", switch (d.text("kind")) { case "ENROLLED" -> "Confirmation"; case "LEAVING" -> "Leaving certificate"; case "CHARACTER" -> "Certificate of character"; default -> "Letter"; } + ", " + r.text("name"));
        if (d.text("text") != null) return;
        var c = companies.get();
        var k = db.fetchOne("SELECT k.name, y.name FROM school.enrolment e JOIN school.class k ON k.id = e.class_id JOIN school.year y ON y.id = e.year_id WHERE e.student_id = ?::uuid AND e.archived_at IS NULL ORDER BY y.first_day DESC LIMIT 1", r.id());
        var who = r.text("name") + (r.get("born") == null ? "" : ", born on " + c.date(r.date("born"))) + ", student number " + r.text("number") + ",";
        var in = k == null ? "" : " in class " + k.get(0) + ", school year " + k.get(1);
        var from = r.get("joinedOn") == null ? "" : " since " + c.date(r.date("joinedOn"));
        switch (d.text("kind")) {
            case "ENROLLED" -> { if (!r.is("state", "ACTIVE")) d.problem("kind", "This student is not at the school any more."); d.set("text", "We confirm that " + who + " is a student at our school" + from + "," + (in.isEmpty() ? " at this time" : in) + "."); }
            case "LEAVING" -> { if (r.is("state", "ACTIVE")) d.problem("kind", "Say first that this student leaves."); else d.set("text", "We confirm that " + who + " was a student at our school" + (r.get("joinedOn") == null ? "" : " from " + c.date(r.date("joinedOn"))) + " until " + c.date(r.date("leftOn")) + ", at the end" + (in.isEmpty() ? "" : in) + ".\n\n" + (r.is("state", "FINISHED") ? "The student finished our school." : "Reason for leaving: " + (r.text("leftWhy") == null ? "not given" : r.text("leftWhy")) + ".")); }
            case "CHARACTER" -> d.set("text", who.substring(0, 1).toUpperCase() + who.substring(1) + (r.is("state", "ACTIVE") ? " has been a student at our school" + from : " was a student at our school") + "." + "\n\nWe know " + r.text("name") + " as honest, friendly and hard-working, and wish every success for the future.");
            default -> d.problem("text", "Write the letter.");
        }
    }

    String page(UUID contact, UUID student) {
        db.execute("INSERT INTO school.page_key (company_id, contact_id, student_id) VALUES (?::uuid, ?::uuid, ?::uuid) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), contact, student);
        return webUrl + "/family/" + Actor.current().requireCompany() + "/" + db.fetchSingle("SELECT key FROM school.page_key WHERE contact_id IS NOT DISTINCT FROM ?::uuid AND student_id IS NOT DISTINCT FROM ?::uuid", contact, student).get(0);
    }
    void sendPages(Rec s) {
        int n = 0;
        for (var g : db.fetch("SELECT c.id, c.name, c.email FROM school.guardian g JOIN contacts.contact c ON c.id = g.contact_id WHERE g.parent_id = ?::uuid AND g.news AND c.email IS NOT NULL", s.id())) {
            mail(g.get(2, String.class), "Your page at our school", "Hello " + g.get(1) + ",\n\non your own page you see the timetable, homework, marks and bills of your children, tell us when a child is ill, and answer our questions:\n" + page(g.get(0, UUID.class), null) + "\n\nThe address is only for you. Please do not pass it on.");
            db.execute("UPDATE school.page_key SET sent_at = now() WHERE contact_id = ?::uuid", g.get(0));
            n++;
        }
        if (n == 0) throw Problem.conflict("Nobody in this family has an email address and wants our messages.");
    }
}
